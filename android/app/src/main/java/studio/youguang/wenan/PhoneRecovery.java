package studio.youguang.wenan;

import java.io.*;
import java.net.*;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import static studio.youguang.wenan.PhoneIO.*;

/** One recovery for a failed single-file transfer. The original, already
 * approved request is the only one that can be repeated. No persisted URLs. */
final class PhoneRecovery {
    private static final Pattern STRONG=Pattern.compile("\"[!#-~]{1,170}\"");
    private static final String WRONG="下载内容已变化，已丢弃不完整的文件。请重新分享。";
    private PhoneRecovery(){}

    static boolean interrupted(IOException error){
        if(error instanceof Failure || error instanceof SSLException || Thread.currentThread().isInterrupted())return false;
        int depth=0;
        for(Throwable e=error;e!=null;e=e.getCause()){
            if(++depth>12)return false;
            if(e instanceof SSLException || e instanceof java.security.cert.CertificateException || e instanceof Failure)return false;
            if(e==e.getCause())break;
        }
        return error instanceof SocketTimeoutException || error instanceof SocketException || error instanceof EOFException
                || error instanceof ProtocolException&&"unexpected end of stream".equals(error.getMessage());
    }
    static boolean eligible(Request r){
        if(r.tag(PhoneLinks.Strict.class)==null||!r.method().equals("GET"))return false;
        HttpUrl u=r.url();
        if(!u.isHttps()||u.port()!=443||!u.username().isEmpty()||!u.password().isEmpty()||u.fragment()!=null)return false;
        String h=u.host(),p=u.encodedPath();
        return (PhonePublicFiles.HOST.equals(h)&&(p.equals("/api/parse")||p.equals("/api/download")))
            || (PhoneOnline.BTCH.equals(h)&&p.equals("/fbdown"))
            || (PhoneOnline.FB_FILE.equals(h)&&p.equals("/v2"))
            || (PhoneVideoJob.HOST.equals(h)&&p.matches("/api/download/[a-fA-F0-9-]{36}/file"))
            || (PhonePostFiles.HOST.equals(h)&&p.equals("/api/video"));
    }

    static final class FileState {
        private static final int OVERLAP=64*1024;
        private final long fixedJobSize;
        private long length=-1;
        private String validator="",mime="";
        private boolean ranges;
        private boolean retry;
        private long offset;
        private int overlap;
        FileState(){this(0);}
        // A positive value is used ONLY on the unique, already completed job
        // whose issued URL must still match PhoneVideoJob.checkTarget().
        FileState(long fixedJobSize){this.fixedJobSize=fixedJobSize;}
        void request(Request.Builder b){
            if(offset<=0)return;
            b.header("Range","bytes="+offset+"-");
            if(!validator.isEmpty())b.header("If-Range",validator);
        }
        boolean prepare(long written){
            if(retry||written<0||length>=0&&written>=length)return false;
            retry=true;
            if(ranges&&written>0){
                if(!validator.isEmpty())offset=written;
                else if(length==fixedJobSize&&written>OVERLAP){
                    offset=written-OVERLAP;
                    overlap=OVERLAP;
                }
            }
            return true;
        }
        long offset(){return offset;}
        long length(){return length;}
        /** Validate both responses before truncating or appending to private scratch data. */
        long start(Response r,long actual)throws Failure{
            require(r.body()!=null&&r.header("Content-Encoding","identity").equalsIgnoreCase("identity"),WRONG);
            long size=r.body().contentLength();
            String tag=r.header("ETag",""),type=r.header("Content-Type","").toLowerCase(Locale.ROOT).split(";")[0].trim();
            if(r.code()==206){
                boolean same=overlap>0?fixedJobSize==length&&r.headers("ETag").isEmpty()
                        :!validator.isEmpty()&&r.headers("ETag").size()==1&&validator.equals(tag);
                require(offset>0&&actual==offset+overlap&&length>actual&&size==length-offset
                        &&same&&type.equals(mime)
                        &&r.headers("Content-Range").size()==1
                        &&("bytes "+offset+"-"+(length-1)+"/"+length).equals(r.header("Content-Range")),WRONG);
                return actual;
            }
            require(r.code()==200&&r.header("Content-Range")==null,"来源没有提供完整文件。");
            if(retry){
                // A server can answer a range request with the entire original
                // entity. Never append such a body, even with an identical ETag.
                require((length<0||size==length)&&type.equals(mime)&&(validator.isEmpty()||validator.equals(tag)),WRONG);
            }
            require(fixedJobSize==0||size<0||size==fixedJobSize,WRONG);
            offset=0;overlap=0;length=size;mime=type;
            validator=r.headers("ETag").size()==1&&STRONG.matcher(tag).matches()?tag:"";
            ranges=size>0&&(!validator.isEmpty()||r.headers("ETag").isEmpty()&&size==fixedJobSize)
                    &&r.header("Accept-Ranges","").equalsIgnoreCase("bytes");
            return 0;
        }
        // Check actual bytes on disk before writing anything from a 206 with
        // no ETag. No Range request for a mutable URL without a strong ETag.
        int confirm(File partial,InputStream response)throws IOException{
            if(overlap==0)return 0;
            require(partial!=null&&partial.length()==offset+overlap,WRONG);
            byte[] prior=new byte[overlap],incoming=new byte[overlap];
            try(RandomAccessFile old=new RandomAccessFile(partial,"r")){
                old.seek(offset);
                old.readFully(prior);
            }
            new DataInputStream(response).readFully(incoming);
            require(java.util.Arrays.equals(prior,incoming),WRONG);
            return overlap;
        }
    }
}

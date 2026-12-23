package studio.youguang.wenan;

import android.content.Context;
import android.media.MediaDataSource;
import android.webkit.WebResourceResponse;
import org.json.JSONObject;
import java.io.*;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

/** Only the certificate selected at pairing can receive account or file data. */
final class StudioClient {
    private static StudioClient instance;
    static synchronized StudioClient shared(Context ctx){
        if(instance==null)instance=new StudioClient(ctx.getApplicationContext());
        return instance;
    }
    private final Context app;
    private final android.content.SharedPreferences preferences;
    private volatile PhoneStudio local;
    private volatile String mode;
    private final Object phoneLock=new Object();
    PhoneStudio phone()throws Exception{
        PhoneStudio result=local;
        if(result==null)synchronized(phoneLock){
            if(local==null)local=new PhoneStudio(app,this);
            result=local;
        }
        return result;
    }
    boolean desktop(){return mode.equals("desktop");}
    String mode(){return mode;}
    synchronized JSONObject change(String next)throws Exception{
        if(!next.matches("phone|auto|desktop"))throw new Problem("请选择运行模式。");
        if(!mode.equals(next)&&local!=null&&local.store.busy())throw new Problem("请等待当前手机任务结束，或先取消任务再切换。");
        if(!preferences.edit().putString("mode",next).commit())throw new Problem("运行模式未能保存。");
        mode=next;return status();
    }
    synchronized boolean paired(){return endpoint!=null&&!vault.get().isEmpty();}
    synchronized String identity(){return paired()?vault.get():"";}
    static final long LIMIT=1024L*1024*1024;
    final SessionVault vault;
    private volatile Endpoint endpoint;
    static final class Problem extends IOException {
        final int status;
        Problem(String text,int status){super(text);this.status=status;}
        Problem(String text){this(text,0);}
    }
    interface Progress { void set(int pct); }

    private static final class PinnedTrust implements X509TrustManager {
        private final byte[] digest;
        PinnedTrust(String expected) {
            digest=new byte[32];
            for(int i=0;i<32;++i)digest[i]=(byte)Integer.parseInt(expected.substring(i*2,i*2+2),16);
        }
        @Override public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
        @Override public void checkClientTrusted(X509Certificate[] cs,String a) throws CertificateException {
            throw new CertificateException("Client certificates unsupported");
        }
        @Override public void checkServerTrusted(X509Certificate[] cs,String a) throws CertificateException {
            if(cs==null||cs.length==0)throw new CertificateException("Missing server certificate");
            cs[0].checkValidity();
            try{
                byte[] found=MessageDigest.getInstance("SHA-256").digest(cs[0].getEncoded());
                if(!MessageDigest.isEqual(digest,found))throw new CertificateException("Wrong workstation");
            }catch(java.security.NoSuchAlgorithmException e){throw new CertificateException(e);}
        }
    }
    private static final class Endpoint {
        final String base,pin,host;
        final SSLSocketFactory factory;
        final PinnedTrust trust;
        Endpoint(String address,String finger) throws Exception {
            base=address.trim().replaceFirst("/+$","");
            pin=finger.replace(":","").replaceAll("\\s","").toLowerCase(Locale.ROOT);
            if(!base.matches("https://[A-Za-z0-9.-]{1,253}(:[0-9]{1,5})?"))
                throw new Problem("请填写工作室显示的完整 HTTPS 地址。");
            URL url=new URL(base);
            host=url.getHost();
            if(url.getPort()==0||url.getPort()>65535)throw new Problem("地址中的端口无效。");
            if(!pin.matches("[0-9a-f]{64}"))throw new Problem("请按管理页核对 64 位证书指纹。");
            trust=new PinnedTrust(pin);
            SSLContext ctx=SSLContext.getInstance("TLS");
            ctx.init(null,new PinnedTrust[]{trust},null);
            factory=ctx.getSocketFactory();
        }
        HttpsURLConnection make(String path,String bearer) throws Exception {
            HttpsURLConnection c=(HttpsURLConnection)new URL(base+"/api/"+path).openConnection(Proxy.NO_PROXY);
            c.setSSLSocketFactory(factory);
            // A LAN address can change when DHCP assigns a new address. Bind the
            // identity to the exact paired leaf, and also require the configured host.
            c.setHostnameVerifier((name,session)->{
                if(!host.equalsIgnoreCase(name))return false;
                try{
                    trust.checkServerTrusted(new X509Certificate[]{(X509Certificate)session.getPeerCertificates()[0]},"TLS");
                    return true;
                }catch(Exception e){return false;}
            });
            c.setConnectTimeout(10000);c.setReadTimeout(120000);
            c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            c.setRequestProperty("Accept-Encoding","identity");
            if(!bearer.isEmpty())c.setRequestProperty("Authorization","Bearer "+bearer);
            return c;
        }
    }
    StudioClient(Context context){
        app=context.getApplicationContext();
        preferences=app.getSharedPreferences("studio_phone",Context.MODE_PRIVATE);
        mode=preferences.getString("mode","phone");
        if(mode==null||!mode.matches("phone|auto|desktop"))mode="phone";
        vault=new SessionVault(context);
        try{if(!vault.server().isEmpty())endpoint=new Endpoint(vault.server(),vault.pin());}
        catch(Exception e){vault.forget();}
    }
    private boolean hasSupportArt(){
        try(java.io.InputStream first=app.getAssets().open("sponsor-wechat.png");
            java.io.InputStream second=app.getAssets().open("sponsor-alipay.jpg")){
            return first.read()!=-1&&second.read()!=-1;
        }catch(java.io.IOException absent){return false;}
    }
    synchronized JSONObject status() throws Exception {
        return new JSONObject().put("server",vault.server()).put("pin",vault.pin()).put("connected",!desktop()||paired())
            .put("mode",mode).put("paired",paired()).put("plus",phone().models.plusAvailable())
            .put("supportArt",hasSupportArt()).put("translation",phone().models.translationAvailable())
            .put("usePlus",phone().models.plus()).put("album",android.os.Build.VERSION.SDK_INT>=29);
    }
    synchronized void forget(){
        endpoint=null;vault.forget();
    }
    synchronized JSONObject connect(JSONObject data) throws Exception {
        if(!desktop())throw new Problem("请在电脑加速模式中连接工作室。");
        Endpoint next=new Endpoint(data.optString("server"),data.optString("pin"));
        HttpsURLConnection c=next.make("health","");
        try{
            JSONObject check=readJson(c);
            if(!check.optBoolean("ok")||!"wenan".equals(check.optString("service")))throw new Problem("连接地址与本应用不匹配。");
        }finally{c.disconnect();}
        vault.configure(next.base,next.pin);endpoint=next;return status();
    }
    private synchronized HttpsURLConnection open(String op,boolean authorize) throws Exception {
        if(endpoint==null)throw new Problem("请先连接工作室。");
        return endpoint.make(op,authorize?vault.get():"");
    }
    static String text(InputStream in,int max) throws IOException {
        if(in==null)throw new Problem("无法读取内容。");
        try(InputStream src=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[16384];int n;
            while((n=src.read(buf))!=-1){
                if(n+out.size()>max)throw new Problem("内容过大，请重新选择。");
                out.write(buf,0,n);
            }
            return out.toString("UTF-8");
        }
    }
    private void check(HttpsURLConnection c) throws Exception {
        int code=c.getResponseCode();
        if(code>=200&&code<300)return;
        String msg="后台未完成请求，请检查连接。";
        try{
            String v=new JSONObject(text(c.getErrorStream(),65536)).optString("error","");
            if(!v.isEmpty()&&v.length()<=300)msg=v;
        }catch(Exception ignore){}
        throw new Problem(msg,code);
    }
    private JSONObject readJson(HttpsURLConnection c) throws Exception {
        check(c);return new JSONObject(text(c.getInputStream(),24000000));
    }
    JSONObject post(String op,JSONObject data) throws Exception {
        if(!mode.equals("phone")&&(op.equals("resolve_once")||op.equals("submit")&&data.optJSONObject("options")!=null&&
                data.optJSONObject("options").optBoolean("toAlbum")))throw new Problem("请切回手机模式，重新确认分享链接。");
        if(!desktop())return phone().post(op,data,mode);
        return remotePost(op,data,false,null);
    }
    JSONObject remotePost(String op,JSONObject data,boolean fast,String expected) throws Exception {
        if(!op.matches("[a-z_]{1,32}"))throw new Problem("不支持这个操作。");
        HttpsURLConnection c;
        String captured,origin;
        synchronized(this){
            captured=vault.get();origin=vault.server();
            if(expected!=null&&!expected.equals(captured))throw new Problem("电脑账号已切换。");
            c=open(op,!op.matches("pair|config|login|register|reset|captcha|sms_send|sms_login|carrier_start|carrier_finish"));
        }
        try{
            if(fast){c.setConnectTimeout(1800);c.setReadTimeout(3800);}
            else if(expected!=null){c.setConnectTimeout(3500);c.setReadTimeout(12000);}
            byte[] body=data.toString().getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST");c.setDoOutput(true);c.setFixedLengthStreamingMode(body.length);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            try(OutputStream out=c.getOutputStream()){out.write(body);}
            JSONObject result=readJson(c);
            synchronized(this){
                if(!origin.equals(vault.server())||!captured.equals(vault.get()))throw new Problem("账号已变更，请重试。");
                if(result.has("token")){
                    String value=result.getString("token");result.remove("token");
                    if(!value.matches("[A-Za-z0-9_-]{32,180}"))throw new Problem("无法保存登录状态。");
                    vault.store(value);
                }
                if(op.equals("logout")||op.equals("delete_account"))vault.clear();
            }
            return result;
        }catch(Problem e){
            synchronized(this){
                if(e.status==401&&captured.equals(vault.get()))vault.clear();
            }
            throw e;
        }finally{c.disconnect();}
    }
    JSONObject upload(String name,long size,InputStream input,Progress progress) throws Exception {
        if(!desktop())return phone().store.upload(name,size,input,progress);
        return remoteUpload(name,size,input,progress,null);
    }
    JSONObject remoteUpload(String name,long size,InputStream input,Progress progress,String expected)throws Exception{
        if(size<=0||size>LIMIT)throw new Problem("文件为空或超过 1 GB。");
        HttpsURLConnection c;
        synchronized(this){
            if(expected!=null&&!expected.equals(vault.get()))throw new Problem("电脑账号已切换。");
            c=open("upload",true);
        }
        try{
            if(expected!=null){c.setConnectTimeout(4000);c.setReadTimeout(25000);}
            c.setRequestMethod("POST");c.setDoOutput(true);
            c.setFixedLengthStreamingMode(size);
            c.setRequestProperty("Content-Type","application/octet-stream");
            c.setRequestProperty("X-Filename",URLEncoder.encode(name,"UTF-8").replace("+","%20"));
            try(OutputStream out=c.getOutputStream()){copy(input,out,size,progress);}
            return readJson(c);
        }finally{c.disconnect();}
    }
    static long copy(InputStream in,OutputStream out,long expected,Progress progress) throws IOException {
        byte[] b=new byte[65536];long count=0;int n,last=-1;
        while((n=in.read(b))!=-1){
            count+=n;
            if(count>LIMIT||(expected>=0&&count>expected))throw new Problem("文件大小超出限制，或来源文件已更改。");
            out.write(b,0,n);
            if(progress!=null&&expected>0){
                int pct=(int)(100*count/expected);
                if(pct!=last){progress.set(pct);last=pct;}
            }
        }
        if(expected>=0&&count!=expected)throw new Problem("文件不完整，请重新选择。");
        return count;
    }
    void download(String path,OutputStream writer) throws Exception {
        if(!desktop()&&path.equals("library.json")){phone().store.backup(writer,true);return;}
        if(!path.matches("media/[0-9a-f]{32}|export/[0-9a-f]{32}/(txt|pdf|docx)|notes\\.json|template\\.csv"))throw new Problem("无效的文件地址。");
        if(!desktop()){phone().download(path,writer);return;}
        remoteDownload(path,writer,null);
    }
    void remoteDownload(String path,OutputStream writer,String expected)throws Exception{
        HttpsURLConnection c;
        synchronized(this){
            if(expected!=null&&(!expected.equals(vault.get())||!path.matches("media/[0-9a-f]{32}")))throw new Problem("电脑账号已切换或文件无效。");
            c=open(path,true);
        }
        try{
            if(expected!=null){c.setConnectTimeout(4000);c.setReadTimeout(25000);}
            check(c);
            try(InputStream in=c.getInputStream()){copy(in,writer,c.getContentLengthLong(),null);}
        }finally{c.disconnect();}
    }
    /** Random access for the native player. Keep only two 1 MiB windows, never a full film. */
    MediaDataSource source(String key,long size) throws Problem {
        if(!key.matches("[0-9a-f]{32}")||size<=0||size>LIMIT)throw new Problem("播放信息不完整。");
        if(!desktop()){
            try{return phone().source(key,size);}catch(Exception e){throw new Problem("手机中的视频不存在，请重新提取。");}
        }
        final Endpoint server=endpoint;
        final String token=vault.get();
        if(server==null||token.isEmpty())throw new Problem("请先登录工作室。");
        return new MediaDataSource(){
            static final int BLOCK=1024*1024;
            final byte[][] chunks={new byte[BLOCK],new byte[BLOCK]};
            final long[] offsets={-1,-1};
            volatile boolean closed;
            volatile HttpsURLConnection active;
            int replace;
            @Override public long getSize(){return size;}
            @Override public synchronized int readAt(long position,byte[] buffer,int offset,int count) throws IOException{
                if(closed||position<0||position>=size)return -1;
                if(count==0)return 0;
                long start=position-position%BLOCK;
                int slot=offsets[0]==start?0:offsets[1]==start?1:-1;
                if(slot<0){
                    slot=replace;offsets[slot]=-1;
                    long end=Math.min(size-1,start+BLOCK-1);
                    HttpsURLConnection c;
                    try{c=server.make("media/"+key,token);}
                    catch(Exception e){throw new IOException("无法连接工作室。",e);}
                    active=c;
                    try{
                        if(closed||endpoint!=server)throw new IOException("播放已关闭。");
                        c.setRequestProperty("Range","bytes="+start+"-"+end);
                        c.setReadTimeout(18000);
                        if(c.getResponseCode()!=206||!("bytes "+start+"-"+end+"/"+size).equals(c.getHeaderField("Content-Range")))
                            throw new IOException("片段范围不匹配。");
                        String type=c.getContentType();
                        if(type==null||!(type.startsWith("audio/")||type.startsWith("video/")))throw new IOException("不是音视频文件。");
                        try(DataInputStream in=new DataInputStream(c.getInputStream())){
                            in.readFully(chunks[slot],0,(int)(end-start+1));
                        }
                        offsets[slot]=start;replace=1-slot;
                    }finally{active=null;c.disconnect();}
                }
                int delta=(int)(position-start);
                int n=(int)Math.min(Math.min(count,BLOCK-delta),size-position);
                System.arraycopy(chunks[slot],delta,buffer,offset,n);return n;
            }
            @Override public void close(){
                closed=true;
                HttpsURLConnection c=active;
                if(c!=null)c.disconnect();
            }
        };
    }
    WebResourceResponse preview(String key,String range) throws Exception {
        if(!key.matches("[0-9a-f]{32}"))throw new Problem("无效的预览。");
        if(!desktop())return phone().preview(key,range);
        HttpsURLConnection c=open("media/"+key,true);
        if(range!=null&&range.matches("bytes=\\d+-\\d*|bytes=-\\d+"))c.setRequestProperty("Range",range);
        try{
            check(c);
            String mime=c.getContentType().split(";")[0];
            if(!mime.matches("(audio|video|image)/[a-zA-Z0-9.+-]+")||mime.contains("svg"))throw new Problem("此文件不支持预览。");
            Map<String,String> headers=new HashMap<>();
            for(String name:new String[]{"Content-Length","Content-Range","Accept-Ranges"}){
                String value=c.getHeaderField(name);if(value!=null)headers.put(name,value);
            }
            headers.put("Cache-Control","no-store");
            int code=c.getResponseCode();
            InputStream stream=new FilterInputStream(c.getInputStream()){
                @Override public void close() throws IOException {
                    try{super.close();}finally{c.disconnect();}
                }
            };
            return new WebResourceResponse(mime,null,code,code==206?"Partial Content":"OK",headers,stream);
        }catch(Exception e){c.disconnect();throw e;}
    }
}

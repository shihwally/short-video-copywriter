package studio.youguang.wenan;

import java.io.*;
import java.nio.charset.Charset;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Read just the main text story of an unencrypted Word 97–2003 document. Never open links or objects. */
final class LegacyWord {
    private final RandomAccessFile in;
    private final int sector,mini,count;
    private final int[] fat,miniFat;
    private final byte[] small;
    private final Map<String,int[]> streams=new HashMap<>();
    private static final String INVALID="无法读取旧版 Word 文件，请另存为 DOCX。";
    private static int u16(byte[] b,int i)throws IOException{
        require(i>=0&&i+2<=b.length,INVALID);return (b[i]&255)|((b[i+1]&255)<<8);
    }
    private static int i32(byte[] b,int i)throws IOException{return u16(b,i)|(u16(b,i+2)<<16);}
    private byte[] sector(int id)throws IOException{
        require(id>=0&&id<count,INVALID);byte[] b=new byte[sector];in.seek((id+1L)*sector);in.readFully(b);return b;
    }
    private byte[] chain(int id,int size,boolean little)throws IOException{
        require(size>=-1&&size<=33554432,INVALID);
        int stride=little?mini:sector;int[] links=little?miniFat:fat;
        BitSet used=new BitSet();ByteArrayOutputStream out=new ByteArrayOutputStream(Math.max(256,size));
        while(id!=-2&&(size<0||out.size()<size)){
            require(id>=0&&id<links.length&&!used.get(id)&&out.size()<=33554432-stride,INVALID);
            used.set(id);int len=size<0?stride:Math.min(stride,size-out.size());
            if(little){require((id+1L)*stride<=small.length,INVALID);out.write(small,id*stride,len);}
            else out.write(sector(id),0,len);
            id=links[id];
        }
        require(size<0||out.size()==size,INVALID);return out.toByteArray();
    }
    private byte[] stream(String key)throws IOException{
        int[] info=streams.get(key);require(info!=null,INVALID);
        return chain(info[0],info[1],info[1]<4096);
    }
    LegacyWord(RandomAccessFile file)throws IOException{
        in=file;in.seek(0);byte[] h=new byte[512];in.readFully(h);
        require(i32(h,0)==0xe011cfd0&&i32(h,4)==0xe11ab1a1,INVALID);
        int shift=u16(h,30);require((shift==9||shift==12)&&u16(h,32)==6,INVALID);
        sector=1<<shift;mini=64;count=(int)(in.length()/sector)-1;
        int nFat=i32(h,44);require(nFat>0&&nFat<=count&&nFat<=4096,INVALID);
        List<Integer> blocks=new ArrayList<>();
        for(int j=76;j<512&&blocks.size()<nFat;j+=4)blocks.add(i32(h,j));
        int id=i32(h,68);Set<Integer> dif=new HashSet<>();
        while(blocks.size()<nFat){
            require(dif.add(id),INVALID);byte[] block=sector(id);
            for(int j=0;j<sector-4&&blocks.size()<nFat;j+=4)blocks.add(i32(block,j));
            id=i32(block,sector-4);
        }
        fat=new int[nFat*sector/4];int pos=0;
        for(int n:blocks){byte[] block=sector(n);for(int j=0;j<sector;j+=4)fat[pos++]=i32(block,j);}
        byte[] directory=chain(i32(h,48),-1,false);
        int rootId=-2,rootSize=0;
        for(int i=0;i+128<=directory.length;i+=128){
            int kind=directory[i+66]&255,len=u16(directory,i+64);
            if(kind==5){rootId=i32(directory,i+116);rootSize=i32(directory,i+120);}
            if(kind!=2||len<2||len>64)continue;
            String key=new String(directory,i,len-2,java.nio.charset.StandardCharsets.UTF_16LE);
            if(key.equals("WordDocument")||key.equals("1Table")||key.equals("0Table"))
                streams.putIfAbsent(key,new int[]{i32(directory,i+116),i32(directory,i+120)});
        }
        small=chain(rootId,rootSize,false);
        int nMini=i32(h,64);require(nMini>=0&&nMini<=count&&nMini<=4096,INVALID);
        byte[] miniBytes=chain(i32(h,60),nMini*sector,false);miniFat=new int[miniBytes.length/4];
        for(int i=0;i<miniFat.length;i++)miniFat[i]=i32(miniBytes,i*4);
    }
    String text()throws IOException{
        byte[] word=stream("WordDocument");int flags=u16(word,10);
        require((flags&0x100)==0,"请先使用 Word 打开并移除文档密码。");
        byte[] table=stream((flags&0x200)!=0?"1Table":"0Table");
        int base=32;base+=2+2*u16(word,base);
        int chars=i32(word,base+14);require(chars>0&&chars<=200000,INVALID);
        base+=2+4*u16(word,base);int clx=i32(word,base+266);
        require(clx>=0&&clx<table.length,INVALID);
        while(clx<table.length&&table[clx]==1)clx+=3+u16(table,clx+1);
        require(clx<table.length&&table[clx]==2,INVALID);
        int n=(i32(table,clx+1)-4)/12,plc=clx+5;
        require(n>=1&&n<=200000&&plc+12L*n+4<=table.length,INVALID);
        StringBuilder out=new StringBuilder();
        for(int i=0;i<n;i++){
            int lo=i32(table,plc+4*i),hi=i32(table,plc+4*i+4);if(lo>=chars)break;
            int len=Math.min(hi,chars)-lo;
            require(lo>=0&&len>0&&out.length()+len<=200000,INVALID);
            int record=i32(table,plc+4*(n+1)+8*i+2);boolean compressed=(record&0x40000000)!=0;
            int offset=(record&0x3fffffff)/(compressed?2:1);int size=len*(compressed?1:2);
            require(offset+size<=word.length,INVALID);
            out.append(new String(word,offset,size,Charset.forName(compressed?"windows-1252":"UTF-16LE")));
        }
        return out.toString().replaceAll("\\x13[^\\x14\\x15]*\\x14?","").replace('\r','\n').replace('\7','\t');
    }
}

package studio.youguang.wenan;

import android.content.Context;
import android.webkit.MimeTypeMap;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

final class PhoneIO {
    private PhoneIO(){}
    static class Failure extends IOException {
        Failure(String text){super(text);}
    }
    static void require(boolean ok,String error) throws Failure {if(!ok)throw new Failure(error);}
    static String id(){return UUID.randomUUID().toString().replace("-","");}
    static long now(){return System.currentTimeMillis()/1000;}
    static String clip(String s,int n){
        if(s.length()<=n)return s;
        return s.substring(0,n>0&&Character.isHighSurrogate(s.charAt(n-1))?n-1:n);
    }
    static String input(String s,int max) throws Failure {
        s=s.trim();require(!s.isEmpty(),"请先输入内容。");
        require(s.codePointCount(0,s.length())<=max,"文字超出 "+max+" 字，请分段处理。");return s;
    }
    static byte[] utf(String str){return str.getBytes(StandardCharsets.UTF_8);}
    static JSONObject obj(Object... values){
        try{
            JSONObject o=new JSONObject();
            for(int i=0;i<values.length;i+=2)o.put((String)values[i],values[i+1]);
            return o;
        }catch(Exception e){throw new IllegalArgumentException(e);}
    }
    static JSONArray arr(Object... values){return new JSONArray(Arrays.asList(values));}
    static JSONArray items(JSONObject o,String name){
        JSONArray list=o.optJSONArray(name);return list==null?new JSONArray():list;
    }
    static JSONObject part(JSONObject o,String name){
        JSONObject a=o.optJSONObject(name);return a==null?new JSONObject():a;
    }
    static boolean has(JSONArray a,String s){
        if(a!=null)for(int i=0;i<a.length();i++)if(a.optString(i).equals(s))return true;
        return false;
    }
    static String hex(byte[] data){
        char[] digits="0123456789abcdef".toCharArray(),out=new char[data.length*2];
        for(int i=0;i<data.length;i++){out[2*i]=digits[(data[i]&255)>>>4];out[2*i+1]=digits[data[i]&15];}
        return new String(out);
    }
    static String hash(File f,String alg)throws Exception{
        MessageDigest digest=MessageDigest.getInstance(alg);byte[] b=new byte[262144];
        try(InputStream in=new FileInputStream(f)){
            for(int n;(n=in.read(b))!=-1;)digest.update(b,0,n);
        }
        return hex(digest.digest());
    }
    static File dir(File f)throws IOException{
        require(f.isDirectory()||f.mkdirs()||f.isDirectory(),"无法创建文件夹，请检查手机剩余空间。");return f;
    }
    static void discard(File f) {
        if(f.isDirectory()){
            File[] children=f.listFiles();if(children!=null)for(File c:children)discard(c);
        }
        if(f.exists()&&!f.delete())android.util.Log.w("Wenan","Temporary file retained");
    }
    static byte[] bounded(InputStream in,int max)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buf=new byte[32768];
        for(int n;(n=in.read(buf))!=-1;){
            require(out.size()+n<=max,"文件内容过大，请分段处理。");out.write(buf,0,n);
        }
        return out.toByteArray();
    }
    static String asset(Context context,String name)throws IOException{
        try(InputStream in=context.getAssets().open(name)){return new String(bounded(in,4<<20),StandardCharsets.UTF_8);}
    }
    static String safe(String name){
        name=name.replace('\\','/');name=name.substring(name.lastIndexOf('/')+1)
                .replaceAll("[\\p{Cntrl}<>:\"/|?*]","_").trim();
        if(name.length()>170)name=clip(name,146)+name.substring(name.length()-24);
        return name;
    }
    static String ext(String name){
        int p=name.lastIndexOf('.');return p<0?"":name.substring(p).toLowerCase(Locale.ROOT);
    }
    static String mime(String name) {
        String ext=ext(name);
        switch(ext){
            case ".ts":return "video/mp2t";
            case ".srt":return "application/x-subrip";
            case ".md":case ".txt":return "text/plain";
            case ".wav":return "audio/wav";
            case ".m4a":return "audio/mp4";
            case ".mp3":return "audio/mpeg";
            case ".docx":return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        String v=ext.isEmpty()?null:MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.substring(1));
        return v==null?"application/octet-stream":v;
    }
    static List<String> split(String s,int max){
        List<String> out=new ArrayList<>();
        for(int pos=0;pos<s.length();){
            int end=Math.min(pos+max,s.length());
            if(end<s.length()){
                for(int i=end-1;i>=pos+max/2;i--)if("\n。！？；”.!?".indexOf(s.charAt(i))>=0){end=i+1;break;}
                if(Character.isHighSurrogate(s.charAt(end-1)))end--;
            }
            String part=s.substring(pos,end);if(!part.trim().isEmpty())out.add(part);pos=end;
        }
        return out;
    }
    interface Progress {void set(int pct,String note)throws Exception;}
    static class Result {
        String text;
        final JSONObject details;
        final ArrayList<File> files=new ArrayList<>();
        Result(String text){this(text,obj());}
        Result(String text,JSONObject details){this.text=text;this.details=details;}
        Result add(File file){files.add(file);return this;}
    }
}

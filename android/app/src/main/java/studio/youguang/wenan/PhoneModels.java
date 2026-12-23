package studio.youguang.wenan;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Signed, size-bounded manifest. Models are unpacked only once, inside private app storage. */
final class PhoneModels {
    final Context app;
    final File root;
    final JSONObject index,rules;
    final Map<String,JSONObject> forms=new LinkedHashMap<>();
    final SharedPreferences prefs;
    private final Set<String> ready=new HashSet<>();
    PhoneModels(Context context)throws Exception{
        app=context.getApplicationContext();
        root=dir(new File(app.getFilesDir(),"offline"));
        prefs=app.getSharedPreferences("studio_phone",Context.MODE_PRIVATE);
        rules=new JSONObject(asset(app,"mobile_rules.json"));
        index=new JSONObject(asset(app,"mobile_models.json"));
        JSONArray list=new JSONArray(asset(app,"catalog.json"));
        for(int i=0;i<list.length();i++)forms.put(list.getJSONObject(i).getString("key"),list.getJSONObject(i));
        require(forms.size()==152&&rules.getJSONObject("tasks").length()==forms.size(),"创作目录不完整，请重新安装。");
    }
    private List<String> keys(String group){
        ArrayList<String> names=new ArrayList<>();
        for(Iterator<String> it=index.keys();it.hasNext();){
            String name=it.next();if(name.startsWith(group+"/"))names.add(name);
        }
        return names;
    }
    private File path(String name){return new File(root,name);}
    private boolean exists(String name){
        File f=path(name);
        return f.isFile()&&f.length()==index.optJSONArray(name).optLong(0);
    }
    static final String TRANSLATION="translate/madlad.gguf";
    boolean translationAvailable(){return exists(TRANSLATION);}
    synchronized void importTranslation(InputStream in,Progress progress)throws Exception{
        long size=index.getJSONArray(TRANSLATION).getLong(0);
        require(root.getUsableSpace()>size+134217728L,"导入需要约 2 GB 可用空间。");
        require(in!=null,"无法打开所选文件。");
        // The source name is never used as a path. copyOne verifies the signed
        // length and SHA-256 before the completed file can replace an older one.
        copyOne(TRANSLATION,in,path(TRANSLATION),progress,0,size);
        ready.add("translate");
    }
    boolean plusAvailable(){return index.has("plus/text.gguf")&&index.has("plus/vision.gguf")
            &&exists("plus/text.gguf")&&exists("plus/vision.gguf");}
    boolean plus(){return prefs.getBoolean("prefer4",false)&&plusAvailable();}
    private void copyOne(String name,InputStream in,File dest,Progress p,long done,long size)throws Exception{
        JSONArray v=index.getJSONArray(name);long expect=v.getLong(0);
        MessageDigest md=MessageDigest.getInstance("SHA-256");dir(dest.getParentFile());
        File tmp=new File(dest.getPath()+".partial");
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){
                byte[] buf=new byte[524288];long n=0,notifyAt=done==0?0:((done>>23)+1)<<23;
                for(int count;(count=in.read(buf))!=-1;){
                    n+=count;require(n<=expect,"模型包大小不一致。");md.update(buf,0,count);out.write(buf,0,count);
                    if(n+done>=notifyAt&&size>=1048576){
                        int percent=(int)((done+n)*100/size);
                        p.set(2+percent/6,"正在准备离线模型 "+percent+"%");
                        notifyAt=done+n+(16<<20);
                    }
                }
                require(n==expect&&hex(md.digest()).equals(v.getString(1)),"模型校验未通过，请使用完整的离线包。");
                out.getFD().sync();
            }
            require(tmp.renameTo(dest),"离线模型未能保存，请检查空间。");
        }finally{discard(tmp);}
    }
    synchronized File ensure(String group,Progress p)throws Exception{
        if(ready.contains(group))return path(group);
        List<String> names=keys(group);require(!names.isEmpty(),"安装包缺少该模型。");
        long size=0,done=0;
        for(String key:names)if(!exists(key))size+=index.getJSONArray(key).getLong(0);
        require(size==0||root.getUsableSpace()>size+134217728,"手机存储不足，请至少留出 "+(size/1048576+130)+" MB。");
        if(size>0){
            p.set(2,"首次使用，正在从安装包准备离线模型");
            for(String key:names)if(!exists(key)){
                try(InputStream in=app.getAssets().open("offline/"+key,AssetManager.ACCESS_STREAMING)){
                    copyOne(key,in,path(key),p,done,size);
                }
                done+=index.getJSONArray(key).getLong(0);
            }
        }
        ready.add(group);return path(group);
    }
    synchronized void importPlus(InputStream source,Progress p)throws Exception{
        List<String> wanted=keys("plus");
        require(wanted.size()==2,"此版本未启用增强模型。");
        long size=0,done=0;
        for(String k:wanted)size+=index.getJSONArray(k).getLong(0);
        require(root.getUsableSpace()>size+134217728,"导入增强版需要约 3.5 GB 可用空间。");
        File folder=dir(new File(root,"import4"));
        try(ZipInputStream z=new ZipInputStream(new BufferedInputStream(source,262144))){
            for(ZipEntry e;(e=z.getNextEntry())!=null;){
                String key="plus/"+e.getName();
                require(wanted.remove(key),"请选择专用的 4B 增强模型包。");
                copyOne(key,z,new File(folder,e.getName()),p,done,size);
                done+=index.getJSONArray(key).getLong(0);
                z.closeEntry();
            }
            require(wanted.isEmpty(),"模型包缺少文件。");
            dir(path("plus"));
            for(String name:keys("plus")){
                File target=path(name);
                require(new File(folder,target.getName()).renameTo(target),"无法保存增强模型。");
            }
            require(plusAvailable(),"增强模型未就绪。");
            prefs.edit().putBoolean("prefer4",true).apply();
        }finally{discard(folder);}
    }
    File weights(boolean picture,boolean usePlus,Progress p)throws Exception{
        return new File(ensure(usePlus?"plus":picture?"vision":"write",p),picture?"vision.gguf":"text.gguf");
    }
}

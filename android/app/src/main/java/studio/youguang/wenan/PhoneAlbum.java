package studio.youguang.wenan;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Explicit one-tap export. Only job-generated local files can enter this class.
 * Publish the MediaStore rows together with the job result. If interrupted, remove
 * only pending media created for this request. The private result remains usable
 * even if the album refuses an insertion. */
final class PhoneAlbum implements AutoCloseable {
    private final ContentResolver resolver;
    private final ArrayList<Uri> owned=new ArrayList<>();
    private boolean done;
    PhoneAlbum(Context app){resolver=app.getContentResolver();}

    private void copy(File file,boolean video,String type,Progress progress)throws Exception{
        ContentValues meta=new ContentValues();
        meta.put(MediaStore.MediaColumns.DISPLAY_NAME,LocalFiles.albumName(file.getName()));
        meta.put(MediaStore.MediaColumns.MIME_TYPE,type);
        meta.put(MediaStore.MediaColumns.RELATIVE_PATH,(video?"Movies/":"Pictures/")+"短视频文案");
        meta.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri=resolver.insert(video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta);
        require(uri!=null,"相册无法创建新文件。");
        owned.add(uri);
        long length=file.length(),total=0,report=8L<<20;
        require(length>0&&length<=StudioClient.LIMIT,"文件大小不正确。");
        try(InputStream in=new FileInputStream(file);OutputStream out=resolver.openOutputStream(uri,"wt")){
            require(out!=null,"无法写入相册。");
            byte[] buf=new byte[128*1024];
            for(int n;(n=in.read(buf))!=-1;){
                total+=n;
                require(total<=length,"保存时文件已更改。");
                out.write(buf,0,n);
                if(total>=report){
                    report=total+(16L<<20);
                    progress.set(97,"正在保存到相册 · "+(total>>20)+" MB");
                }
            }
        }
        require(total==length,"写入相册的文件不完整。");
        try(ParcelFileDescriptor read=resolver.openFileDescriptor(uri,"r")){
            require(read!=null&&read.getStatSize()==length,"相册文件长度不一致。");
            if(video){
                MediaMetadataRetriever inspector=new MediaMetadataRetriever();
                try{
                    inspector.setDataSource(read.getFileDescriptor());
                    String duration=inspector.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    require(duration!=null&&Long.parseLong(duration)>0&&
                            "yes".equals(inspector.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)),
                            "相册无法识别视频。");
                }finally{inspector.release();}
            }
        }
    }
    void prepare(File folder,Result output,Progress progress)throws Exception{
        require(!output.files.isEmpty(),"没有可放入相册的文件。");
        String prefix=folder.getCanonicalPath()+File.separator;
        for(File f:output.files)
            require(f.isFile()&&f.getCanonicalPath().startsWith(prefix),"文件位置不正确。");
        if(Build.VERSION.SDK_INT<29){
            output.details.put("albumProblem","请点保存文件，选择系统相册文件夹。");return;
        }
        try{
            for(File f:output.files){
                String type=LocalFiles.mime(LocalFiles.extension(f.getName()));
                boolean video=type.startsWith("video/");
                require(video||type.startsWith("image/"),"无法加入相册。");
                copy(f,video,type,progress);
            }
        }catch(IOException|RuntimeException ex){
            close();
            String message=ex instanceof Failure?ex.getMessage():"";
            String reason="相册无法识别视频。".equals(message)?"系统相册无法识别视频时长或画面。":
                    ex instanceof SecurityException?"系统不允许写入相册。":"相册写入未完成。";
            output.details.put("albumProblem",reason+"文件已保存在文案库，可点保存到相册重试。");
        }
    }
    void publish(Result output)throws Exception{
        if(owned.isEmpty())return;
        try{
            ContentValues meta=new ContentValues();
            meta.put(MediaStore.MediaColumns.IS_PENDING,0);
            for(Uri uri:owned)require(resolver.update(uri,meta,null,null)==1,"系统未能确认相册文件。");
            output.details.put("albumCount",owned.size());
        }catch(IOException|RuntimeException ex){
            close();
            output.details.put("albumProblem","系统未确认相册写入，已保留文案库原文件，请检查相册。");
        }
    }
    void commit(){done=true;owned.clear();}
    @Override public void close(){
        if(done)return;
        for(Uri uri:owned)try{resolver.delete(uri,null,null);}catch(RuntimeException ignored){}
        owned.clear();
    }
}

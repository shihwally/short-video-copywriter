package studio.youguang.wenan;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.DocumentsContract;
import org.json.JSONArray;
import android.webkit.MimeTypeMap;
import android.webkit.WebResourceResponse;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import static studio.youguang.wenan.StudioClient.Problem;

/** Content URIs stay on the native side and are referenced with short-lived opaque IDs. */
final class LocalFiles {
    private final Context context;
    private final ContentResolver resolver;
    private final StudioClient api;
    private final Map<String,Uri> results=new HashMap<>();
    private final Map<String,Entry> entries=Collections.synchronizedMap(new LinkedHashMap<String,Entry>(){
        @Override protected boolean removeEldestEntry(Map.Entry<String,LocalFiles.Entry> e){return size()>128;}
    });
    LocalFiles(Context c,StudioClient api){
        this.context=c;this.resolver=c.getContentResolver();this.api=api;
    }
    void cleanup(){
        for(File dir:new File[]{TransferProvider.cameraFolder(context),context.getCacheDir()}){
            File[] files=dir.listFiles();
            if(files!=null)for(File f:files)if(f.isFile()&&f.getName().matches("([0-9a-f]{32}\\.jpg|(recording|partial).*\\.(m4a|wav|part))")
                &&f.lastModified()<System.currentTimeMillis()-86400000L)f.delete();
        }
    }
    static String id(){return UUID.randomUUID().toString().replace("-","");}
    static String extension(String name){
        int pos=name.lastIndexOf('.');
        return pos<0?"":name.substring(pos+1).toLowerCase(Locale.ROOT);
    }
    static String mime(String ext){
        switch(ext.toLowerCase(Locale.ROOT)){
            case "docx":return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "doc":return "application/msword";
            case "rtf":return "application/rtf";
            case "md":return "text/markdown";
            case "srt":return "application/x-subrip";
            case "json":return "application/json";
            case "csv":return "text/csv";
            case "tsv":return "text/tab-separated-values";
            case "wav":return "audio/wav";
            case "m4a":return "audio/mp4";
            default:String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                return type==null?"application/octet-stream":type;
        }
    }
    static String[] accepted(String list){
        Set<String> types=new LinkedHashSet<>();
        for(String part:list.split(",")){
            String m=part.trim();
            if(m.startsWith("."))types.add(mime(m.substring(1)));
            else if(m.matches("(audio|video|image|application|text)/[a-zA-Z0-9*+.\\-]+"))types.add(m);
        }
        if(list.contains(".md")||list.contains(".srt")||list.contains(".json")||list.contains(".txt")){
            types.add("text/plain");types.add("application/octet-stream");
        }
        if(list.contains(".rtf"))types.add("text/rtf");
        if(list.contains(".csv")){
            types.add("application/vnd.ms-excel");types.add("text/comma-separated-values");types.add("application/csv");
            String deviceMime=MimeTypeMap.getSingleton().getMimeTypeFromExtension("csv");
            if(deviceMime!=null)types.add(deviceMime);
        }
        if(types.isEmpty())types.add("*/*");
        return types.toArray(new String[0]);
    }
    static String safeName(String name){
        String safe=name.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]","_").trim();
        if(safe.length()>165)safe=safe.substring(0,134)+"."+extension(safe).substring(0,Math.min(18,extension(safe).length()));
        return safe;
    }
    static void external(Uri u) throws Problem {
        if(u==null||!"content".equals(u.getScheme())||u.getAuthority()==null||u.getAuthority().contains("@")||
            TransferProvider.AUTHORITY.equalsIgnoreCase(u.getAuthority()))throw new Problem("请在系统文件选择器里选择文件。");
    }
    private final class Entry {
        final Uri uri;final File file;final String name;final long size;
        Entry(Uri u,File f,String n,long s){uri=u;file=f;name=n;size=s;}
        InputStream open() throws IOException {
            InputStream in=file!=null?new FileInputStream(file):resolver.openInputStream(uri);
            if(in==null)throw new Problem("文件无法打开，请重新选择。");
            return in;
        }
        JSONObject add() throws Exception {
            if(size>StudioClient.LIMIT||size==0)throw new Problem("文件为空或超过 1 GB。");
            String key=id();
            entries.put(key,this);
            String type=mime(extension(name));
            String kind=type.startsWith("video/")?"video":type.startsWith("audio/")?"audio":type.startsWith("image/")?"ocr":"doc";
            return new JSONObject().put("id",key).put("name",name).put("size",Math.max(0,size)).put("kind",kind);
        }
    }
    JSONObject add(File file,String label) throws Exception {
        return new Entry(null,file,label,file.length()).add();
    }
    void play(MediaPlayer player,String id) throws IOException {
        Entry e=entries.get(id);
        if(e==null)throw new Problem("原文件无法打开，请重新选择。");
        String type=mime(extension(e.name));
        if(!type.startsWith("audio/")&&!type.startsWith("video/"))throw new Problem("请选择音视频。");
        if(e.file!=null){
            try(FileInputStream in=new FileInputStream(e.file)){player.setDataSource(in.getFD());}
        }else player.setDataSource(context,e.uri);
    }
    WebResourceResponse readBatch(String id) throws IOException {
        Entry e=entries.get(id);
        if(e==null||!extension(e.name).matches("csv|tsv|md|txt|json")||e.size>16*1024*1024)
            return StudioWebView.blocked();
        Map<String,String> headers=new HashMap<>();
        headers.put("Cache-Control","no-store");headers.put("X-Content-Type-Options","nosniff");
        return new WebResourceResponse("application/octet-stream",null,200,"OK",headers,
             limited(e.open(),16*1024*1024+1));
    }
    WebResourceResponse preview(String id,String range) throws IOException {
        Entry entry=entries.get(id);
        if(entry==null)return StudioWebView.blocked();
        String type=mime(extension(entry.name));
        if(!type.matches("(audio|video)/[a-zA-Z0-9._+-]+|image/(jpeg|png|webp|bmp|gif)"))return StudioWebView.blocked();
        Map<String,String> headers=new HashMap<>();
        headers.put("Cache-Control","no-store");
        headers.put("X-Content-Type-Options","nosniff");
        long length=entry.size,from=0,end=length-1;
        boolean partial=length>0&&range!=null&&range.matches("bytes=[0-9]{1,12}-[0-9]{0,12}");
        if(partial){
            int sep=range.indexOf('-');
            from=Long.parseLong(range.substring(6,sep));
            if(sep+1<range.length())end=Math.min(end,Long.parseLong(range.substring(sep+1)));
            if(from>end)return StudioWebView.blocked();
            headers.put("Content-Range","bytes "+from+"-"+end+"/"+length);
        }
        if(length>0){
            headers.put("Content-Length",String.valueOf(end-from+1));headers.put("Accept-Ranges","bytes");
        }
        InputStream stream=entry.open();
        final long count=length>0?end-from+1:StudioClient.LIMIT;
        try{
            while(from>0){
                long skipped=stream.skip(from);
                if(skipped<=0){if(stream.read()<0)throw new EOFException();skipped=1;}
                from-=skipped;
            }
        }catch(IOException e){stream.close();throw e;}
        return new WebResourceResponse(type,null,partial?206:200,partial?"Partial Content":"OK",headers,limited(stream,count));
    }
    private static InputStream limited(InputStream stream,long count){
        return new FilterInputStream(stream){
                long left=count;
                @Override public int read()throws IOException{
                    if(left==0)return -1;
                    int b=in.read();if(b>=0)left--;return b;
                }
                @Override public int read(byte[] b,int off,int len)throws IOException{
                    if(left==0)return -1;
                    int n=in.read(b,off,(int)Math.min(left,len));if(n>0)left-=n;return n;
                }
                @Override public long skip(long n)throws IOException{
                    long skipped=in.skip(Math.min(n,left));left-=skipped;return skipped;
                }
            };
    }
    JSONObject add(Uri u) throws Exception {
        external(u);
        String name="";long length=-1;
        try(Cursor c=resolver.query(u,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(c!=null&&c.moveToFirst()){
                int n=c.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=c.getColumnIndex(OpenableColumns.SIZE);
                if(n>=0&&!c.isNull(n))name=safeName(c.getString(n));
                if(s>=0&&!c.isNull(s))length=c.getLong(s);
            }
        }catch(RuntimeException ignored){}
        if(name.isEmpty())name="分享文件";
        if(extension(name).isEmpty()){
            String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(u));
            if(ext!=null)name+="."+ext;
        }
        return new Entry(u,null,name,length).add();
    }
    private static boolean isDocument(String extension){
        return extension.matches("docx?|pdf|txt|md|srt|rtf|csv");
    }
    /** A user grants one directory via SAF. Inspect metadata only and let the
     * user decide which single document (if any) is submitted. */
    JSONObject scanTree(Uri tree) throws Exception {
        external(tree);
        if(!DocumentsContract.isTreeUri(tree))throw new Problem("请选择一个文件夹。");
        String root=DocumentsContract.getTreeDocumentId(tree);
        ArrayDeque<String[]> queue=new ArrayDeque<>();
        queue.add(new String[]{root,""});
        Set<String> seen=new HashSet<>();
        Map<String,Uri> refs=new HashMap<>();
        JSONArray docs=new JSONArray();
        String[] columns={DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        int count=0,skipped=0;
        long deadline=android.os.SystemClock.elapsedRealtime()+25000;
        boolean truncated=false;
        search:while(!queue.isEmpty()){
            String[] dir=queue.removeFirst();
            if(!seen.add(dir[0]))continue;
            if(seen.size()>200||android.os.SystemClock.elapsedRealtime()>deadline){truncated=true;break;}
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir[0]);
            try(Cursor c=resolver.query(children,columns,null,null,null)){
                if(c==null){skipped++;continue;}
                while(c.moveToNext()){
                    if(++count>8000||docs.length()>=1000||Thread.currentThread().isInterrupted()){truncated=true;break search;}
                    String child=c.getString(0);
                    String name=c.getString(1);
                    if(child==null||name==null||name.startsWith("."))continue;
                    if(DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))){
                        if(dir[1].length()<180)queue.add(new String[]{child,dir[1]+safeName(name)+"/"});
                        else truncated=true;
                    }else if(isDocument(extension(name))){
                        String key=id();
                        refs.put(key,DocumentsContract.buildDocumentUriUsingTree(tree,child));
                        docs.put(new JSONObject().put("ref",key).put("name",safeName(name)).put("folder",dir[1])
                            .put("size",c.isNull(3)?0:c.getLong(3)).put("time",c.isNull(4)?0:c.getLong(4)/1000)
                            .put("ext",extension(name)));
                    }
                }
            }catch(SecurityException|IllegalArgumentException e){skipped++;}
        }
        synchronized(results){results.clear();results.putAll(refs);}
        return new JSONObject().put("items",docs).put("truncated",truncated).put("skipped",skipped);
    }
    JSONObject take(String ref) throws Exception {
        Uri u;
        synchronized(results){u=results.get(ref);}
        if(u==null)throw new Problem("列表已变更，请重新选择文件夹。");
        return add(u);
    }
    JSONObject upload(String handle,StudioClient.Progress progress) throws Exception {
        Entry e=entries.get(handle);
        if(e==null)throw new Problem("找不到原文件，请重新选择。");
        if(e.size>0){
            try(InputStream src=e.open()){return api.upload(e.name,e.size,src,progress);}
        }
        File cache=File.createTempFile("partial",".part",context.getCacheDir());
        try{
            long count;
            try(InputStream src=e.open(); FileOutputStream out=new FileOutputStream(cache)){count=StudioClient.copy(src,out,-1,null);}
            try(InputStream src=new FileInputStream(cache)){return api.upload(e.name,count,src,progress);}
        }finally{cache.delete();}
    }
    static boolean sponsorImage(String asset){
        return "sponsor-wechat.png".equals(asset)||"sponsor-alipay.jpg".equals(asset);
    }
    void save(String path,Uri uri) throws Exception {
        external(uri);
        try(OutputStream out=resolver.openOutputStream(uri,"wt")){
            if(out==null)throw new Problem("目标位置无法写入，请重新选择。");
            if(sponsorImage(path)){
                try(InputStream in=context.getAssets().open(path)){StudioClient.copy(in,out,-1,null);}
            }else if(path.matches("recording/[0-9a-f]{32}")){
                Entry e=entries.get(path.substring(10));
                if(e==null||e.file==null||!e.file.getCanonicalFile().getParentFile().equals(context.getCacheDir().getCanonicalFile())
                   ||!e.file.getName().matches("recording.*\\.(m4a|wav)"))throw new Problem("这段录音已失效。");
                try(InputStream src=e.open()){
                    byte[] buf=new byte[65536];
                    int n;
                    while((n=src.read(buf))!=-1)out.write(buf,0,n);
                }
            }else api.download(path,out);
        }
    }
    void album(String path,String name) throws Exception {
        album(path,name,null);
    }
    /** MediaStore can run out of numeric suffixes for recurring names such as 分享视频.mp4. */
    static String albumName(String input){
        String name=safeName(input),ext=extension(name);
        int dot=name.lastIndexOf('.');
        String stem=dot>0?name.substring(0,dot).trim():"短视频文案";
        int end=stem.offsetByCodePoints(0,Math.min(46,stem.codePointCount(0,stem.length())));
        String stamp=new java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.ROOT).format(new Date());
        return stem.substring(0,end)+"-"+stamp+"-"+UUID.randomUUID().toString().substring(0,8)+"."+ext;
    }
    void saveFrame(Bitmap bitmap,int position) throws Exception {
        String name=String.format(Locale.ROOT,"Wenan-%d-%02d%02d%03d.jpg",System.currentTimeMillis(),
                position/60000,position/1000%60,position%1000);
        album(null,name,bitmap);
    }
    private void album(String path,String name,Bitmap frame) throws Exception {
        if(Build.VERSION.SDK_INT<29)throw new Problem("此系统请点「保存文件」，选择图片或视频文件夹。");
        String type=mime(extension(name));
        boolean video=type.startsWith("video/");
        if(!video&&!type.startsWith("image/"))throw new Problem("只能将图片和视频存入相册。");
        Uri store=video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        ContentValues values=new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME,frame==null?albumName(name):safeName(name));
        values.put(MediaStore.MediaColumns.MIME_TYPE,type);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,(video?"Movies/":"Pictures/")+"短视频文案");
        values.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri uri;
        try{uri=resolver.insert(store,values);}
        catch(IllegalStateException e){throw new Problem("系统相册无法创建新文件。请检查手机存储，或选择「保存文件」。");}
        if(uri==null)throw new Problem("相册无法保存文件。");
        try{
            if(frame==null)save(path,uri);
            else try(OutputStream out=resolver.openOutputStream(uri,"wt")){
                if(out==null||!frame.compress(Bitmap.CompressFormat.JPEG,96,out))
                    throw new Problem("截帧保存失败，请检查相册和存储空间。");
            }
            values.clear();values.put(MediaStore.MediaColumns.IS_PENDING,0);
            if(resolver.update(uri,values,null,null)!=1)throw new Problem("无法将文件加入相册。");
        }catch(Exception e){resolver.delete(uri,null,null);throw e;}
    }
    String pairText(Uri uri) throws Exception{
        external(uri);
        return StudioClient.text(resolver.openInputStream(uri),8192).replaceFirst("^\uFEFF","");
    }
    String decode(Uri uri,File local) throws Exception {
        if(local==null)external(uri);
        Entry source=new Entry(uri,local,"qr.jpg",-1);
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
        try(InputStream in=source.open()){BitmapFactory.decodeStream(in,null,opts);}
        if(opts.outWidth<=0||opts.outHeight<=0)throw new Problem("图片无法打开。");
        int scale=1;
        while(Math.max(opts.outWidth,opts.outHeight)/scale>2400)scale*=2;
        opts.inSampleSize=scale;opts.inJustDecodeBounds=false;
        Bitmap bmp;
        try(InputStream in=source.open()){bmp=BitmapFactory.decodeStream(in,null,opts);}
        if(bmp==null)throw new Problem("图片无法读取，请重拍。");
        int w=bmp.getWidth(),h=bmp.getHeight();int[] pixels=new int[w*h];
        bmp.getPixels(pixels,0,w,0,0,w,h);bmp.recycle();
        RGBLuminanceSource original=new RGBLuminanceSource(w,h,pixels);
        Map<DecodeHintType,Object> hints=new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER,Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET,"UTF-8");
        for(int attempt=0;attempt<3;attempt++){
            LuminanceSource sourceImage=original;
            if(attempt==1)sourceImage=original.crop(w/6,h/6,w*2/3,h*2/3);
            if(attempt==2)sourceImage=original.invert();
            try{
                return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(sourceImage)),hints).getText();
            }catch(ReaderException ignored){}
        }
        throw new Problem("没有读到二维码。请对齐取景框，靠近屏幕后重新拍照。");
    }
}

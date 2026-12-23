package studio.youguang.wenan;

import android.content.Context;
import android.media.MediaDataSource;
import android.webkit.WebResourceResponse;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/** The same job/record contract as the desktop, with durable, private storage on Android. */
final class PhoneStudio {
    private static final String JOB="SELECT id,task,title,state,pct,note,updated,history FROM jobs ";
    private final Context app;
    private final StudioClient client;
    final PhoneModels models;
    final PhoneStore store;
    private final PhoneSpeech speech;
    private final PhoneLinks links;
    private final ExecutorService queue=Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService idle=Executors.newSingleThreadScheduledExecutor();
    private volatile ScheduledFuture<?> cleanup;
    private volatile String executing="",currentTask="";
    private volatile PhoneAccelerator accelerator;
    private volatile boolean generating;
    private final Object lifecycle=new Object();
    private final Map<String,PhoneOnline> previews=Collections.synchronizedMap(
            new LinkedHashMap<String,PhoneOnline>(){
                @Override protected boolean removeEldestEntry(Map.Entry<String,PhoneOnline> oldest){
                    return size()>12;
                }
            });
    private final AtomicInteger pending=new AtomicInteger();
    private static final class Cancelled extends IOException{}
    PhoneStudio(Context context,StudioClient api)throws Exception{
        app=context;client=api;models=new PhoneModels(app);store=new PhoneStore(models);
        speech=new PhoneSpeech(models);links=new PhoneLinks(models,speech);
        store.exec("UPDATE jobs SET state='error',note='上次处理被系统中断，可以点重新处理。',updated=? WHERE state IN ('queued','running')",now());
    }
    private String title(JSONObject b)throws Exception{
        String kind=b.optString("task");JSONArray inputs=items(b,"uploads");
        String label=models.rules.getJSONObject("labels").optString(kind);
        if(kind.equals("create"))label=PhoneWriter.validate(models,b).title;
        if(kind.equals("local_media"))label="相册视频提取";
        require(!label.isEmpty(),"请选择可用的工具。");
        JSONArray formats=part(models.rules,"extensions").optJSONArray(kind);
        if(kind.equals("local_media"))formats=models.rules.getJSONArray("video");
        if(formats==null){
            require(inputs.length()==0,"当前工具不需要文件。");
            if(!kind.equals("create"))input(b.optString("text"),200000);
        }else{
            require(kind.equals("join")?inputs.length()>=2&&inputs.length()<=8:inputs.length()==1,"请检查所选文件数量。");
            for(int i=0;i<inputs.length();i++)require(has(formats,ext(store.path(inputs.getString(i)).getName())),"所选文件格式与当前工具不匹配。");
        }
        return label;
    }
    private JSONObject submit(JSONObject body,String mode)throws Exception{
        return submit(body,mode,null);
    }
    private JSONObject submit(JSONObject body,String mode,PhoneOnline approved)throws Exception{
        // Snapshot the paired account now. A queued single transfer must never follow a later pairing.
        final PhoneAccelerator once=mode.equals("single-link")?new PhoneAccelerator(client):null;
        final JSONObject b=new JSONObject(body.toString());
        final String key=id(),task=b.getString("task");
        if(part(b,"options").optBoolean("toAlbum"))
            require(task.equals("link_media")&&mode.equals("phone")&&client.mode().equals("phone"),
                    "请切回手机模式再下载到相册。");
        synchronized(lifecycle){
            store.atomic(()->{
                require(store.one("SELECT count(*) n FROM jobs WHERE state IN ('queued','running')").getInt("n")<6,"已有多项任务进行中，请等待一项完成。");
                store.exec("INSERT INTO jobs VALUES(?,?,?,'queued','已排队',0,?,?,NULL,?,?,NULL)",key,task,title(b),now(),now(),b.toString(),mode);
                return true;
            });
            if(cleanup!=null)cleanup.cancel(false);
            if(pending.getAndIncrement()==0)PhoneTasks.begin(app);
            queue.execute(()->run(key,task,b,mode,once,approved));
        }
        return obj("id",key);
    }
    private void progress(String key,int percent,String note)throws Exception{
        JSONObject state=store.one("SELECT state FROM jobs WHERE id=?",key);
        if(state==null||!state.getString("state").matches("queued|running"))throw new Cancelled();
        store.exec("UPDATE jobs SET note=?,state='running',pct=max(pct,?),updated=? WHERE id=? AND state IN ('queued','running')",
                clip(note,220),Math.min(percent,98),now(),key);
        PhoneTasks.update(percent,clip(note,110));
    }
    private Result perform(JSONObject b,File dir,List<File> files,Progress p)throws Exception{
        String task=b.getString("task"),text=b.optString("text");
        JSONObject options=part(b,"options");PhoneWriter writer=new PhoneWriter(models,p);
        switch(task){
            case "create":return writer.create(b);
            case "rewrite":case "translate":return writer.transform(task,text,options);
            case "link_text":case "link_media":return links.resolve(task,text,dir,p,options.optString("terms"),options.optString("articleVideo"));
            case "local_media":{
                File input=files.get(0);PhoneVideo.Info info=PhoneVideo.probe(input);
                require(info.video,"没有读到画面。");
                String suffix=ext(input.getName());File target=new File(dir,"相册视频"+suffix);
                p.set(30,"复制相册中的原视频");
                try(InputStream in=new FileInputStream(input);OutputStream out=new FileOutputStream(target)){
                    StudioClient.copy(in,out,input.length(),null);
                }
                return new Result(String.format(Locale.CHINA,"已导入相册视频，时长 %.1f 秒。",info.seconds),obj("duration",info.seconds)).add(target);
            }
            case "video":case "audio":case "voice":return speech.transcribe(files.get(0),dir,p,options.optString("terms"));
            case "tts":return speech.speak(text,options,dir,p);
            case "doc":return PhoneDocuments.document(app,files.get(0),p);
            case "ocr":case "caption":
                try(PhoneImages pictures=new PhoneImages()){return pictures.picture(files.get(0),task,options,dir,writer,p);}
            case "md5":case "watermark":case "audio_extract":case "trim":case "join":return PhoneVideo.edit(task,files,options,dir,p);
            case "summary":case "compare":case "censor":case "keywords":return PhoneText.transform(models.rules,task,text,options);
            default:throw new Failure("工具不存在。");
        }
    }
    private void run(String key,String task,JSONObject b,String mode,PhoneAccelerator once,PhoneOnline approved){
        File folder=new File(store.temp,"job-"+key);List<File> staged=new ArrayList<>();
        final boolean toAlbum=task.equals("link_media")&&mode.equals("phone")&&part(b,"options").optBoolean("toAlbum");
        PhoneAlbum album=new PhoneAlbum(app);
        Progress p=(pct,s)->{
            generating=s.matches("手机 [24]B .*");
            progress(key,pct,s);
        };
        try{
            executing=key;currentTask=task;p.set(1,"准备素材");
            dir(folder);List<File> inputs=new ArrayList<>();JSONArray ids=items(b,"uploads");
            for(int i=0;i<ids.length();i++)inputs.add(store.path(ids.getString(i)));
            Result compiled=null;String fallback="";
            if(approved!=null){
                require(mode.equals("phone")&&client.mode().equals("phone")&&task.equals("link_media")
                        &&inputs.isEmpty()&&approved.share.equals(b.optString("text")),"请重新确认这条分享链接。");
                compiled=links.approvedVideo(approved,folder,p);
                compiled.details.put("engine","phone");
            }else if(once!=null){
                require(task.equals("link_media")&&inputs.isEmpty()&&client.mode().equals("phone"),"当前模式已变更，请重新确认。");
                try{
                    accelerator=once;compiled=once.tryDesktop(b,inputs,folder,p);
                    require(!compiled.files.isEmpty(),"电脑没有取得可下载的文件。");
                }catch(Cancelled e){throw e;}
                catch(Exception e){
                    idle.execute(once::cancel);
                    if(e instanceof Failure)throw e;
                    throw new Failure("未能从已配对电脑收回视频，请检查电脑连接或改用手机提取。");
                }finally{accelerator=null;}
            }else if(mode.equals("auto")&&!task.equals("local_media")){
                if(client.paired()){
                    PhoneAccelerator a=new PhoneAccelerator(client);
                    try{accelerator=a;compiled=a.tryDesktop(b,inputs,folder,p);}
                    catch(Cancelled cancelled){throw cancelled;}
                    catch(Exception remote){
                        fallback="电脑不可用，已由手机完成。";
                        p.set(6,"电脑不可用，转为手机处理");
                        if(client.paired())idle.execute(a::cancel);
                    }finally{accelerator=null;}
                }else fallback="未配对电脑，已由手机完成。";
            }
            if(compiled==null){
                p.set(5,"手机本地处理");
                compiled=perform(b,folder,inputs,p);
                compiled.details.put("engine","phone");
            }
            if(!fallback.isEmpty())compiled.details.put("fallback",fallback);
            p.set(96,"保存结果到手机");
            Result r=compiled;String hist=id(),content=input(r.text,200000);
            if(toAlbum){
                p.set(97,"正在把原文件保存到相册");
                album.prepare(folder,r,p);
                p.set(99,"正在核对相册文件");
            }
            JSONObject req=obj();
            if(task.equals("create"))for(String k:new String[]{"key","fields","tone"})if(b.has(k))req.put(k,b.get(k));
            store.atomic(()->{
                JSONObject j=store.one("SELECT state,title FROM jobs WHERE id=?",key);
                if(j==null||!j.optString("state").equals("running"))throw new Cancelled();
                if(toAlbum)album.publish(r);
                store.exec("INSERT INTO history VALUES(?,?,?,?,?,?,?,?,0)",hist,task,j.getString("title"),content,
                        r.details.toString(),req.toString(),now(),now());
                for(File file:r.files){
                    require(file.getCanonicalPath().startsWith(folder.getCanonicalPath()+File.separator),"文件位置不正确。");
                    store.saveFile(file,file.getName(),hist,staged);
                }
                store.exec("UPDATE jobs SET state='done',pct=100,note=?,updated=?,history=?,payload='' WHERE id=?",
                        r.details.has("albumCount")?"已保存到相册":r.details.has("albumProblem")?"已存文案库 · 请检查相册":
                        r.details.optString("engine").equals("desktop")?"电脑加速完成 · 已存手机":"手机处理完成",now(),hist,key);
                return true;
            });
            album.commit();staged.clear();
        }catch(Cancelled ignored){}
        catch(Exception|LinkageError|OutOfMemoryError e){
            String reason=e instanceof Failure||e instanceof StudioClient.Problem?e.getMessage():
                    e instanceof OutOfMemoryError?"手机内存不足，请关闭其他应用后再试。":
                    e instanceof LinkageError?"该设备未能加载处理引擎，请检查安装包。":
                    e instanceof IOException?"文件读取或保存失败，请确认原文件、网络及手机剩余空间。":"手机处理没有完成，请检查输入后重试。";
            if(e instanceof PhoneSources.ArticlePrompt){
                JSONArray choices=((PhoneSources.ArticlePrompt)e).choices;
                JSONObject saved=obj("task",task,"text",b.optString("text"),"options",part(b,"options"),"articleChoices",choices);
                store.exec("UPDATE jobs SET state='choose_video',note=?,payload=?,updated=? WHERE id=? AND state IN ('queued','running')",
                        reason,saved.toString(),now(),key);
            }else{
                if(e instanceof PhoneOnline&&mode.equals("phone")&&approved==null&&task.equals("link_media")){
                    PhoneOnline choice=(PhoneOnline)e;
                    choice.toAlbum=toAlbum;
                    previews.put(key,choice);
                }
                if((app.getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0&&!(e instanceof Failure)){
                    // Only static call sites. Exception messages may contain URLs or personal data.
                    StringBuilder site=new StringBuilder();
                    for(StackTraceElement frame:e.getStackTrace()){
                        if(!frame.getClassName().startsWith("studio.youguang.wenan."))continue;
                        site.append(" ").append(frame.getFileName()).append("#").append(frame.getLineNumber());
                        if(site.length()>110)break;
                    }
                    android.util.Log.e("WenanQA",task+" "+e.getClass().getSimpleName()+site);
                }
                store.exec("UPDATE jobs SET state='error',note=?,updated=? WHERE id=? AND state IN ('queued','running')",reason,now(),key);
            }
        }finally{
            album.close();generating=false;executing="";currentTask="";accelerator=null;
            for(File file:staged)discard(file);discard(folder);
            synchronized(lifecycle){
                if(pending.decrementAndGet()==0){
                    PhoneTasks.end(app);
                    scheduleRelease();
                }
            }
        }
    }
    private void scheduleRelease(){
        synchronized(lifecycle){
            if(cleanup!=null)cleanup.cancel(false);
            cleanup=idle.schedule(()->{
                if(pending.get()==0){
                    speech.release();
                    try{OnDeviceModel.release();}catch(LinkageError ignored){}
                }
            },100,TimeUnit.SECONDS);
        }
    }
    private void cancel(String key)throws Exception{
        store.exec("UPDATE jobs SET state='cancelled',note='已取消',updated=?,payload='' WHERE id=? AND state IN ('queued','running')",now(),key);
        if(!key.equals(executing))return;
        PhoneAccelerator a=accelerator;if(a!=null)idle.execute(a::cancel);
        if(currentTask.startsWith("link"))links.cancel();
        if(generating)try{OnDeviceModel.abort();}catch(LinkageError ignored){}
        if(currentTask.matches("video|audio|voice|md5|watermark|trim|link_text|link_media|audio_extract|join|tts"))
            try{PhoneVideo.cancel();}catch(LinkageError ignored){}
    }
    JSONObject post(String op,JSONObject b,String mode)throws Exception{
        String key=b.optString("id");
        switch(op){
            case "dictate":try{return speech.dictate(b.optString("pcm"));}finally{scheduleRelease();}
            case "single_link":{
                require(mode.equals("phone")&&client.paired(),"请先配对自己的电脑。");
                String url=PhoneLinks.link(b.optString("text")).newBuilder().fragment(null).build().toString();
                return submit(obj("task","link_media","text",url,"options",obj()),"single-link");
            }
            case "submit":return submit(b,mode);
            case "resolve_once":{
                require(mode.equals("phone")&&client.mode().equals("phone"),"请选择手机模式后再试。");
                PhoneOnline choice=previews.get(key);
                require(choice!=null,"这次确认已失效，请重新打开分享链接。");
                PhoneOnline selected=choice.select(b);
                require(store.one("SELECT id FROM jobs WHERE id=? AND state='error' AND task='link_media'",key)!=null
                        &&previews.remove(key)==choice,"这次确认已失效，请重新打开分享链接。");
                return submit(obj("task","link_media","text",selected.share,"options",obj("toAlbum",selected.toAlbum)),"phone",selected);
            }
            case "job":{
                JSONObject j=store.one(JOB+"WHERE id=?",key);
                require(j!=null,"没有找到该任务。");
                if(mode.equals("phone")&&j.optString("state").equals("error")&&j.optString("task").equals("link_media")){
                    PhoneOnline choice=previews.get(key);
                    if(choice!=null&&choice.current())j.put("onlinePreview",choice.summary());
                }
                if(j.optString("state").equals("choose_video")&&j.optString("task").matches("link_media|link_text")){
                    JSONObject row=store.one("SELECT payload FROM jobs WHERE id=?",key);
                    if(row!=null&&!row.optString("payload").isEmpty()){
                        JSONArray entries=items(new JSONObject(row.getString("payload")),"articleChoices");
                        JSONArray choices=new JSONArray();
                        for(int i=0;i<Math.min(30,entries.length());i++){
                            JSONObject item=entries.getJSONObject(i);
                            choices.put(obj("number",item.optInt("number"),"seconds",item.optInt("seconds")));
                        }
                        if(choices.length()>0)j.put("articleChoices",choices);
                    }
                }
                if(key.equals(executing)&&generating&&j.optString("state").equals("running")){
                    int count=OnDeviceModel.count();
                    if(count>0)j.put("note",j.optString("note")+" · 已生成 "+count+" 个词元");
                }
                return j;
            }
            case "jobs":return obj("items",store.many(JOB+"ORDER BY created DESC,rowid DESC LIMIT 80"));
            case "cancel":cancel(key);return obj();
            case "retry_job":{
                JSONObject j=store.one("SELECT payload FROM jobs WHERE id=? AND state=?",key,b.has("articleIndex")?"choose_video":"error");
                require(j!=null&&!j.optString("payload").isEmpty(),"记录不能重试，请重新选择素材。");
                JSONObject retry=new JSONObject(j.getString("payload"));
                JSONArray choices=items(retry,"articleChoices");
                retry.remove("articleChoices");
                if(b.has("articleIndex")){
                    int index=b.optInt("articleIndex",-1);
                    require(retry.optString("task").matches("link_media|link_text")&&index>=0&&index<Math.min(30,choices.length()),
                            "请选择原文中可用的视频。");
                    JSONObject opts=part(retry,"options");
                    opts.put("articleVideo",choices.getJSONObject(index).getString("id"));
                    retry.put("options",opts);
                }
                return submit(retry,part(retry,"options").has("articleVideo")?"phone":mode);
            }
            default:return store.api(op,b);
        }
    }
    void download(String path,OutputStream out)throws Exception{
        if(path.equals("notes.json")){store.backup(out);return;}
        if(path.equals("template.csv")){out.write(utf("\ufeff分类,标题,正文\r\n旅行,清晨的车站,\"列车进站时，天刚好亮起来。\"\r\n"));return;}
        String[] pieces=path.split("/");
        if(pieces[0].equals("export")){PhoneDocuments.export(store.detail(pieces[1]),pieces[2],out);return;}
        File f=store.path(pieces[1]);
        try(FileInputStream in=new FileInputStream(f)){StudioClient.copy(in,out,f.length(),null);}
    }
    MediaDataSource source(String key,long size)throws Exception{
        File f=store.path(key);require(f.length()==size,"视频不完整。");
        RandomAccessFile input=new RandomAccessFile(f,"r");
        return new MediaDataSource(){
            @Override public long getSize(){return size;}
            @Override public synchronized int readAt(long pos,byte[] bytes,int offset,int n)throws IOException{
                if(pos<0||pos>=size)return -1;
                input.seek(pos);return input.read(bytes,offset,(int)Math.min(n,size-pos));
            }
            @Override public synchronized void close()throws IOException{input.close();}
        };
    }
    WebResourceResponse preview(String key,String range)throws Exception{
        File f=store.path(key);String mime=mime(f.getName());require(mime.matches("(image|audio|video)/[\\w.+-]+"),"不支持预览该内容。");
        long size=f.length(),start=0,end=size-1;boolean partial=range!=null&&range.matches("bytes=\\d+-\\d*|bytes=-\\d+");
        if(partial){
            String[] parts=range.substring(6).split("-",-1);
            if(parts[0].isEmpty())start=Math.max(0,size-Long.parseLong(parts[1]));
            else{start=Long.parseLong(parts[0]);if(!parts[1].isEmpty())end=Math.min(end,Long.parseLong(parts[1]));}
        }
        require(start>=0&&end>=start&&end<size,"预览范围无效。");
        long length=end-start+1;Map<String,String> headers=new HashMap<>();
        headers.put("Content-Length",Long.toString(length));headers.put("Accept-Ranges","bytes");headers.put("Cache-Control","no-store");
        if(partial)headers.put("Content-Range","bytes "+start+"-"+end+"/"+size);
        FileInputStream in=new FileInputStream(f);in.getChannel().position(start);
        FilterInputStream input=new FilterInputStream(in){
            long left=length;
            @Override public int read()throws IOException{
                if(left<=0)return -1;int v=super.read();if(v>=0)left--;return v;
            }
            @Override public int read(byte[] bytes,int off,int requested)throws IOException{
                if(left<=0)return -1;int n=super.read(bytes,off,(int)Math.min(left,requested));if(n>0)left-=n;return n;
            }
            @Override public long skip(long n)throws IOException{long count=super.skip(Math.min(left,n));left-=count;return count;}
            @Override public int available()throws IOException{return (int)Math.min(left,super.available());}
        };
        return new WebResourceResponse(mime,null,partial?206:200,partial?"Partial Content":"OK",headers,input);
    }
}

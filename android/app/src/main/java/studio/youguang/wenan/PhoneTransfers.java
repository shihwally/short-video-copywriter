package studio.youguang.wenan;

import okhttp3.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Stream bytes to the job's private directory, then probe and mux local files only. */
final class PhoneTransfers {
    private final PhoneLinks links;
    private final PhoneSources sources;
    private final File dir;
    private final Progress progress;
    private final String referer;
    private long until;
    private final Set<String> tried=new HashSet<>();
    private long received;
    private long attempt;
    private static final long LIMIT=StudioClient.LIMIT;
    String diagnostic="";
    private double expected;
    private String contentType;
    private boolean expectAudio;
    private String expectedHost="";
    private PhoneOnline approved;
    void restrictTo(PhoneOnline choice){
        approved=choice;
        restrictTo(choice.mediaHost);
        if(choice instanceof PhonePublicFiles||choice instanceof PhonePostFiles||choice instanceof PhoneVideoJob
                ||choice instanceof PhoneVimeo||choice instanceof PhoneYouTubeFile||choice instanceof PhoneOnline.Facebook)
            until=System.nanoTime()+java.util.concurrent.TimeUnit.HOURS.toNanos(2);
    }
    void restrictTo(String host){expectedHost=host;}
    PhoneTransfers(PhoneLinks owner,PhoneSources sources,File dir,Progress p,HttpUrl origin){
        links=owner;this.sources=sources;this.dir=dir;progress=p;
        String name=sources.site(origin);
        referer=name.equals("哔哩哔哩")?"https://www.bilibili.com/":
                (name.isEmpty()?"":"https://"+origin.host()+"/");
        until=System.nanoTime()+1_800_000_000_000L;
    }
    private Response get(HttpUrl url)throws Exception{return get(url,null);}
    private Response get(HttpUrl url,PhoneRecovery.FileState recovery)throws Exception{
        require(System.nanoTime()<until,"下载时间过长。");
        Request.Builder b=links.request(url);
        if(!expectedHost.isEmpty()){
            if(approved!=null)approved.checkTarget(url);
            else PhoneOnline.validateMedia(url.toString(),expectedHost);
            b.tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE);
        }
        if(!referer.isEmpty()&&(!(approved instanceof PhoneOnline.Reddit)||url.host().equals(expectedHost)))
            b.header("Referer",referer);
        if(recovery!=null)recovery.request(b);
        Response r=links.exchange(b.build(),false);
        int status=r.code();
        if(approved!=null&&status>=500&&status<600){
            r.close();
            throw new Failure("在线服务暂时无法交付完整视频（"+status+"）。未写入相册。");
        }
        if(status==401||status==403||status==429||status==410){
            r.close();
            throw new Failure(status==429?"来源平台限制了访问，请稍后再试。":
                    status==410?"视频地址已过期，请重新分享。":"平台未授权下载该视频，未保存不完整的文件。");
        }
        return r;
    }
    private static String transferred(long bytes){
        if(bytes==0)return "0 KB";
        if(bytes<1_048_576)return Math.max(1,bytes/1024)+" KB";
        return String.format(Locale.ROOT,"%.1f MB",bytes/1048576.0);
    }
    // Never use bytes received before a reconnect to estimate the new connection's speed.
    static String transferStatus(String label,long written,long size,long sinceResume,long elapsedNs){
        String text=label+" · "+transferred(written)+(size>0?" / "+transferred(size):"");
        if(elapsedNs<4_000_000_000L||sinceResume<=0||size==written)return text;
        double bytesPerSecond=sinceResume*1e9/elapsedNs;
        text+=" · "+(bytesPerSecond<1024?Math.max(1,Math.round(bytesPerSecond))+" B":
                transferred(Math.round(bytesPerSecond)))+"/s";
        if(size<=written)return text;
        long seconds=(long)Math.ceil((size-written)/bytesPerSecond);
        if(seconds>7200)return text+" · 当前网速较慢";
        if(seconds<60)return text+" · 约剩 "+seconds+" 秒";
        long mins=(seconds+59)/60;
        return text+" · 约剩 "+(mins<60?mins+" 分":mins/60+" 小时"+(mins%60>0?" "+mins%60+" 分":""));
    }
    private void bytes(HttpUrl url,FileOutputStream target,File partial,String label)throws Exception{
        boolean segment=partial==null;
        long fixedSize=approved instanceof PhoneVideoJob?((PhoneVideoJob)approved).finishedSize():0;
        PhoneRecovery.FileState recovery=!segment&&approved!=null&&PhoneRecovery.eligible(links.request(url)
                .tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE).build())?new PhoneRecovery.FileState(fixedSize):null;
        for(;;){
            boolean reading=false;
            try(Response r=get(url,recovery)){
                ResponseBody body=r.body();
                if(recovery==null)require(r.code()==200&&body!=null,"来源没有提供完整文件。");
                long written=0;
                if(recovery!=null){
                    long previous=target.getChannel().size();
                    written=recovery.start(r,previous);
                    if(previous!=written){
                        require(written==0&&attempt>=previous,"无法安全续传，已停止下载。");
                        target.getChannel().truncate(0);
                        attempt-=previous;
                    }
                    target.getChannel().position(written);
                }
                String type=r.header("Content-Type","").toLowerCase(Locale.ROOT).split(";")[0].trim();
                if(approved!=null)approved.checkStream(url,type,r.header("Content-Disposition",""));
                require(!type.startsWith("image/")&&!type.startsWith("text/")&&!type.contains("json")&&!type.contains("html"),"网页或封面无法作为视频保存。");
                if(!segment)contentType=type;
                long size=body.contentLength();
                if(approved instanceof PhoneYouTubeFile)((PhoneYouTubeFile)approved).checkSize(size);
                if(approved instanceof PhoneVimeo)require(size>0,"没有取得 Vimeo 完整文件的大小，请稍后再试。");
                require(size<=LIMIT-attempt,"视频超过 1 GB 处理上限。");
                require(dir.getUsableSpace()>Math.max(size,0)+67108864,"手机剩余存储不足。");
                if(recovery!=null)size=recovery.length();
                long last=written,reported=System.nanoTime();
                try(InputStream in=body.byteStream()){
                    if(recovery!=null)received+=recovery.confirm(partial,in);
                    long resumedAt=written,startedAt=System.nanoTime();
                    byte[] buffer=new byte[131072];
                    for(;;){
                        reading=true;
                        int n=in.read(buffer);
                        if(n<0&&size>=0&&written<size)throw new EOFException("incomplete media");
                        reading=false;
                        if(n<0)break;
                        received+=n;attempt+=n;written+=n;
                        require(attempt<=LIMIT&&received<=LIMIT*2,"视频超过 1 GB 处理上限。");
                        require(System.nanoTime()<until&&!links.stopped(),"下载已取消或超时。");
                        target.write(buffer,0,n);
                        long now=System.nanoTime();
                        if(!segment&&(written>=last||now-reported>=5_000_000_000L)){
                            progress.set(15+(size>0?(int)(56*written/size):0),
                                    transferStatus(label,written,size,written-resumedAt,now-startedAt));
                            last=written+1048576;
                            reported=now;
                        }
                    }
                }
                require(written>0&&(size<0||written==size),"媒体下载不完整。");
                if(!segment&&approved instanceof PhoneVideoJob)((PhoneVideoJob)approved).checkSize(written);
                if(!segment&&approved instanceof PhonePostFiles)((PhonePostFiles)approved).checkSize(written);
                return;
            }catch(IOException e){
                if(!reading||recovery==null||links.stopped()||System.nanoTime()>=until
                        ||!PhoneRecovery.interrupted(e)||!recovery.prepare(target.getChannel().size()))throw e;
                progress.set(15,recovery.offset()>0?"网络中断，正在核对文件并续传":"网络中断，正在重新读取同一个文件");
            }finally{links.finished();}
            links.pauseForRecovery();
        }
    }
    private File single(String addr,String base,String label)throws Exception{
        File temp=new File(dir,base+".part");
        try(FileOutputStream output=new FileOutputStream(temp)){
            bytes(PhoneLinks.checked(addr),output,temp,label);
        }
        String ext=contentType.contains("webm")?".webm":contentType.contains("mpeg")&&contentType.startsWith("audio/")?".mp3":
                base.equals("audio")?".m4a":".mp4";
        File actual=new File(dir,base+ext);
        require(temp.renameTo(actual),"无法写入视频。");
        return actual;
    }
    private JSONObject readList(String address)throws Exception{
        HttpUrl u=PhoneLinks.checked(address);
        try(Response response=get(u)){
            require(response.code()==200&&response.body()!=null,"站点未返回播放列表。");
            String doc=new String(bounded(response.body().byteStream(),2<<20),StandardCharsets.UTF_8);
            return sources.manifest(response.request().url(),doc);
        }finally{links.finished();}
    }
    private void segments(JSONObject plan,File destination,String label)throws Exception{
        JSONArray urls=items(plan,"segments");
        require(urls.length()>0&&urls.length()<=2049,"未取得有效的完整分段。");
        try(FileOutputStream output=new FileOutputStream(destination)){
            long tick=0;
            for(int i=0;i<urls.length();i++){
                if(System.nanoTime()>tick||i==urls.length()-1){
                    progress.set(15+57*i/urls.length(),label+" · 第 "+(i+1)+" / "+urls.length()+" 段");
                    tick=System.nanoTime()+500_000_000;
                }
                bytes(PhoneLinks.checked(urls.getString(i)),output,null,label);
            }
        }
    }
    static void verifyTracks(PhoneVideo.Info v,PhoneVideo.Info a,boolean soundOnly)throws Failure{
        double length=v.videoSeconds>0?v.videoSeconds:v.seconds;
        require(v.video&&a.audio&&(!soundOnly||!a.video)&&length>0&&a.seconds>0
                &&Math.abs(length-a.seconds)<=Math.max(1.5,Math.min(4,length*.01)),
                "音轨和画面长度不一致，已停止保存。");
    }
    private void merge(File video,File audio,File result)throws Exception{
        progress.set(79,audio==null?"正在封装视频":"正在合并声音和画面");
        require(dir.getUsableSpace()>video.length()+(audio==null?0:audio.length())+67108864,"手机空间不足，无法合并音视频。");
        List<String> args=PhoneVideo.src(video);
        if(audio!=null){
            args.addAll(PhoneVideo.src(audio));
            expectAudio=true;
        }
        Collections.addAll(args,"-map","0:v:0","-map",audio==null?"0:a:0?":"1:a:0","-c:v","copy",
                "-c:a","aac","-b:a","160k","-movflags","+faststart",result.getAbsolutePath());
        PhoneVideo.run(args);
    }
    private File hls(String url,File result)throws Exception{
        String sound="";
        JSONObject data=readList(url);
        for(int i=0;i<2&&data.has("next");i++){
            if(!data.optString("audio").isEmpty())sound=data.optString("audio");
            data=readList(data.getString("next"));
        }
        if(data.optDouble("duration",0)>0)expected=Math.max(expected,data.optDouble("duration"));
        File v=new File(dir,"video.part"),a=sound.isEmpty()?null:new File(dir,"audio.part");
        segments(data,v,"正在下载视频");
        if(a!=null){
            JSONObject soundList=readList(sound);
            if(soundList.has("next"))soundList=readList(soundList.getString("next"));
            segments(soundList,a,"正在下载音频");
        }
        merge(v,a,result);
        return result;
    }
    private interface TrackCheck { void verify(PhoneVideo.Info media)throws Failure; }

    private static void repack(File source,File result,Progress ui,TrackCheck check)throws Exception{
        require(source.isFile()&&!result.exists(),"无法封装相册文件。");
        require(result.getParentFile().getUsableSpace()>source.length()+67108864L,"手机空间不足，无法封装相册文件。");
        ui.set(77,"核对视频和音轨是否完整");
        PhoneVideo.Info before=PhoneVideo.probe(source);
        check.verify(before);
        // Some services deliver fragmented MP4 with an empty movie duration.
        // Android's gallery needs a finalised movie header and seek index.
        // Read both streams through EOF, copying packets without re-encoding.
        ui.set(81,"正在生成相册播放索引，保留原画质和声音");
        List<String> scan=PhoneVideo.src(source);
        Collections.addAll(scan,"-xerror","-map","0:v:0","-map","0:a:0","-c","copy",
                "-movflags","+faststart",result.getAbsolutePath());
        PhoneVideo.run(scan);
        PhoneVideo.Info after=PhoneVideo.probe(result);
        check.verify(after);
        require(after.width==before.width&&after.height==before.height&&after.codec.equals(before.codec)
                &&Math.abs(after.videoSeconds-before.videoSeconds)<.12
                &&Math.abs(after.audioSeconds-before.audioSeconds)<.12,"封装前后视频或声音不一致，未保存。");
    }
    static PhoneVideo.Info verify(File f,double duration,boolean audio)throws Exception{
        require(f.length()>0&&f.length()<=LIMIT,"视频大小超出处理范围。");
        PhoneVideo.Info info=PhoneVideo.probe(f);
        require(info.video&&info.width>0&&info.height>0,"返回的文件没有视频画面。");
        require(!audio||info.audio,"视频缺少音轨。");
        if(duration>0){
            // Some public files include a three-second publisher end card. Never accept
            // a short preview merely because a longer audio track fills the container.
            double footage=info.videoSeconds>0?info.videoSeconds:info.seconds;
            double shortfall=Math.min(3.0,Math.max(.55,duration*.015));
            require(footage+shortfall>=duration&&info.seconds<=duration+Math.max(4,duration*.025),
                    "平台只返回了部分视频。");
        }
        PhoneVideo.verifyPicture(f,info);
        return info;
    }
    File first(JSONObject options,boolean text)throws Exception{
        if("channels".equals(options.optString("origin")))restrictTo("finder.video.qq.com");
        JSONArray plans=items(options,"plans");
        for(int i=0;i<Math.min(7,plans.length());i++){
            JSONObject plan=plans.getJSONObject(i);
            String kind=plan.optString("kind"),url=plan.optString("url");
            if(!tried.add(kind+"\n"+url+"\n"+plan.optString("audio"))||url.isEmpty())continue;
            require(!links.stopped(),"已取消。");
            File result=new File(dir,"分享视频.mp4");
            boolean success=false;
            attempt=0;expectAudio=approved instanceof PhonePostFiles||approved instanceof PhoneVideoJob||approved instanceof PhoneVimeo||approved instanceof PhoneYouTubeFile;
            expected=options.optDouble("seconds",0);
            try{
                progress.set(13,"已找到作品，正在读取"+(kind.equals("audio")?"音频":"视频"));
                switch(kind){
                    case "pair":{
                        File audio=single(plan.getString("audio"),"audio","正在读取音轨");
                        File video=single(url,"video","正在读取视频");
                        if(approved instanceof PhonePublicFiles){
                            verifyTracks(PhoneVideo.probe(video),PhoneVideo.probe(audio),false);
                        }
                        merge(video,audio,result);break;
                    }
                    case "hls":hls(url,result);if(approved instanceof PhoneVideoLists)expectAudio=true;break;
                    case "audio":{
                        require(text,"不能将音频作为视频保存。");
                        File audio=single(url,"audio","正在读取音频");
                        require(PhoneVideo.probe(audio).audio,"音轨无效。");
                        result=new File(dir,"分享音频"+ext(audio.getName()));
                        require(audio.renameTo(result),"未能保存音频。");break;
                    }
                    case "full":{
                        File media=single(url,"video","正在读取视频");
                        if(approved instanceof PhoneOnline.Reddit&&plan.has("optionalAudio")){
                            expectAudio=true;
                            PhoneVideo.Info original=PhoneVideo.probe(media);
                            if(!original.audio){
                                File sound;
                                try{
                                    sound=single(plan.getString("optionalAudio"),"audio","正在读取 Reddit 原帖音轨");
                                }catch(Failure e){throw e;}
                                catch(IOException e){
                                    throw new Failure("只取得画面，未连上 Reddit 原帖的音频服务器。没有保存无声副本。");
                                }
                                verifyTracks(original,PhoneVideo.probe(sound),true);
                                progress.set(84,"正在手机合并同帖音画");
                                merge(media,sound,result);
                                ((PhoneOnline.Reddit)approved).mergedAudio=true;
                                break;
                            }
                        }
                        result=new File(dir,"分享视频"+ext(media.getName()));
                        if(approved instanceof PhoneYouTubeFile){
                            repack(media,result,progress,((PhoneYouTubeFile)approved)::checkTracks);
                        }else if(approved instanceof PhonePostFiles&&((PhonePostFiles)approved).needsAlbumContainer()){
                            repack(media,result,progress,tracks->((PhonePostFiles)approved).verifyTimeline(tracks,expected));
                        }else require(media.renameTo(result),"未能保存视频。");
                        break;
                    }
                    default:continue;
                }
                if(!kind.equals("audio")){
                    progress.set(89,"核对视频时长与画面");
                    if(approved instanceof PhonePublicFiles&&options.has("possibleMilliseconds")){
                        PhoneVideo.Info measured=PhoneVideo.probe(result);
                        expected=((PhonePublicFiles)approved).expectedSeconds(options,
                                measured.videoSeconds>0?measured.videoSeconds:measured.seconds);
                    }
                    PhoneVideo.Info info=verify(result,expected,expectAudio);
                    if(approved instanceof PhoneVimeo)((PhoneVimeo)approved).checkTracks(info);
                    if(approved instanceof PhoneYouTubeFile)((PhoneYouTubeFile)approved).checkTracks(info);
                    if(approved instanceof PhoneVideoJob)
                        ((PhoneVideoJob)approved).verifyUnknownDuration(result,info,progress);
                    if(text)require(info.audio,"视频没有可听写的音轨。");
                }
                success=true;return result;
            }catch(IOException e){
                if(links.stopped())throw new Failure("已取消。");
                if(e instanceof Failure){
                    String s=e.getMessage();
                    if(approved instanceof PhonePublicFiles||approved instanceof PhonePostFiles||approved instanceof PhoneVideoJob
                            ||approved instanceof PhoneVimeo||approved instanceof PhoneYouTubeFile||approved instanceof PhoneOnline.Reddit||(approved!=null&&s.contains("同一条作品"))
                            ||s.contains("受保护")||s.contains("取消")||s.contains("空间不足")||s.contains("未授权")||s.contains("限制了访问"))throw e;
                    if(s.contains("1 GB")||s.contains("部分视频")||s.contains("两小时"))diagnostic=s;
                    else if(diagnostic.isEmpty()&&(s.contains("过期")||s.contains("不完整")||s.contains("没有视频")||s.contains("音轨")))diagnostic=s;
                }else if(e instanceof InterruptedIOException||e instanceof java.net.SocketException||e instanceof java.net.UnknownHostException){
                    diagnostic="已找到作品，但手机没有连上视频服务器。请检查网络后重试。";
                }
            }finally{
                if(!success)discard(result);
                for(String n:new String[]{"video.part","audio.part","audio.m4a","audio.mp3","audio.webm","video.mp4","video.webm","video.mp3"})discard(new File(dir,n));
            }
        }
        return null;
    }
}

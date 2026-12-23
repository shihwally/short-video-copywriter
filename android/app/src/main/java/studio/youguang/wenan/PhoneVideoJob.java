package studio.youguang.wenan;

import java.text.Normalizer;
import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/**
 * Client of the published WebDownloader v1 contract. One user's explicit
 * approval covers one permalink and at most one create request. Transient file
 * URLs live only for the current transfer and never go to the WebView or DB.
 */
final class PhoneVideoJob extends PhoneOnline {
    static final String HOST="save.brianrianrehan.com";
    private static final String WRONG="无法确认下载任务与原帖一致，未写入相册。";
    private static final String EMPTY="未取得可核实的完整有声视频，未写入相册。";
    private final String work;
    private String handle="",title="",attachment="",durationLabel="",thumb="";
    private long expectedSize;
    private double seconds;
    private boolean submitted;
    private String quality="720p";

    PhoneVideoJob(PhoneOnline base){
        super(base.getMessage(),base.platform,HOST,base.share,base.author,HOST);
        HttpUrl original=HttpUrl.get(share);
        String id=original.queryParameter("v");
        if(id==null){
            String path=original.encodedPath().replaceFirst("/+$","");
            id=path.substring(path.lastIndexOf('/')+1);
        }
        work=id;
    }
    void preference(JSONObject consent)throws Failure{
        String preferred=consent.optString("quality","720p");
        require(!submitted&&preferred.matches("480p|720p|1080p")&&
                (!consent.has("quality")||platform.equals("YouTube")),"请重新选择清晰度。");
        quality=preferred;
    }
    private static String normalized(String s){
        return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    static JSONObject record(JSONObject envelope)throws Failure{
        require(Boolean.TRUE.equals(envelope.opt("success")),EMPTY);
        JSONObject data=part(envelope,"data");
        checkPublicFile(envelope);
        checkPublicFile(data);
        return data;
    }
    void info(JSONObject data)throws Exception{
        checkPublicFile(data);
        require(work.equals(data.optString("id",""))&&data.optInt("galleryImageCount",0)==0
                &&!data.optBoolean("galleryWillCreateVideo",false)&&data.optInt("ageLimit",0)==0,WRONG);
        title=data.optString("title","").trim();
        thumb=data.optString("thumbnail","");
        seconds=data.optDouble("durationSeconds",-1);
        durationLabel=data.optString("duration","");
        boolean unknown=seconds==0&&platform.equals("Instagram")&&"0:00".equals(durationLabel)
                &&thumb.startsWith("https://")&&thumb.length()<=8192&&normalized(title).length()>=8
                &&!data.optString("uploader","").trim().isEmpty();
        require(!title.isEmpty()&&title.length()<=4000&&((seconds>0&&seconds<=7200)||unknown),EMPTY);
        boolean video=false,audio=false;
        JSONArray formats=items(data,"formats");
        require(formats.length()<=800,EMPTY);
        for(int i=0;i<formats.length();i++){
            JSONObject f=formats.optJSONObject(i);
            if(f==null||f.optBoolean("hasDrm")||f.optBoolean("has_drm"))continue;
            video|=Boolean.TRUE.equals(f.opt("hasVideo"));
            audio|=Boolean.TRUE.equals(f.opt("hasAudio"));
        }
        require(video&&audio,EMPTY);
    }
    void created(JSONObject data)throws Failure{
        checkPublicFile(data);
        String key=data.optString("downloadId","");
        require(!title.isEmpty()&&handle.isEmpty()&&title.equals(data.optString("title","").trim())
                &&key.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),WRONG);
        handle=key;
    }
    JSONObject status(JSONObject data)throws Exception{
        checkPublicFile(data);
        require(!handle.isEmpty()&&handle.equals(data.optString("id")),WRONG);
        String state=data.optString("status","");
        if(state.matches("pending|queued|waiting|active|running|processing|downloading|converting|finishing|merging"))return null;
        require("completed".equals(state)&&Boolean.TRUE.equals(data.opt("fileAvailable"))
                &&data.optInt("progress",-1)==100&&"video".equals(data.optString("mediaType"))
                &&"mp4".equals(data.optString("format"))&&data.optString("fileName","").toLowerCase(Locale.ROOT).endsWith(".mp4"),EMPTY);
        String finished=data.optString("title","").trim();
        String shortTitle=normalized(title),fileTitle=normalized(finished);
        boolean titleMatch=finished.equals(title)||(!shortTitle.isEmpty()&&fileTitle.startsWith(shortTitle)
                &&fileTitle.length()<=shortTitle.length()+96);
        require(titleMatch&&(!durationLabel.isEmpty()?durationLabel.equals(data.optString("duration")):
                !thumb.isEmpty()&&thumb.equals(data.optString("thumbnail"))),WRONG);
        if(seconds==0)require(!thumb.isEmpty()&&thumb.equals(data.optString("thumbnail")),WRONG);
        expectedSize=data.optLong("sizeBytes",-1);
        require(expectedSize>0&&expectedSize<=StudioClient.LIMIT,"文件大小超出处理范围。");
        String link=data.optString("downloadUrl","");
        validateMedia(link,HOST);
        HttpUrl url=HttpUrl.get(link);
        String grant=url.queryParameter("token");
        require(link.length()<=4096&&url.encodedPath().equals("/api/download/"+handle+"/file")
                &&url.querySize()==1&&grant!=null&&!grant.isEmpty()&&grant.length()<=3072,WRONG);
        attachment=url.toString();
        return plan(attachment,title,seconds);
    }
    private static void waitFor(PhoneLinks links,int ticks)throws Failure{
        for(int i=0;i<ticks;i++){
            require(!links.stopped(),"已取消。");
            try{Thread.sleep(250);}catch(InterruptedException ex){Thread.currentThread().interrupt();throw new Failure("已取消。");}
        }
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        return download(links,(pct,msg)->{});
    }
    JSONObject download(PhoneLinks links,Progress ui)throws Exception{
        require(!submitted&&current()&&!links.stopped(),"确认已失效，请重新分享。");
        ui.set(8,"正在核对 "+platform+" 作品编号、时长和音轨");
        info(record(api(links,"/api/v1/info",obj("url",share))));
        require(!links.stopped(),"已取消。");
        submitted=true;
        ui.set(9,"正在准备有声 MP4"+(platform.equals("YouTube")?" · 优先 "+quality:""));
        created(record(api(links,"/api/v1/download?wait=false",
                obj("url",share,"format","video","quality",quality,"outputFormat","mp4"))));
        long start=System.nanoTime();
        for(int i=0;i<70&&current()&&System.nanoTime()-start<TimeUnit.MINUTES.toNanos(8);i++){
            waitFor(links,i<6?16:32);
            JSONObject rec=record(api(links,"/api/v1/download/"+handle,null));
            JSONObject result=status(rec);
            if(result!=null)return result;
            int progress=rec.optInt("progress",-1);
            ui.set(10,"正在准备 "+platform+" 视频"+(progress>=0&&progress<=100?" · "+progress+"%":""));
        }
        throw new Failure("等待文件超时，未重复提交。服务可能仍在处理，请稍后再试。");
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        require(!attachment.isEmpty()&&attachment.equals(url.toString()),WRONG);
        super.checkTarget(url);
    }
    @Override void checkAttachment(String type,String disposition)throws Failure{
        require(type.equals("video/mp4")||type.equals("application/octet-stream"),EMPTY);
    }
    long finishedSize(){return expectedSize;}
    void checkSize(long actual)throws Failure{
        require(expectedSize>0&&actual==expectedSize,"视频传输不完整，未写入相册。");
    }
    void verifyTracks(PhoneVideo.Info info)throws Failure{
        if(seconds>0)return;
        require(platform.equals("Instagram")&&info.video&&info.audio&&info.seconds>0&&info.seconds<=7200
                &&info.audioSeconds>0&&info.videoSeconds>0
                &&Math.abs(info.audioSeconds-info.videoSeconds)<=.8
                &&Math.abs(info.videoSeconds-info.seconds)<=.8,"无法确认音视频的实际时长，未保存。");
    }
    void verifyUnknownDuration(File file,PhoneVideo.Info info,Progress ui)throws Exception{
        if(seconds>0)return;
        checkSize(file.length());
        verifyTracks(info);
        ui.set(91,"原帖未提供时长，正在核对文件中的画面和声音");
        List<String> scan=PhoneVideo.src(file);
        Collections.addAll(scan,"-xerror","-map","0:v:0","-map","0:a:0","-c","copy","-f","null","-");
        PhoneVideo.run(scan);
    }
    @Override String note(){return "已核对 "+platform+" 原帖编号、视频和声音，文件由 "+HOST+" 提供。";}
}

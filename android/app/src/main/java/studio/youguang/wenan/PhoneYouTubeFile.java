package studio.youguang.wenan;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/**
 * Optional high-definition source, selected explicitly for one public YouTube post.
 * API contract: github.com/lux-krypt/krypt-media-api. Only use an attachment
 * issued for this exact response. Never forward its transient address to the UI.
 */
final class PhoneYouTubeFile extends PhoneOnline {
    static final String HOST="krypt-media-api.onrender.com";
    private static final String BAD="无法确认是同一条 YouTube 作品，没有保存文件。";
    private static final String EMPTY="没有取得可核实的高清有声视频。可返回原链接，选择普通下载。";
    private static final String BIG="高清文件超过 1 GB。可回到原链接，选择 480p 或 720p。";
    private static final Pattern SOURCE=Pattern.compile(
            "https://(?:youtu\\.be/|www\\.youtube\\.com/(?:watch\\?v=|shorts/))([A-Za-z0-9_-]{11})");
    private static final Pattern FILE=Pattern.compile(
            "(?i)^attachment;\\s*filename=\"([^\";/\\\\\\r\\n]+)\\.mp4\"$");
    private String granted="",expectedTitle="";
    private double duration;
    private long estimatedSize;
    private boolean started;

    PhoneYouTubeFile(PhoneOnline original){
        super(original.getMessage(),"YouTube",HOST,original.share,original.author,HOST);
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        require(current()&&!started&&!links.stopped()&&SOURCE.matcher(share).matches(),BAD);
        started=true;
        return parse(api(links,"/api/extract",obj("url",share)));
    }
    private static String key(String s){
        return Normalizer.normalize(s,Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]","");
    }
    private static void check(JSONObject j)throws Failure{
        require(j!=null,EMPTY);
        checkPublicFile(j);
        for(String name:new String[]{"restricted","isRestricted","isProtected","isAgeRestricted","ageLimit",
                "is_live","live","subscriberOnly","requiresLogin","blocked","membersOnly","isLocked"})
            require(!j.has(name)||j.isNull(name)||Boolean.FALSE.equals(j.opt(name))||"0".equals(j.optString(name)),EMPTY);
        require(!j.has("error")&&!j.has("detail")&&(!j.has("success")||Boolean.TRUE.equals(j.opt("success"))),EMPTY);
    }
    private static void identity(JSONObject obj,String id)throws Failure{
        for(String k:new String[]{"videoId","video_id","youtubeId","youtube_id"})
            require(!obj.has(k)||id.equals(obj.optString(k)),BAD);
        for(String k:new String[]{"webpage_url","originalUrl","sourceUrl","webpageUrl"}){
            if(!obj.has(k))continue;
            Matcher match=SOURCE.matcher(obj.optString(k,""));
            require(match.matches()&&id.equals(match.group(1)),BAD);
        }
    }
    JSONObject parse(JSONObject data)throws Exception{
        granted="";expectedTitle="";duration=0;estimatedSize=0;
        Matcher input=SOURCE.matcher(share);
        require(input.matches(),BAD);
        String id=input.group(1);
        check(data);identity(data,id);
        require("youtube".equalsIgnoreCase(data.optString("platform"))&&"video".equals(data.optString("mediaType"))
                &&"omegatech".equals(data.optString("provider"))&&(!data.has("id")||id.equals(data.optString("id"))),BAD);
        String title=data.optString("title","").trim();
        String thumb=data.optString("thumbnail","");
        String owner=data.optString("uploader","").trim();
        double seconds=data.optDouble("duration",0);
        require(data.opt("title")instanceof String&&title.length()<=1024&&key(title).length()>=2
                &&!title.equalsIgnoreCase("Unknown")&&data.opt("uploader")instanceof String
                &&!owner.isEmpty()&&owner.length()<=300&&seconds>0&&seconds<=7200,EMPTY);
        // The item id is a playlist index. The thumbnail path must identify the original
        // public work. It is compared locally and never fetched.
        validateMedia(thumb,"i.ytimg.com");
        String path=HttpUrl.get(thumb).encodedPath();
        require(path.startsWith("/vi/"+id+"/")||path.startsWith("/vi_webp/"+id+"/"),BAD);
        JSONArray items=items(data,"items");
        require(items.length()==1,BAD);
        JSONObject item=items.optJSONObject(0);
        check(item);identity(item,id);
        require(("0".equals(item.optString("id"))||"1".equals(item.optString("id"))||id.equals(item.optString("id")))
                &&"video".equals(item.optString("mediaType"))&&thumb.equals(item.optString("thumbnail"))
                &&title.equals(item.optString("title","").trim())&&item.optDouble("duration",-1)==seconds,BAD);
        JSONArray formats=items(item,"formats");
        require(formats.length()>0&&formats.length()<=64,EMPTY);
        String media="";int best=0;
        long size=0;
        boolean large=false;
        for(int i=0;i<formats.length();i++){
            JSONObject fmt=formats.optJSONObject(i);check(fmt);
            if(!"video".equals(fmt.optString("type"))||!"mp4".equals(fmt.optString("ext")))continue;
            int height=fmt.optInt("height",0);
            if(height<720||height>4320||height<=best||!Integer.toString(height).equals(fmt.optString("quality"))
                    ||!("omega-"+height+"p").equals(fmt.optString("id")))continue;
            long hint=fmt.optLong("filesize",0);
            if(hint>StudioClient.LIMIT){large=true;continue;}
            String addr=fmt.optString("downloadUrl","");
            require(addr.matches("/api/media/[A-Za-z0-9_-]{12,165}")&&hint>=0,BAD);
            media="https://"+HOST+addr;
            best=height;size=hint;
        }
        require(best>0,large?BIG:EMPTY);
        estimatedSize=size;expectedTitle=key(title);duration=seconds;granted=media;
        return plan(granted,title,duration).put("description",title+"\n"+owner);
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        require(!granted.isEmpty()&&granted.equals(url.toString()),BAD);
        super.checkTarget(url);
    }
    @Override void checkAttachment(String type,String disposition)throws Failure{
        require("video/mp4".equals(type)&&disposition.length()<=4096,EMPTY);
        Matcher m=FILE.matcher(disposition.trim());
        require(m.matches()&&!expectedTitle.isEmpty()&&expectedTitle.equals(key(m.group(1))),BAD);
    }
    void checkSize(long bytes)throws Failure{
        require(bytes<=StudioClient.LIMIT,BIG);
        // The JSON field is rounded. The actual response must have a precise length,
        // and PhoneTransfers verifies the entire response against it before publication.
        require(bytes>0&&(estimatedSize==0||Math.abs(estimatedSize-bytes)<=Math.max(131072L,estimatedSize/10)),EMPTY);
    }
    void checkTracks(PhoneVideo.Info v)throws Failure{
        double delta=Math.max(.9,Math.min(2.0,duration*.01));
        require(duration>0&&v.video&&v.audio&&Math.max(v.width,v.height)>=720
                &&v.audioSeconds>0&&v.videoSeconds>0&&Math.abs(v.seconds-duration)<=delta
                &&Math.abs(v.audioSeconds-duration)<=delta&&Math.abs(v.videoSeconds-duration)<=delta
                &&Math.abs(v.audioSeconds-v.videoSeconds)<=delta,EMPTY);
    }
    @Override String note(){
        return "已核对 YouTube 作品编号、文件名、画面与声音。高清文件由 "+HOST+" 提供。";
    }
}

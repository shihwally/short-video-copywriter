package studio.youguang.wenan;

import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static studio.youguang.wenan.PhoneIO.*;

/** Public file interface documented by voidstation-dev/void-fetch. Only consume an
 * explicitly offered video action for the exact public permalink displayed in the
 * consent dialog. No arbitrary upstream URLs, login state or browser session. */
final class PhonePublicFiles extends PhoneOnline {
    static final String HOST="downloader-api.bhwa233.com";
    static final String WRONG="在线文件与原帖信息不一致，未保存。";
    static final String EMPTY="这条分享暂未提供可完整保存的公开视频。";
    private static final Pattern PIN=Pattern.compile("/pin/([1-9][0-9]{7,23})/?");
    private static final Pattern THREAD=Pattern.compile("/@([A-Za-z0-9._]{1,32})/post/([A-Za-z0-9_-]{6,32})/?");
    private static final Pattern CLIP=Pattern.compile("/([A-Za-z0-9_]{2,30})/clip/([A-Za-z0-9_-]{6,113})/?");
    private static final Pattern SHORT_CLIP=Pattern.compile("/([A-Za-z0-9_-]{6,113})/?");
    private static final Pattern TIK=Pattern.compile("/@([A-Za-z0-9._]{1,32})/video/([1-9][0-9]{14,20})/?");
    private static final Pattern REEL=Pattern.compile("/reel/([A-Za-z0-9_-]{6,24})/?");
    private static final Pattern DM=Pattern.compile("/video/([a-zA-Z0-9]{5,18})/?");
    PhonePublicFiles(String platform,String url,String who){
        super("手机暂时连不上 "+platform+"，可以单独查询这条公开作品。",platform,HOST,url,who,HOST);
    }
    static PhonePublicFiles match(HttpUrl source){
        String host=source.host(),path=source.encodedPath();
        if(!source.isHttps()||source.port()!=443||source.query()!=null||source.fragment()!=null||
                !source.username().isEmpty()||!source.password().isEmpty()||path.contains(".."))return null;
        if(host.equals("www.dailymotion.com")||host.equals("dailymotion.com")){
            Matcher m=DM.matcher(path);
            if(m.matches())return new PhonePublicFiles("Dailymotion","https://www.dailymotion.com/video/"+m.group(1),"Dailymotion · "+m.group(1));
        }
        if(host.equals("vimeo.com")||host.equals("www.vimeo.com")||host.equals("player.vimeo.com")){
            String prefix=host.equals("player.vimeo.com")?"/video/":"/";
            if(path.matches(prefix+"[1-9][0-9]{4,11}/?")){
                String number=path.substring(prefix.length()).replace("/","");
                return new PhonePublicFiles("Vimeo","https://vimeo.com/"+number,"Vimeo · "+number);
            }
        }
        if(host.equals("www.instagram.com")||host.equals("instagram.com")){
            Matcher m=REEL.matcher(path);
            if(m.matches())return new PhonePublicFiles("Instagram","https://www.instagram.com/reel/"+m.group(1)+"/","Reel · "+m.group(1));
        }
        if(host.equals("www.pinterest.com")||host.equals("pinterest.com")){
            Matcher m=PIN.matcher(path);
            if(m.matches())return new PhonePublicFiles("Pinterest","https://www.pinterest.com/pin/"+m.group(1)+"/","Pin "+m.group(1));
        }
        if(host.matches("(?:www\\.)?threads\\.(?:com|net)")){
            Matcher m=THREAD.matcher(path);
            if(m.matches())return new PhonePublicFiles("Threads","https://www.threads."+(host.endsWith(".net")?"net":"com")+
                    "/@"+m.group(1)+"/post/"+m.group(2),"@"+m.group(1));
        }
        if(host.equals("www.twitch.tv")||host.equals("twitch.tv")){
            Matcher m=CLIP.matcher(path);
            if(m.matches())return new PhonePublicFiles("Twitch","https://www.twitch.tv/"+m.group(1)+"/clip/"+m.group(2),"@"+m.group(1));
        }
        if(host.equals("clips.twitch.tv")){
            Matcher m=SHORT_CLIP.matcher(path);
            if(m.matches())return new PhonePublicFiles("Twitch","https://clips.twitch.tv/"+m.group(1),"Twitch · "+m.group(1));
        }
        if(host.equals("www.tiktok.com")||host.equals("tiktok.com")){
            Matcher m=TIK.matcher(path);
            if(m.matches())return new PhonePublicFiles("TikTok","https://www.tiktok.com/@"+m.group(1)+"/video/"+m.group(2),"@"+m.group(1));
        }
        return null;
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        HttpUrl query=HttpUrl.get("https://"+HOST+"/api/parse").newBuilder().addQueryParameter("url",share).build();
        return parse(new JSONObject(read(links,query.toString(),"application/json")));
    }
    JSONObject parse(JSONObject envelope)throws Exception{
        require(Boolean.TRUE.equals(envelope.opt("success")),"在线服务暂时无法读取这条公开分享。");
        JSONObject data=part(envelope,"data");
        require(platform.equalsIgnoreCase(data.optString("platform"))&&share.equals(data.optString("url")),WRONG);
        PhoneChannels.permissions(envelope);
        PhoneChannels.checkMetadata(data);
        require("video".equals(data.optString("kind"))&&"video".equals(data.optString("type")),
                "这条分享没有提供单条视频，未把封面或图片存为视频。");
        JSONObject actions=part(data,"mediaActions");
        String action=actions.optString("video","");
        String mode=data.isNull("videoAudioMode")?"":data.optString("videoAudioMode","");
        boolean pair="merge-then-download".equals(action)&&"direct-download".equals(actions.optString("audio"))
                &&"separate".equals(mode);
        boolean list=platform.equals("Dailymotion")&&"browser-hls-download".equals(action)&&"muxed".equals(mode);
        require(pair||list||("direct-download".equals(action)&&("muxed".equals(mode)||mode.isEmpty())),EMPTY);
        double duration=data.optDouble("duration",0);
        // Pinterest responses use either whole seconds or milliseconds. The
        // file itself must agree before a duration in milliseconds is accepted.
        boolean millisecondCandidate="Pinterest".equals(platform)&&duration>=1000
                &&duration<=7_200_000&&duration==Math.rint(duration);
        require(duration>=0&&(duration<=7200||millisecondCandidate),"这条视频的时长超出处理范围。");
        String endpoint=attachment(data,"video",pair);
        JSONObject result=plan(endpoint,data.optString("title",""),duration);
        if(list){
            require(duration>0,EMPTY);
            result.put("plans",new JSONArray().put(obj("kind","hls","url",endpoint)));
        }
        if(millisecondCandidate)result.put("possibleMilliseconds",duration);
        if(pair){
            String audio=attachment(data,"audio",true);
            result.put("plans",new JSONArray().put(obj("kind","pair","url",endpoint,"audio",audio)));
        }
        return result;
    }
    double expectedSeconds(JSONObject data,double measured)throws Failure{
        double declared=data.optDouble("seconds",0);
        if("Pinterest".equals(platform)&&declared>=1000&&declared==data.optDouble("possibleMilliseconds",-1)
                &&measured>0&&Math.abs(measured-declared/1000.0)<=.20)return declared/1000.0;
        require(declared<=7200,"视频实际时长与原帖不一致，已停止保存。");
        return declared;
    }
    private String attachment(JSONObject data,String kind,boolean pair)throws Exception{
        String endpoint=data.optString(kind.equals("video")?"downloadVideoUrl":"downloadAudioUrl","");
        validateMedia(endpoint,HOST);
        HttpUrl file=HttpUrl.get(endpoint);
        require(file.encodedPath().equals("/api/download")&&"1".equals(file.queryParameter("raw"))
                &&kind.equals(file.queryParameter("type"))&&share.equals(file.queryParameter("url")),WRONG);
        // Some providers supply a short-lived reference for both tracks of one
        // published post. Compare only; never synthesize or persist it.
        if(pair||file.querySize()!=4){
            String ref=data.optString("upstreamSnapshotToken",""),provider=data.optString("upstreamSnapshotProvider","");
            require(file.querySize()==6&&!ref.isEmpty()&&!provider.isEmpty()
                    &&ref.equals(file.queryParameter("snapshotToken"))&&provider.equals(file.queryParameter("snapshotProvider")),WRONG);
        }
        String name=file.queryParameter("filename");
        require(name!=null&&!name.isEmpty()&&name.length()<=255&&!name.matches("(?s).*[\\x00-\\x1F\\\\/].*"),WRONG);
        return endpoint;
    }
    @Override void checkStream(HttpUrl target,String type,String disposition)throws Failure{
        if(platform.equals("Dailymotion")&&target.encodedPath().equals("/api/hls-proxy")){
            require(type.equals("video/mp2t")||type.equals("video/mp4")||type.equals("audio/mp4")
                    ||type.equals("application/octet-stream"),EMPTY);
            return;
        }
        boolean audio="audio".equals(target.queryParameter("type"));
        require("application/octet-stream".equals(type)||"video/mp4".equals(type)||(audio&&"audio/mp4".equals(type)),
                "服务返回的文件不是预期的音视频格式，未写入相册。");
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        super.checkTarget(url);
        if(platform.equals("Dailymotion")){
            require(("/api/download".equals(url.encodedPath())&&share.equals(url.queryParameter("url")))
                    ||"/api/hls-proxy".equals(url.encodedPath()),WRONG);
        }
    }
    @Override String note(){return "已核对 "+platform+" 的原帖链接，视频文件由 "+service+" 提供。";}
}

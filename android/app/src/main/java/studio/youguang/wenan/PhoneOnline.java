package studio.youguang.wenan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import static studio.youguang.wenan.PhoneIO.*;

/** Optional public-link providers. Each choice is tied to a single approved post,
 * a fixed API and a restricted media origin. No forwarding after a denial or TLS error.
 * No provider may supply an arbitrary URL to the internal downloader. */
abstract class PhoneOnline extends Failure {
    static final String REDDIT="dl-reddit.com", X="api.fxtwitter.com";
    static final String BTCH="backend1.tioo.eu.org", FB_FILE="d.rapidcdn.app";
    private static final String MISMATCH="在线查询没有返回同一条作品，未保存其他视频。";
    private static final String UNAVAILABLE="在线服务未返回可用的视频。请确认这条公开作品允许下载。";
    private static final Pattern REDDIT_LINK=Pattern.compile("/r/([a-zA-Z0-9_]{2,40})/comments/([a-z0-9]{4,14})(?:/[A-Za-z0-9_-]{1,200})?/?");
    private static final Pattern POST_LINK=Pattern.compile("/([a-zA-Z0-9_]{1,15})/status/([1-9][0-9]{10,21})/?");
    private static final Pattern FACEBOOK_VIDEO=Pattern.compile("/([a-zA-Z0-9][a-zA-Z0-9.]{1,63})/videos/([1-9][0-9]{6,24})/?");
    final String platform,service,share,author,mediaHost;
    PhoneOnline other;
    PhoneYouTubeFile hd;
    String verifyWith="";
    final long issued=System.nanoTime();
    boolean toAlbum;
    PhoneOnline(String message,String platform,String service,String share,String author,String mediaHost){
        super(message);this.platform=platform;this.service=service;this.share=share;this.author=author;this.mediaHost=mediaHost;
    }
    final boolean current(){return System.nanoTime()-issued<600_000_000_000L;}
    static void checkPublicFile(JSONObject data)throws Failure{
        PhoneChannels.checkMetadata(data);
        String denial="这条作品不允许公开下载。";
        for(String key:new String[]{"downloadAllowed","isPublic"})
            require(!data.has(key)||data.optBoolean(key,false),denial);
        for(String key:new String[]{"protected","private","loginRequired","ageRestricted","hasDrm","isDRM"})
            require(!data.has(key)||data.isNull(key)||!data.optBoolean(key,true)||"0".equals(data.optString(key)),denial);
    }
    final JSONObject summary(){
        JSONObject info=obj("service",service,"platform",platform,"share",share,"author",author,
                "mediaHost",mediaHost,"verifyWith",verifyWith);
        try{
            if(other!=null)info.put("other",other.summary());
            if(hd!=null)info.put("hd",hd.summary());
        }catch(org.json.JSONException e){throw new IllegalStateException(e);}
        return info;
    }
    final PhoneOnline select(JSONObject request)throws Failure{
        String chosen=request.optString("service","");
        PhoneOnline pick=service.equals(chosen)?this:hd!=null&&hd.service.equals(chosen)?hd:other;
        if(pick instanceof PhoneYouTubeFile){
            require(Boolean.TRUE.equals(request.opt("omegaNotice")),"请先核对高清服务的接收说明。");
        }else require(!request.has("omegaNotice"),"请重新确认所选服务。");
        require(current()&&pick!=null&&pick.current()&&pick.service.equals(request.optString("service"))
                &&pick.verifyWith.equals(request.optString("verifyWith",""))&&pick.share.equals(request.optString("share"))
                &&share.equals(pick.share)&&platform.equals(pick.platform),"本次接收方或链接已变化，请重新确认。");
        if(pick instanceof PhoneVideoJob)((PhoneVideoJob)pick).preference(request);
        else require(!request.has("quality"),"这条下载方式不支持选择清晰度。");
        pick.toAlbum=toAlbum;
        return pick;
    }
    static PhoneOnline downloadChoice(HttpUrl original){
        PhoneOnline known=alternative(original);
        if(known==null)return null;
        PhoneOnline newer;
        switch(known.platform){
            case "Vimeo":
                newer=new PhoneVimeo(known);break;
            case "YouTube":
                newer=new PhoneVideoJob(known);
                newer.hd=new PhoneYouTubeFile(known);
                break;
            case "TikTok":
                newer=new PhoneVideoJob(known);break;
            case "X":case "Reddit":case "Dailymotion":
                newer=new PhonePostFiles(known);break;
            case "Facebook":case "Instagram":case "Pinterest":
                known.other=new PhoneVideoJob(known);
                return known;
            default:return known;
        }
        newer.other=known;
        return newer;
    }
    /** Only fixed, documented endpoints. Never retry submissions or follow redirects. */
    final JSONObject api(PhoneLinks links,String path,JSONObject payload)throws Exception{
        require(path.startsWith("/")&&!path.startsWith("//")&&!path.contains(".."),MISMATCH);
        HttpUrl target=PhoneLinks.checked("https://"+service+path);
        require(current()&&target.host().equals(service)&&target.port()==443,"确认已失效，请重新分享。");
        Request.Builder b=links.request(target).header("Accept","application/json")
                .tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE);
        if(payload!=null)b.post(okhttp3.RequestBody.create(payload.toString(),okhttp3.MediaType.get("application/json; charset=utf-8")));
        try(Response r=links.exchange(b.build(),true)){
            int status=r.code();
            if(status==429||r.header("Retry-After")!=null)throw new Failure("在线服务正在限流，请稍后再试。");
            if(status==401||status==403||status==451)throw new Failure("这次访问未获许可，已停止查询。");
            if(status==409)throw new Failure("这条视频仍在处理，未重复提交。");
            if(status==410)throw new Failure("下载文件已过期，请重新分享。");
            if(status==503)throw new Failure("在线服务正在维护，请稍后再试。");
            require((status==200||status==201||status==202)&&r.request().url().equals(target)&&r.body()!=null&&
                    r.header("Content-Type","").split(";")[0].trim().equalsIgnoreCase("application/json"),UNAVAILABLE);
            JSONObject data=new JSONObject(new String(bounded(r.body().byteStream(),1<<20),StandardCharsets.UTF_8));
            PhoneChannels.checkMetadata(data);
            if(this instanceof PhoneYouTubeFile){
                require(status==200&&"/api/extract".equals(path)&&payload!=null&&share.equals(payload.optString("url")),UNAVAILABLE);
            }else if(this instanceof PhoneVimeo){
                require(status==200&&"/api/info".equals(path)&&payload!=null&&share.equals(payload.optString("url"))
                        &&(!data.has("success")||Boolean.TRUE.equals(data.opt("success"))),UNAVAILABLE);
            }else require(Boolean.TRUE.equals(data.opt("success")),UNAVAILABLE);
            return data;
        }catch(Failure e){throw e;}
        catch(org.json.JSONException e){throw new Failure("在线服务返回了无法核对的结果，未写入相册。");}
        catch(IOException e){throw new Failure(links.stopped()?"已取消。":"未能连接 "+service+"，未重复提交任务。");}
        finally{links.finished();}
    }
    final JSONObject plan(String url,String title,double seconds)throws Exception{
        validateMedia(url,mediaHost);
        return obj("title",clip(title,4000),"seconds",seconds,"origin","verified-public-post",
                "plans",new JSONArray().put(obj("kind","full","url",url)));
    }
    static void validateMedia(String url,String host)throws Failure{
        HttpUrl file=HttpUrl.parse(url);
        require(file!=null&&file.isHttps()&&file.host().equals(host)&&file.port()==443
                &&file.username().isEmpty()&&file.password().isEmpty()&&file.fragment()==null
                &&!file.encodedPath().equals("/")&&url.length()<=8192,MISMATCH);
    }
    final String read(PhoneLinks links,String url,String mime)throws Exception{
        HttpUrl target=PhoneLinks.checked(url);
        require(current()&&target.host().equals(service)&&target.isHttps(),"确认已失效，请重新分享。");
        Request req=links.request(target).header("Accept",mime).tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE).build();
        try(Response response=links.exchange(req,true)){
            if(response.code()==401||response.code()==403||response.code()==429)
                throw new Failure("在线读取受限，请在平台查看权限。");
            require(response.code()==200&&response.request().url().equals(target)&&response.body()!=null&&
                    response.header("Content-Type","").toLowerCase(Locale.ROOT).split(";")[0].trim().equals(mime),UNAVAILABLE);
            return new String(bounded(response.body().byteStream(),1<<20),StandardCharsets.UTF_8);
        }catch(Failure e){throw e;}
        catch(IOException e){throw new Failure(links.stopped()?"已取消。":"手机无法连接 "+service+"，未取得原视频。");}
        finally{links.finished();}
    }
    abstract JSONObject resolve(PhoneLinks links)throws Exception;
    void checkTarget(HttpUrl url)throws Failure{validateMedia(url.toString(),mediaHost);}
    void checkAttachment(String type,String disposition)throws Failure{}
    void checkStream(HttpUrl target,String type,String disposition)throws Failure{checkAttachment(type,disposition);}
    String note(){return "已通过 "+service+" 核对公开作品编号。视频由 "+mediaHost+" 提供。";}

    static PhoneOnline alternative(HttpUrl original){
        if(!original.isHttps()||original.port()!=443||!original.username().isEmpty()||!original.password().isEmpty()
                ||original.fragment()!=null)return null;
        String host=original.host();
        if(host.equals("youtu.be")||host.equals("youtube.com")||host.equals("www.youtube.com")||host.equals("m.youtube.com"))
            return PhoneVideoLists.youtube(original);
        if(original.query()!=null){
            if(original.querySize()>6||original.queryParameterNames().size()!=original.querySize())return null;
            for(String name:original.queryParameterNames()){
                String value=original.queryParameter(name);
                if(value==null||!value.matches("[A-Za-z0-9_-]{1,80}"))return null;
                if(name.equals("utm_medium")||name.equals("utm_source")||name.equals("utm_campaign"))continue;
                if(name.equals("igsh")&&(host.equals("instagram.com")||host.equals("www.instagram.com")))continue;
                if(name.equals("s")&&value.matches("[0-9]{1,3}")&&(host.equals("x.com")||host.equals("twitter.com")))continue;
                return null;
            }
            original=original.newBuilder().query(null).build();
        }
        if(host.equals("www.facebook.com")||host.equals("facebook.com")||host.equals("m.facebook.com")){
            Matcher m=FACEBOOK_VIDEO.matcher(original.encodedPath());
            if(m.matches()&&!m.group(1).contains("..")&&!m.group(1).endsWith("."))return new Facebook(m.group(1),m.group(2));
        }
        if(host.equals("www.reddit.com")||host.equals("reddit.com")||host.equals("old.reddit.com")){
            Matcher m=REDDIT_LINK.matcher(original.encodedPath());
            if(m.matches())return new Reddit(m.group(1),m.group(2));
        }
        if(host.equals("x.com")||host.equals("www.x.com")||host.equals("twitter.com")||host.equals("www.twitter.com")){
            Matcher m=POST_LINK.matcher(original.encodedPath());
            if(m.matches()&&!m.group(1).equalsIgnoreCase("i"))return new Twitter(m.group(1),m.group(2));
        }
        return PhonePublicFiles.match(original);
    }

    /** Read-only fbdown protocol in hostinger-bot/btch-downloader. A successful API
     * response alone does not identify the video. Check the actual file response too. */
    static final class Facebook extends PhoneOnline {
        final String id;
        Facebook(String page,String post){
            super("手机暂时连不上 Facebook，可以单独核对这条公开作品。","Facebook",BTCH,
                    "https://www.facebook.com/"+page+"/videos/"+post+"/","@"+page,FB_FILE);
            id=post;
        }
        @Override JSONObject resolve(PhoneLinks links)throws Exception{
            String target=HttpUrl.get("https://"+service+"/fbdown").newBuilder().addQueryParameter("url",share).build().toString();
            return parse(new JSONObject(read(links,target,"application/json")));
        }
        JSONObject parse(JSONObject data)throws Exception{
            require(Boolean.TRUE.equals(data.opt("status")),UNAVAILABLE);
            PhoneChannels.permissions(data);
            String url=data.optString("HD","");
            if(url.isEmpty())url=data.optString("Normal_video","");
            validateMedia(url,mediaHost);
            HttpUrl file=HttpUrl.get(url);
            require(file.encodedPath().equals("/v2")&&file.querySize()==2&&"1".equals(file.queryParameter("dl"))
                    &&file.queryParameter("token")!=null&&!file.queryParameter("token").isEmpty(),"未能核对 Facebook 视频文件地址。");
            return plan(url,"Facebook · "+id,0);
        }
        @Override void checkAttachment(String type,String disposition)throws Failure{
            require((type.equals("application/octet-stream")||type.equals("video/mp4"))
                    &&disposition.length()<220&&disposition.matches("(?i)attachment;\\s*filename=\"?[a-z0-9.-]{1,48}_"
                        +Pattern.quote(id)+"_(?:hd|sd)\\.mp4\"?"),"下载附件未能确认来自同一条作品，已停止保存。");
        }
    }

    /** Public URL scheme documented by github.com/Lachee/reddit-download.
     * The OG player may point to a DIFFERENT post for a crosspost. Reject it. */
    static final class Reddit extends PhoneOnline {
        final String thread;
        String rootMedia="";
        private String videoFile="",audioFile="";
        boolean mergedAudio;
        Reddit(String sub,String id){
            super("手机暂时连不上 Reddit，可以单独查询这条公开原帖。","Reddit",REDDIT,
                    "https://www.reddit.com/r/"+sub+"/comments/"+id+"/","r/"+sub,REDDIT);
            thread="/"+sub+"/comments/"+id+"/";
        }
        @Override JSONObject resolve(PhoneLinks links)throws Exception{
            return parse(read(links,"https://"+REDDIT+"/r"+thread,"text/html"));
        }
        private static String property(Document page,String name){
            Element e=page.selectFirst("meta[property=\"og:"+name+"\"]");return e==null?"":e.attr("content").trim();
        }
        JSONObject parse(String body)throws Exception{
            rootMedia=videoFile=audioFile="";
            mergedAudio=false;
            Document page=Jsoup.parse(body);
            String ref="https://"+REDDIT+"/r"+thread,video="https://"+REDDIT+"/v"+thread;
            String site=property(page,"site_name"),source=property(page,"video");
            require(ref.equalsIgnoreCase(property(page,"url"))&&site.matches("https://v\\.redd\\.it/[a-zA-Z0-9_-]{5,30}/?"),MISMATCH);
            // Lachee/reddit-download src/lib/reddit/server/Media.ts names the post's
            // own top-level video __ROOT_MEDIA. This is not a playlist index or a CDN ID.
            String mediaId=HttpUrl.get(site).pathSegments().get(0);
            rootMedia=mediaId;
            String selected=video+"?m="+mediaId+"&s=best";
            require(source.equals(video)||source.equals(selected)||source.equals(video+"?m=__ROOT_MEDIA&s=best"),MISMATCH);
            require("video.other".equals(property(page,"type"))&&"video/mp4".equals(property(page,"video:type"))
                    &&page.select("video[controlslist*=nodownload]").isEmpty(),UNAVAILABLE);
            JSONObject result=plan(source,property(page,"title"),0);
            videoFile=source;
            // Some public pages list the two DASH adaptation sets in reverse
            // order. Only use the root video's explicit, unparameterized audio
            // file. Never execute page script, guess a URL or follow a child post.
            String sound="https://v.redd.it/"+mediaId+"/DASH_audio.mp4";
            Pattern variant=Pattern.compile("mime:\"(?:audio|video)/mp4\",type:\"(?:audio|video)_only\",href:\""
                    +Pattern.quote(sound)+"\"(?=[,}])");
            for(Element tag:page.select("script:not([src])")){
                String data=tag.data().replace("\\/","/").replace("\\u002F","/");
                if(data.contains("type:\"audio_only\"")&&variant.matcher(data).find()){
                    audioFile=sound;
                    items(result,"plans").getJSONObject(0).put("optionalAudio",sound);
                    break;
                }
            }
            return result;
        }
        @Override void checkTarget(HttpUrl url)throws Failure{
            String path=url.toString();
            require(path.equals(videoFile)||path.equals(audioFile),MISMATCH);
            validateMedia(path,path.equals(audioFile)?"v.redd.it":REDDIT);
        }
        @Override String note(){
            return mergedAudio?"已核对 Reddit 原帖。手机已将 dl-reddit.com 的画面与 v.redd.it 的同帖音轨合并。":super.note();
        }
    }

    /** FxEmbed public API v2. Resolve only the post itself, never a quote or a reply. */
    static final class Twitter extends PhoneOnline {
        final String id;
        Twitter(String handle,String post){
            super("手机暂时连不上 X，可以单独核对这条公开帖文。","X",X,
                    "https://x.com/"+handle+"/status/"+post,"@"+handle,"video.twimg.com");
            id=post;
        }
        @Override JSONObject resolve(PhoneLinks links)throws Exception{
            return parse(new JSONObject(read(links,"https://"+X+"/2/status/"+id,"application/json")));
        }
        JSONObject parse(JSONObject data)throws Exception{
            JSONObject post=part(data,"status"),account=part(post,"author");
            require(data.optInt("code",0)==200&&id.equals(post.optString("id"))
                    &&author.equalsIgnoreCase("@"+account.optString("screen_name")),MISMATCH);
            require(!account.optBoolean("protected",true)&&!post.optBoolean("possibly_sensitive",true),UNAVAILABLE);
            PhoneChannels.permissions(post);
            JSONArray list=items(part(post,"media"),"videos");
            require(list.length()==1,"请使用只有一个公开原视频的 X 帖文。");
            JSONObject video=list.getJSONObject(0);
            PhoneChannels.permissions(video);
            String url=video.optString("url","");
            validateMedia(url,mediaHost);
            require(HttpUrl.get(url).encodedPath().toLowerCase(Locale.ROOT).endsWith(".mp4")
                    &&video.optDouble("duration",0)>0&&video.optDouble("duration",0)<=7200,UNAVAILABLE);
            return plan(url,post.optString("text"),video.optDouble("duration",0));
        }
    }
}

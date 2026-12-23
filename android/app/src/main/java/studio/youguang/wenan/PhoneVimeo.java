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
 * Only the documented public-file route of github.com/Ankanlearn2003/ClipForge.
 * Do not accept redirects, server-provided download URLs, player keys or unlisted links.
 * The service accepts a single numeric Vimeo permalink and returns an MP4 attachment.
 */
final class PhoneVimeo extends PhoneOnline {
    static final String HOST="clipforge-production-c07ae792.up.railway.app";
    private static final String WRONG="无法确认是同一条 Vimeo 作品，未存入相册。";
    private static final String UNAVAILABLE="暂时未取得允许下载的 Vimeo 有声视频。";
    private static final Pattern ATTACHMENT=Pattern.compile(
            "(?i)^attachment;\\s*filename=\"?([^\";/\\\\\\r\\n]+)\\.mp4\"?$");
    private String requested="",expectedName="";
    private double duration;
    PhoneVimeo(PhoneOnline base){
        super(base.getMessage(),"Vimeo",HOST,base.share,base.author,HOST);
    }
    private static String key(String text){
        return Normalizer.normalize(text,Normalizer.Form.NFKD).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]","");
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        require(share.matches("https://vimeo\\.com/[1-9][0-9]{4,11}")&&current()&&!links.stopped(),WRONG);
        return parse(api(links,"/api/info",obj("url",share)));
    }
    JSONObject parse(JSONObject data)throws Exception{
        requested="";expectedName="";duration=0;
        checkPublicFile(data);
        require(share.matches("https://vimeo\\.com/[1-9][0-9]{4,11}")&&
                "Vimeo".equalsIgnoreCase(data.optString("platform"))&&!data.has("error")&&!data.has("detail")&&
                !data.optBoolean("is_live")&&!data.optBoolean("isLive")&&!data.optBoolean("live"),WRONG);
        String id=share.substring(share.lastIndexOf('/')+1);
        for(String field:new String[]{"id","video_id","videoId"})
            require(!data.has(field)||id.equals(data.optString(field)),WRONG);
        for(String field:new String[]{"url","originalUrl","webpage_url"})
            require(!data.has(field)||share.equals(data.optString(field)),WRONG);
        String title=data.optString("title","").trim();
        String owner=data.optString("uploader","").trim();
        String thumbnail=data.optString("thumbnail","");
        validateMedia(thumbnail,"i.vimeocdn.com");
        require(HttpUrl.get(thumbnail).encodedPath().startsWith("/video/")&&
                data.opt("title") instanceof String&&data.opt("uploader") instanceof String&&
                title.length()<=1024&&!title.equalsIgnoreCase("Untitled Video")&&
                !owner.isEmpty()&&owner.length()<=300&&!owner.equalsIgnoreCase("Unknown"),WRONG);
        double length=data.optDouble("duration",0);
        require(Double.isFinite(length)&&length>0&&length<=7200,UNAVAILABLE);
        JSONArray formats=items(data,"formats");
        require(formats.length()>0&&formats.length()<=150,UNAVAILABLE);
        boolean mp4=false;
        for(int i=0;i<formats.length();i++){
            JSONObject f=formats.optJSONObject(i);
            require(f!=null,UNAVAILABLE);
            checkPublicFile(f);
            int height=f.optInt("height",0);
            if("mp4".equals(f.optString("ext"))&&height>0&&height<=8192&&
                    !"none".equals(f.optString("vcodec")))mp4=true;
        }
        require(mp4,UNAVAILABLE);
        String norm=key(title);
        require(norm.length()>=3,WRONG);
        // The exact path and all parameters are constructed on the phone. No arbitrary
        // provider response is ever passed to the HTTP client as a URL.
        HttpUrl url=HttpUrl.get("https://"+HOST+"/api/download").newBuilder()
                .addQueryParameter("url",share).addQueryParameter("format_id","best")
                .addQueryParameter("mode","video").build();
        requested=url.toString();expectedName=norm;duration=length;
        return plan(requested,title,length).put("description",title+"\n"+owner);
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        require(!requested.isEmpty()&&requested.equals(url.toString())&&share.equals(url.queryParameter("url")),WRONG);
        super.checkTarget(url);
    }
    @Override void checkAttachment(String type,String disposition)throws Failure{
        require(type.equals("application/octet-stream")||type.equals("video/mp4"),UNAVAILABLE);
        require(disposition.length()<1024,WRONG);
        Matcher m=ATTACHMENT.matcher(disposition.trim());
        require(m.matches()&&!expectedName.isEmpty(),WRONG);
        String actual=key(m.group(1));
        // The public file service trims long file stems to 75 characters.
        require(expectedName.equals(actual)||(m.group(1).length()==75&&actual.length()>=32&&
                expectedName.startsWith(actual)),WRONG);
    }
    void checkTracks(PhoneVideo.Info media)throws Failure{
        double tolerance=Math.max(.8,Math.min(2,duration*.008));
        require(duration>0&&media.video&&media.audio&&media.videoSeconds>0&&media.audioSeconds>0&&
                Math.abs(media.videoSeconds-duration)<=tolerance&&Math.abs(media.audioSeconds-duration)<=tolerance&&
                Math.abs(media.seconds-duration)<=tolerance,UNAVAILABLE);
    }
    @Override String note(){return "已按该 Vimeo 链接核对片名、时长与音画。文件由 "+HOST+" 提供。";}
}

package studio.youguang.wenan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** Optional read of a public, unencrypted, complete on-demand playlist.
 * The provider gets only a canonical public post. Use its published manifest
 * as-is. No session data, URL generation for delivery, or cross-site redirects. */
final class PhoneVideoLists extends PhoneOnline {
    private static final String HOST="googlevideo.com";
    private static final String WRONG="未能确认这份播放列表属于原作品。";
    private static final String EMPTY="当前没有可完整下载的公开播放列表，请查看原平台的保存选项。";
    private static final Pattern CLIP=Pattern.compile("/(shorts|embed)/([a-zA-Z0-9_-]{11})/?");
    private PhoneVideoLists(String share,String id){
        super("手机暂时连不上 YouTube，可以查询这条公开作品是否提供下载。","YouTube",
                PhonePublicFiles.HOST,share,"YouTube · "+id,HOST);
    }
    static PhoneVideoLists youtube(HttpUrl url){
        if(!url.isHttps()||url.port()!=443||url.fragment()!=null||!url.username().isEmpty()||!url.password().isEmpty()
                ||url.querySize()>5||url.queryParameterNames().size()!=url.querySize())return null;
        String host=url.host(),path=url.encodedPath(),id,address;
        boolean watch=path.equals("/watch")&&!host.equals("youtu.be");
        for(String name:url.queryParameterNames()){
            String value=url.queryParameter(name);
            if(value==null||!value.matches("[a-zA-Z0-9_-]{1,80}"))return null;
            if(!(watch&&name.equals("v"))&&!name.matches("si|t|feature|utm_medium|utm_source"))return null;
        }
        if(host.equals("youtu.be")){
            if(!path.matches("/[a-zA-Z0-9_-]{11}/?"))return null;
            id=path.substring(1,12);
            address="https://youtu.be/"+id;
        }else{
            if(!host.equals("www.youtube.com")&&!host.equals("youtube.com")&&!host.equals("m.youtube.com"))return null;
            if(watch){
                id=url.queryParameter("v");
                if(id==null||!id.matches("[a-zA-Z0-9_-]{11}"))return null;
                address="https://www.youtube.com/watch?v="+id;
            }else{
                Matcher m=CLIP.matcher(path);if(!m.matches())return null;
                id=m.group(2);
                address=m.group(1).equals("shorts")?"https://www.youtube.com/shorts/"+id:"https://www.youtube.com/watch?v="+id;
            }
        }
        return new PhoneVideoLists(address,id);
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        HttpUrl target=HttpUrl.get("https://"+service+"/api/parse").newBuilder().addQueryParameter("url",share).build();
        return parse(new JSONObject(read(links,target.toString(),"application/json")));
    }
    JSONObject parse(JSONObject response)throws Exception{
        require(Boolean.TRUE.equals(response.opt("success")),EMPTY);
        JSONObject data=part(response,"data");
        require(share.equals(data.optString("url"))&&"youtube".equals(data.optString("platform")),WRONG);
        PhoneChannels.permissions(response);
        PhoneChannels.checkMetadata(data);
        double length=data.optDouble("duration",0);
        require("video".equals(data.optString("kind"))&&"video".equals(data.optString("type"))
                &&"muxed".equals(data.optString("videoAudioMode"))&&length>0&&length<=7200
                &&"browser-hls-download".equals(part(data,"mediaActions").optString("video")),EMPTY);
        String source=data.optString("downloadVideoUrl","");
        require(source.equals(data.optString("originDownloadVideoUrl")),WRONG);
        validateMedia(source,"manifest."+HOST);
        require(HttpUrl.get(source).encodedPath().startsWith("/api/manifest/"),WRONG);
        return obj("title",clip(data.optString("title",""),4000),"seconds",length,"origin","verified-public-post",
                "plans",new JSONArray().put(obj("kind","hls","url",source)));
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        require(url.host().matches("[a-z0-9-]+\\.googlevideo\\.com"),WRONG);
        validateMedia(url.toString(),url.host());
        require(url.encodedPath().startsWith("/api/manifest/")||url.encodedPath().equals("/videoplayback")
                ||url.encodedPath().startsWith("/videoplayback/"),WRONG);
    }
    @Override String note(){return "原帖由 "+service+" 核对，分段直接来自 "+mediaHost+"，由手机合并。";}
}

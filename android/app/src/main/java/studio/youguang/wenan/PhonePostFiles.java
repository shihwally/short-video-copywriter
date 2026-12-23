package studio.youguang.wenan;

import java.text.Normalizer;
import java.util.Locale;
import okhttp3.HttpUrl;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** For an explicitly approved pair of public services. Independently match the
 * post before accepting the second service's own, unmodified attachment URL.
 * API reference: github.com/Vette1123/social-media-downloader. */
final class PhonePostFiles extends PhoneOnline {
    static final String HOST="www.socialdownloader.space";
    private static final String WRONG="在线服务没有返回可确认的同一条作品。";
    private static final String EMPTY="未取得含原声的完整视频，未写入相册。";
    private final PhoneOnline reference;
    private String delivered="";
    private long bytes;
    private boolean estimated;

    PhonePostFiles(PhoneOnline provider){
        super(provider.getMessage(),provider.platform,HOST,provider.share,provider.author,HOST);
        reference=provider;
        verifyWith=provider.service;
    }
    private static String norm(String s){
        return Normalizer.normalize(s,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
    }
    @Override JSONObject resolve(PhoneLinks links)throws Exception{
        JSONObject known=reference.resolve(links);
        require(current()&&!links.stopped(),"确认已失效或已取消。");
        return parse(known,api(links,"/api/download",obj("url",share)));
    }
    JSONObject parse(JSONObject known,JSONObject result)throws Exception{
        delivered="";
        estimated=false;
        JSONObject data=part(result,"metadata");
        checkPublicFile(result);
        checkPublicFile(data);
        String label=platform.equals("X")?"twitter":platform.toLowerCase(Locale.ROOT);
        require(Boolean.TRUE.equals(result.opt("success"))&&label.equals(data.optString("platform"))
                &&Boolean.FALSE.equals(data.opt("isPhotoCarousel"))&&items(data,"images").length()==0,WRONG);
        String title=data.optString("title","").trim(),owner=data.optString("author","").trim();
        require(!title.isEmpty()&&title.length()<5000,EMPTY);
        String relative=result.optString("downloadUrl","");
        require(relative.startsWith("/api/video?")&&relative.length()<3960&&!relative.contains("\\")&&!relative.contains("#"),WRONG);
        HttpUrl file=PhoneLinks.checked("https://"+HOST+relative);
        String source=file.queryParameter("url");
        require(file.host().equals(HOST)&&file.encodedPath().equals("/api/video")&&file.querySize()==1&&
                source!=null&&source.startsWith("https://"),WRONG);
        HttpUrl origin=PhoneLinks.checked(source);
        require(origin.fragment()==null&&origin.isHttps()&&origin.port()==443,WRONG);
        // Never construct a URL from a media token or call the embedded URL.
        // Only the approved service's verbatim /api/video response is eligible.
        if(!data.isNull("directVideoUrl")&&!data.optString("directVideoUrl").isEmpty())
            require(source.equals(data.optString("directVideoUrl")),WRONG);
        String knownTitle=known.optString("title","");
        double length=known.optDouble("seconds",0);
        bytes=data.optLong("sizeBytes",0);
        require(bytes>=0&&bytes<=StudioClient.LIMIT,"视频超过 1 GB 处理上限。");
        switch(platform){
            case "X":{
                require(reference instanceof PhoneOnline.Twitter&&origin.host().equals("video.twimg.com")
                        &&origin.encodedPath().endsWith(".mp4"),WRONG);
                HttpUrl primary=PhoneLinks.checked(items(known,"plans").getJSONObject(0).getString("url"));
                require(origin.host().equals(primary.host())&&primary.encodedPath().equals(origin.encodedPath()),WRONG);
                break;
            }
            case "Reddit":{
                require(reference instanceof PhoneOnline.Reddit&&owner.equalsIgnoreCase(author),WRONG);
                String media=((PhoneOnline.Reddit)reference).rootMedia;
                require(!media.isEmpty()&&origin.host().equals("packaged-media.redd.it")
                        &&origin.pathSegments().get(0).equals(media)&&origin.encodedPath().endsWith(".mp4"),WRONG);
                length=data.optDouble("duration",0);
                break;
            }
            case "Dailymotion":{
                String name=norm(knownTitle),offered=norm(title);
                require(reference instanceof PhonePublicFiles&&name.length()>=9&&offered.startsWith(name)
                        &&origin.host().equals("cobaltapi.cjs.nz")&&origin.encodedPath().equals("/tunnel")
                        &&Boolean.TRUE.equals(data.opt("directIsAttachment"))&&source.equals(data.optString("directVideoUrl"))
                        &&bytes>0,WRONG);
                // totalStreamBytes in the upstream downloader.ts also reports
                // estimated-content-length for dynamically muxed streams.
                estimated=true;
                break;
            }
            default:throw new Failure(WRONG);
        }
        require(length>0&&length<=7200,EMPTY);
        delivered=file.toString();
        return plan(delivered,knownTitle.isEmpty()?title:knownTitle,length);
    }
    @Override void checkTarget(HttpUrl url)throws Failure{
        require(!delivered.isEmpty()&&delivered.equals(url.toString()),WRONG);
        super.checkTarget(url);
    }
    @Override void checkAttachment(String type,String disposition)throws Failure{
        require(type.equals("video/mp4")||type.equals("application/octet-stream"),EMPTY);
    }
    void checkSize(long size)throws Failure{
        require(size>0&&size<=StudioClient.LIMIT&&(estimated||bytes==0||bytes==size),"作品大小与传输结果不一致，已停止保存。");
    }
    void verifyTimeline(PhoneVideo.Info info,double expected)throws Failure{
        if(!estimated)return;
        // The reference service supplies a duration independently of the file
        // service. Check BOTH tracks, never just the longest track in the MP4.
        double margin=Math.min(1.8,Math.max(.65,expected*.008));
        require(expected>0&&info.video&&info.audio
                &&Math.abs(info.videoSeconds-expected)<=margin
                &&Math.abs(info.audioSeconds-expected)<=margin
                &&Math.abs(info.videoSeconds-info.audioSeconds)<=margin,
                "音频或视频未到片尾，已停止保存。");
    }
    boolean needsAlbumContainer(){return estimated;}
    @Override String note(){return "已在 "+verifyWith+" 核对原帖，文件由 "+HOST+" 提供。";}
}

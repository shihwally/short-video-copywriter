package studio.youguang.wenan;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/**
 * Tencent's guest preview, adapted from the MIT StreamSave and ucmao/media-parser
 * projects. See assets/opensource. Only the public metadata requests are used.
 * One optional online lookup uses a public URL after explicit per-job consent.
 * No credentials, cookies, private requests, user text or keys are forwarded.
 */
final class PhoneChannels {
    static final String LABEL="微信视频号";
    static final String SERVICE="v.mtotech.com";
    private static final String ORIGIN="https://channels.weixin.qq.com";
    private static final String SHORT="/finder-preview/pages/sph", FULL="/finder-preview/pages/feed";
    private static final String ONLY_PREVIEW="视频号公开页只返回了预览信息，没有提供可保存的原视频。";
    private static final String DENIED="视频号没有开放此作品的下载权限。请在原平台查看。";
    private static final String MISMATCH="发布信息与腾讯原帖不一致，未保存这条视频。";
    private static final String EXPIRED="这次确认已失效，请重新打开分享链接。";
    private static final MediaType JSON=MediaType.get("application/json; charset=utf-8");

    private PhoneChannels(){}

    static boolean preview(HttpUrl page){
        return page.isHttps()&&page.port()==443&&page.username().isEmpty()&&page.password().isEmpty()
                &&page.host().equals("channels.weixin.qq.com")
                &&(SHORT.equals(page.encodedPath())||FULL.equals(page.encodedPath()));
    }
    private static String single(HttpUrl page,String name){
        if(page.queryParameterValues(name).size()!=1)return "";
        String s=page.queryParameter(name);
        return s==null?"":s;
    }
    // Only a published short link or the equivalent short preview is eligible.
    // Never reconstruct a public link from a private or parameter-bearing URL.
    static String canonical(HttpUrl original,HttpUrl page){
        if(!preview(page)||!SHORT.equals(page.encodedPath())||page.querySize()!=1||
                page.fragment()!=null||original.fragment()!=null)return "";
        String id=single(page,"id");
        if(!id.matches("[a-zA-Z0-9_-]{4,128}"))return "";
        String share="https://weixin.qq.com/sph/"+id;
        if(original.equals(page)||original.toString().equals(share)||original.toString().equals(share+"/"))
            return share;
        return "";
    }
    private static JSONObject post(PhoneLinks links,HttpUrl target,JSONObject input,HttpUrl ref)throws Exception{
        Request.Builder b=links.request(target).header("Accept","application/json")
                .tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE)
                .post(RequestBody.create(input.toString().getBytes(StandardCharsets.UTF_8),JSON));
        if(ref!=null)b.header("Origin",ORIGIN).header("Referer",ref.toString());
        try(Response r=links.exchange(b.build(),true)){
            if(r.code()==401||r.code()==403||r.code()==429)throw new Failure("服务暂未授权或限制了访问，请稍后查看原帖。");
            require((r.code()==200||r.code()==201)&&r.body()!=null&&target.equals(r.request().url())
                    &&r.header("Content-Type","").toLowerCase(Locale.ROOT).startsWith("application/json"),
                    "视频号读取服务暂不可用，未保存文件。");
            return new JSONObject(new String(bounded(r.body().byteStream(),1<<20),StandardCharsets.UTF_8));
        }catch(Failure e){throw e;}
        catch(IOException|JSONException e){
            throw new Failure(links.stopped()?"已取消。":"未能读取发布信息，请检查手机网络后重试。");
        }finally{links.finished();}
    }
    private static String field(JSONObject o,String key){
        Object v=o.opt(key);return v instanceof String?((String)v).trim():"";
    }
    static void permissions(JSONObject o)throws Failure{
        for(String key:new String[]{"canSave","canDownload","allowDownload","allow_download","can_download","isDownloadable"})
            require(!o.has(key)||o.optBoolean(key,false)||"1".equals(o.optString(key)),DENIED);
        for(String key:new String[]{"isPrivate","isPaid","isPreview","isEncrypted","hasDRM","has_drm","is_drm",
                "isLive","requireLogin","downloadForbidden","noDownload","disableDownload","forbidDownload","encrypted","drm","decodeKey"})
            require(!o.has(key)||o.isNull(key)||"0".equals(o.optString(key))||"false".equals(o.optString(key))||"".equals(o.optString(key)),DENIED);
    }
    static void checkMetadata(JSONObject o)throws Failure{
        permissions(o);
        for(String group:new String[]{"permissions","videoControl","permission","downloadInfo","rights"})permissions(part(o,group));
    }
    private static void offer(LinkedHashSet<String> media,String raw)throws Failure{
        if(raw.isEmpty())return;
        HttpUrl url=HttpUrl.parse(raw);
        require(raw.length()<=8192&&url!=null&&url.isHttps()&&url.port()==443
                &&url.host().equals("finder.video.qq.com")&&!url.encodedPath().equals("/")
                &&url.username().isEmpty()&&url.password().isEmpty()&&url.fragment()==null,
                "未能确认视频来自腾讯，已停止下载。");
        media.add(url.toString());
    }
    private static JSONObject plans(LinkedHashSet<String> media,String text){
        JSONArray list=new JSONArray();
        for(String url:media)list.put(obj("kind","full","url",url));
        return obj("plans",list,"title",LABEL,"description",clip(text,4000),"origin","channels");
    }
    static JSONObject lookup(PhoneLinks links,HttpUrl original,HttpUrl page,boolean asText)throws Exception{
        require(preview(page),ONLY_PREVIEW);
        String path=page.encodedPath();
        JSONObject input;
        HttpUrl.Builder ref=HttpUrl.get(ORIGIN+path).newBuilder();
        if(SHORT.equals(path)){
            String id=single(page,"id");
            require(id.matches("[A-Za-z0-9_-]{4,128}"),"视频号短链接格式不完整，请重新分享。");
            ref.addQueryParameter("id",id);
            input=obj("baseReq",obj("generalToken",""),"shortUri",id);
        }else{
            String eid=single(page,"eid"), access=single(page,"token");
            require(eid.length()>=4&&eid.length()<=768&&access.length()>=4&&access.length()<=1536,
                    "视频号预览链接不完整，请从原帖重新分享。");
            ref.addQueryParameter("eid",eid).addQueryParameter("token",access);
            input=obj("baseReq",obj("generalToken",access),"exportId",eid);
        }
        HttpUrl target=HttpUrl.get(ORIGIN+"/finder-preview/api/feed/get_feed_info").newBuilder()
                .addQueryParameter("_pageUrl",ORIGIN+path).build();
        return interpret(original,page,post(links,target,input,ref.build()),asText);
    }
    static JSONObject interpret(HttpUrl original,HttpUrl page,JSONObject body,boolean asText)throws Exception{
        require(body.optInt("errCode",-1)==0,"腾讯暂未提供这条作品的信息。");
        JSONObject data=part(body,"data"),problem=part(data,"errMsg"),feed=part(data,"feedInfo");
        int code=problem.optInt("type",0);
        if(code==4)throw new Failure("腾讯提示需前往微信观看此内容，网页没有提供原视频。");
        require(code==0&&field(problem,"title").isEmpty()&&feed.length()>0,"此视频号作品暂时无法播放，请在微信中查看。");
        checkMetadata(body);checkMetadata(data);checkMetadata(feed);
        String desc=field(feed,"description");
        LinkedHashSet<String> files=new LinkedHashSet<>();
        for(JSONObject entry:new JSONObject[]{part(feed,"h264VideoInfo"),feed,part(feed,"h265VideoInfo")}){
            checkMetadata(entry);offer(files,field(entry,"videoUrl"));
        }
        if(!files.isEmpty()||asText&&!desc.isEmpty())return plans(files,desc);
        String share=canonical(original,page), author=field(part(data,"authorInfo"),"nickname");
        long time=feed.optLong("createtime",0);
        if(!asText&&!share.isEmpty()&&!author.isEmpty()&&author.length()<=160&&time>0&&desc.length()<=4000
                &&!feed.optBoolean("isHardAd",false)&&!feed.has("liveInfo")&&feed.optJSONArray("imageList")==null)
            throw new Choice(share,author,time,desc,field(feed,"coverUrl"));
        throw new Failure(ONLY_PREVIEW);
    }

    // A capability with a short lifetime in memory. No persistent "always allow" switch.
    static final class Choice extends PhoneOnline {
        final String desc,cover;
        final long created;
        Choice(String share,String author,long created,String desc,String cover){
            super(ONLY_PREVIEW,LABEL,SERVICE,share,author,"finder.video.qq.com");
            this.created=created;this.desc=desc;this.cover=cover;
        }
        @Override String note(){return "由 "+SERVICE+" 查询这条公开链接。手机已核对发布信息，并从腾讯下载。";}
        @Override JSONObject resolve(PhoneLinks links)throws Exception{
            require(current()&&share.matches("https://weixin\\.qq\\.com/sph/[a-zA-Z0-9_-]{4,128}"),EXPIRED);
            return verified(post(links,HttpUrl.get("https://"+SERVICE+"/api/resolve"),obj("url",share),null));
        }
        JSONObject verified(JSONObject output)throws Failure{
            require(Boolean.TRUE.equals(output.opt("ok")),"在线服务未返回可用的视频号作品。");
            JSONObject data=part(output,"data");
            checkMetadata(output);checkMetadata(data);
            require(data.optInt("media_type",0)==4,"该作品没有可保存的普通视频。");
            require(author.equals(field(data,"author"))&&created==data.optLong("created_at",-1)
                    &&desc.equals(field(data,"description")),MISMATCH);
            if(!cover.isEmpty()){
                HttpUrl ref=HttpUrl.parse(cover),candidate=HttpUrl.parse(field(data,"cover_url"));
                require(ref!=null&&candidate!=null&&ref.isHttps()&&candidate.isHttps()&&ref.host().equals(candidate.host())
                        &&ref.encodedPath().equals(candidate.encodedPath()),MISMATCH);
            }else require(!desc.isEmpty(),MISMATCH);
            LinkedHashSet<String> files=new LinkedHashSet<>();
            offer(files,field(data,"h264_url"));offer(files,field(data,"h265_url"));
            require(!files.isEmpty(),"腾讯没有返回可保存的视频文件。");
            return plans(files,desc);
        }
    }
}

package studio.youguang.wenan;

import java.util.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Test-only HTTP milestones. Excludes request paths, payloads, query values and credentials. */
final class PhonePublicTrace extends PhoneLinks {
    JSONArray steps;
    PhonePublicTrace(PhoneModels models){super(models,new PhoneSpeech(models));}
    void start(){steps=new JSONArray();}
    private static final String[] SIGNALS={
        "videoObject","__INITIAL_STATE__","__NEXT_DATA__","__playinfo__","playurl","playinfo","playback","durl",
        "videoData","bvid","\"cid\"","adaptationSet","baseUrl","VideoPhoto:","mp4","m3u8","photoUrl",
        "downloadUrl","mainMvUrls","photoId","videoId","media_info","video_info","video_list","videoResource",
        "downloadAddr","playAddr","caption","allowDownload","disableDownload","canDownload","streamingData",
        "LOGIN_REQUIRED","UNPLAYABLE","ytInitialPlayerResponse","\"formats\"","\"adaptiveFormats\"","contentUrl",
        "og:video","<video","<source","player:stream","\"video\"","\"photo\"","\"media\"","验证码","需要登录",
        "登录后","请登录","仅支持在","内容不存在","已失效","已删除","访问频繁","访问异常","captcha","Access Denied",
        "forbidden","unavailable","not available","not found","security check","riskControl","window.__",
        "__APOLLO_STATE__","__UNIVERSAL_DATA_FOR_REHYDRATION__","\"playabilityStatus\"","\"jsapi\"","\"errors\"",
        "SSR_HYDRATED_DATA","SSR_DATA","INITIAL_DATA","renderData","videoPlayInfo","videoPlayList","playInfo",
        "playAddr","h5_url","srcUrl","VideoResource","videoUrl","video_list","standard_video_resource",
        "play_url","main_url","play_list","itemId","video_duration","download_url","duration","application/ld+json",
        "page_data","html5_playurl","is_playable","isUnplayable","is_unplayable","videoModel","<script type=\"application/json"
    };
    static JSONObject shape(String body)throws Exception{
        Set<String> names=new LinkedHashSet<>();
        Matcher m=Pattern.compile("(?:window\\.|\\b(?:var|let|const)\\s+)([A-Za-z_][A-Za-z0-9_]{1,44})\\s*=(?!=)").matcher(body);
        while(m.find()&&names.size()<30)names.add(m.group(1));
        String lower=body.toLowerCase(Locale.ROOT);
        JSONArray hints=new JSONArray();
        for(String k:SIGNALS)if(lower.contains(k.toLowerCase(Locale.ROOT)))hints.put(k);
        JSONObject out=obj("state",new JSONArray(names),"markers",hints);
        if(lower.contains("playurl")||lower.contains("play_url")){
            Set<String> fields=new LinkedHashSet<>();
            Matcher m2=Pattern.compile("\"([A-Za-z_][a-zA-Z_0-9]{1,41})\"\\s*:").matcher(body);
            while(m2.find()&&fields.size()<67){
                String name=m2.group(1);
                if(name.toLowerCase(Locale.ROOT).matches(".*(player|play|url|video|model|download|unavail|blocked|copyright|perm|vip|duration|definition|preview|watermark|image|media|format|stream|audio|bitrate).*"))fields.add(name);
            }
            out.put("mediaFields",new JSONArray(fields));
            JSONArray blocks=new JSONArray();
            for(org.jsoup.nodes.Element el:org.jsoup.Jsoup.parse(body).select("script")){
                String raw=el.data(), folded=raw.toLowerCase(Locale.ROOT);
                if(!folded.contains("playurl")&&!folded.contains("videoobject")&&!folded.contains("play_url"))continue;
                JSONObject block=obj("length",raw.length());
                if(el.id().matches("[a-zA-Z_][a-zA-Z_0-9-]{0,38}"))block.put("id",el.id());
                if(el.attr("type").matches("[a-zA-Z0-9/+.-]{1,48}"))block.put("type",el.attr("type"));
                Matcher assign=Pattern.compile("(?:window\\.|(?:let|const|var)\\s+)([A-Za-z_][A-Za-z0-9_]{1,44})\\s*=(?!=)").matcher(raw);
                if(assign.find())block.put("assignment",assign.group(1));
                blocks.put(block);
                if(blocks.length()>7)break;
            }
            out.put("blocks",blocks);
        }
        if(body.trim().startsWith("{")&&body.length()<2_500_000)try{
            JSONObject value=new JSONObject(body);
            out.put("fields",fields(value));
            for(String k:new String[]{"data","result","error","playabilityStatus"}){
                if(value.optJSONObject(k)!=null)out.put(k,fields(value.optJSONObject(k)));
            }
            for(String k:new String[]{"code","status","result","errno","errCode","ok"}){
                if(value.opt(k) instanceof Number)out.put(k,value.opt(k));
            }
            String message=value.optString("errMsg","")+" "+value.optString("desc","");
            if(message.matches("(?i).*(登录|登[陸录]|login|sign.in|not.auth).*"))out.put("signIn",true);
            if(message.matches("(?i).*(无效|不存在|过期|invalid|expired|not.found).*"))out.put("expired",true);
        }catch(Exception ignore){}
        if(body.contains("__INITIAL_STATE__")){
            Matcher state=Pattern.compile("(?:window\\.)?__INITIAL_STATE__\\s*=\\s*(?=\\{)").matcher(body);
            if(state.find())try{
                JSONObject d=(JSONObject)new JSONTokener(body.substring(state.end())).nextValue();
                JSONObject structs=new JSONObject();describe(d,"root",structs,0);
                out.put("structure",structs);
                JSONObject b=d.optJSONObject("video");
                if(b!=null&&b.has("playUrlInfo")&&b.has("viewInfo")){
                    JSONObject view=b.getJSONObject("viewInfo");
                    int n=b.optInt("p",1);
                    JSONObject evidence=obj("episode",n);
                    JSONArray episodes=view.optJSONArray("pages");
                    if(episodes!=null&&n>0&&n<=episodes.length()){
                        for(int i=0;i<episodes.length();i++){
                            JSONObject part=episodes.getJSONObject(i);
                            if(part.optLong("cid",-1)==view.optLong("cid",-2))evidence.put("mainCidEpisode",i+1);
                            if(part.optLong("cid",-1)==b.optLong("cid",-2))evidence.put("streamCidEpisode",i+1);
                        }
                        evidence.put("episodeSeconds",episodes.getJSONObject(n-1).optDouble("duration",0));
                    }
                    JSONArray streams=b.optJSONArray("playUrlInfo");
                    if(streams!=null&&streams.length()==1)evidence.put("playMs",streams.getJSONObject(0).optLong("length"));
                    out.put("episodeCheck",evidence);
                }
            }catch(Exception ignore){out.put("initialStateUnreadable",true);}
        }
        return out;
    }
    private static void describe(Object thing,String path,JSONObject shapes,int level)throws Exception{
        if(level>8||shapes.length()>55)return;
        if(thing instanceof JSONArray){
            JSONArray a=(JSONArray)thing;
            if(a.length()!=0)describe(a.opt(0),path+"[]",shapes,level+1);
        }else if(thing instanceof JSONObject){
            JSONObject d=(JSONObject)thing;
            if(level<=1||path.toLowerCase(Locale.ROOT).matches(".*(player|playurl|video|media|dash|durl|detail|data|photo|rights|info).*")){
                JSONObject item=new JSONObject();
                item.put("keys",fields(d));
                for(String k:new String[]{"duration","timelength","type","quality","isPreview","is_preview","download","allowDownload","isPay","needLogin","noCache","pay","is_stein_gate","code","isDRM","forbidDownload","no_reprint","no_download","noDownload","isLimit","isPreviewVideo","isFree","canDownload","vipOnly","isLive"}){
                    Object v=d.opt(k);
                    if(v instanceof Boolean||(v instanceof Number&&Math.abs(((Number)v).longValue())<10000000))item.put(k,v);
                }
                shapes.put(path,item);
            }
            for(Iterator<String> it=d.keys();it.hasNext()&&shapes.length()<=55;){
                String k=it.next();Object v=d.opt(k);
                if((v instanceof JSONObject||v instanceof JSONArray)&&k.matches("[a-zA-Z_][a-zA-Z0-9_]{0,31}"))describe(v,path+"."+k,shapes,level+1);
            }
        }
    }
    private static JSONArray fields(JSONObject data){
        JSONArray keys=new JSONArray();
        for(Iterator<String> it=data.keys();it.hasNext()&&keys.length()<24;){
            String k=it.next();
            if(k.matches("[A-Za-z_][a-zA-Z0-9_]{0,38}"))keys.put(k);
        }
        return keys;
    }
    @Override Response exchange(Request request,boolean metadata)throws Exception{
        if(steps==null||steps.length()>=38)return super.exchange(request,metadata);
        JSONObject step=obj("request",request.method(),"host",request.url().host(),"metadata",metadata);
        steps.put(step);
        Response r;
        try{r=super.exchange(request,metadata);}
        catch(Exception e){step.put("error",e.getClass().getSimpleName());throw e;}
        try{
            String ct=r.header("Content-Type","").split(";")[0].trim().toLowerCase(Locale.ROOT);
            step.put("to",r.request().url().host()).put("status",r.code()).put("type",ct);
            if(r.body()!=null)step.put("length",r.body().contentLength());
            if(metadata&&r.body()!=null&&r.isSuccessful()&&!request.method().equals("HEAD")&&
                    (ct.contains("html")||ct.contains("json")||ct.equals("text/plain"))){
                step.put("shape",shape(r.peekBody(6<<20).string()));
            }
        }catch(Exception e){step.put("inspection",e.getClass().getSimpleName());}
        return r;
    }
}

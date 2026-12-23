package studio.youguang.wenan;

import android.content.Context;
import android.util.Base64;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import static studio.youguang.wenan.PhoneIO.*;

/** The metadata reader can't choose files, use login sessions or provide shell arguments. */
public final class PhoneSources {
    private static final String WHEEL="yt_dlp-2026.12.12-py3-none-any.whl";
    private static final String DIGEST="76b13e5485f34841bf10807be1103bb9d8e0551c0aef9aedbfd0e8eb69d9d974";
    private static final Object LOCK=new Object();
    private final Context context;
    private final PhoneLinks links;
    private final JSONObject sites;
    private long until,bytes;
    private int calls;
    private PublicVisit visit;
    private boolean newsItem;
    private static final String NEWS_GUEST="https://ttwid.bytedance.com/ttwid/union/register/";
    private String source="";
    PhoneSources(Context ctx,PhoneLinks owner)throws Failure {
        context=ctx;links=owner;
        try{sites=new JSONObject(asset(ctx,"platforms.json"));}
        catch(Exception e){throw new Failure("无法读取平台目录。");}
    }
    String site(HttpUrl url){
        String host=url.host().replaceFirst("\\.$","");
        if(host.equals("weixin.qq.com")&&url.encodedPath().startsWith("/sph/"))return "微信视频号";
        for(Iterator<String> i=sites.keys();i.hasNext();){
            String name=i.next();
            JSONArray domains=items(sites,name);
            for(int j=0;j<domains.length();j++){
                String d=domains.optString(j);
                if(host.equals(d)||host.endsWith("."+d))return name;
            }
        }
        return "";
    }
    private File wheel()throws Exception{
        File path=new File(context.getCodeCacheDir(),WHEEL);
        if(path.isFile()&&path.length()==3201786L&&DIGEST.equalsIgnoreCase(hash(path,"SHA-256")))return path;
        File temp=File.createTempFile("wenan-public-",".tmp",context.getCodeCacheDir());
        try{
            try(InputStream in=context.getAssets().open("public_media/"+WHEEL);FileOutputStream out=new FileOutputStream(temp)){
                byte[] b=new byte[65536];
                for(int n;(n=in.read(b))!=-1;)out.write(b,0,n);
            }
            require(DIGEST.equalsIgnoreCase(hash(temp,"SHA-256"))&&temp.setReadOnly(),"公开链接组件校验失败。");
            require(temp.renameTo(path),"无法准备链接组件，请检查手机空间。");
            return path;
        }finally{if(temp.exists())discard(temp);}
    }
    private JSONObject call(String module,String method,Object...args)throws Exception{
        synchronized(LOCK){
            if(!Python.isStarted())Python.start(new AndroidPlatform(context));
            String json=Python.getInstance().getModule(module).callAttr(method,args).toString();
            require(json.length()<=10_000_000,"播放信息过大。");
            JSONObject result=new JSONObject(json);
            if(result.has("restricted")&&!result.has("error"))throw new Failure(result.optString("restricted"));
            return result;
        }
    }
    JSONObject describe(String label,HttpUrl url,String html,boolean text)throws Exception{
        return describe(label,url,html,text,"");
    }
    static final class ArticlePrompt extends Failure{
        final JSONArray choices;
        ArticlePrompt(JSONArray entries){super("原文中有多段视频，请选择要处理的一段。");choices=entries;}
    }
    JSONObject describe(String label,HttpUrl url,String html,boolean text,String articleVideo)throws Exception{
        JSONObject answer=call("wenan_bridge","page",label,url.toString(),html,text,articleVideo);
        JSONArray parts=items(answer,"articleChoices");
        if(parts.length()>0)throw new ArticlePrompt(parts);
        return answer;
    }
    boolean singleZvideo(HttpUrl url){
        return (url.host().equals("www.zhihu.com")||url.host().equals("zhihu.com"))
                &&url.encodedPath().matches("/zvideo/[0-9]{1,24}/?");
    }
    String zvideo(HttpUrl url)throws Exception{
        require(singleZvideo(url),"请分享单条知乎视频。");
        String id=url.pathSegments().get(1);
        HttpUrl item=PhoneLinks.checked("https://www.zhihu.com/api/v4/zvideos/"+id);
        try(Response r=links.exchange(links.request(item).header("Accept","application/json").build(),true)){
            require(r.code()==200&&r.body()!=null&&r.request().url().equals(item)
                    &&r.header("Content-Type","").toLowerCase(Locale.ROOT).contains("json"),
                    "知乎未提供这条作品的信息，请确认作品和下载权限。");
            return new String(bounded(r.body().byteStream(),2<<20),java.nio.charset.StandardCharsets.UTF_8);
        }finally{links.finished();}
    }
    JSONObject manifest(HttpUrl url,String data)throws Exception{
        JSONObject info=call("wenan_sources","hls_json",url.toString(),data);
        if(info.has("error"))throw new Failure(info.optString("error"));
        return info;
    }
    private String publicDocument(HttpUrl target)throws Exception{
        String markup;
        try(Response response=links.exchange(links.request(target).build(),true)){
            if(response.code()==401||response.code()==403||response.code()==429)
                throw new Failure("来源平台要求授权或限制了访问，请在平台中查看原帖。");
            if(response.code()!=200||response.body()==null||!response.request().url().equals(target)||
                    !response.header("Content-Type","").toLowerCase(Locale.ROOT).contains("html"))return "";
            markup=new String(bounded(response.body().byteStream(),6<<20),java.nio.charset.StandardCharsets.UTF_8);
        }finally{links.finished();}
        require(!PhoneLinks.parse(target,markup).noDownload,"发布页面限制保存。");
        return markup;
    }
    /** Only plain public item links. Leave permission-bearing shares and unrelated pages alone. */
    static String xiguaItem(HttpUrl link){
        if(link.query()!=null||link.fragment()!=null)return "";
        if(link.host().equals("m.ixigua.com")&&link.encodedPath().matches("/video/[1-9][0-9]{14,21}/?"))
            return link.pathSegments().get(1);
        if((link.host().equals("www.ixigua.com")||link.host().equals("ixigua.com"))&&
                link.encodedPath().matches("/[1-9][0-9]{14,21}/?"))return link.pathSegments().get(0);
        return "";
    }
    JSONObject matchingNews(HttpUrl start,HttpUrl opened,String html,boolean text)throws Exception{
        String id=xiguaItem(start);
        if(id.isEmpty()||!id.equals(xiguaItem(opened))||html.isEmpty())return obj();
        HttpUrl xigua=PhoneLinks.checked("https://m.ixigua.com/video/"+id);
        HttpUrl mobile=PhoneLinks.checked("https://m.toutiao.com/video/"+id+"/");
        String src=opened.equals(xigua)?html:publicDocument(xigua);
        if(src.isEmpty())return obj();
        JSONObject match=call("wenan_publishers","corresponding_news",id,src,publicDocument(mobile));
        if(!id.equals(match.optString("workId")))return obj();
        JSONObject details=resolve(mobile,text);
        if(!id.equals(details.optString("workId"))||!match.optString("title").equals(details.optString("title"))||
                details.optDouble("seconds",0)<=0||Math.abs(match.optDouble("duration")-details.optDouble("seconds"))>1.05)
            return obj();
        details.put("seconds",match.getDouble("duration"));
        return details;
    }
    JSONObject resolve(HttpUrl url,boolean text)throws Exception{
        source=site(url);
        require(!source.isEmpty()&&!source.equals("抖音"),"此平台没有专用读取器。");
        if(source.equals("今日头条")&&url.host().equals("m.toutiao.com")&&url.encodedPath().matches("/video/[0-9]{8,24}/?"))
            url=url.newBuilder().host("www.toutiao.com").build();
        calls=0;bytes=0;until=System.nanoTime()+60_000_000_000L;
        if(source.equals("微博"))visit=new PublicVisit();
        newsItem=source.equals("今日头条")&&url.host().equals("www.toutiao.com")&&url.encodedPath().matches("/video/[0-9]{8,24}/?");
        try{return call("wenan_bridge","discover",wheel().getAbsolutePath(),url.toString(),text,this);}
        finally{
            until=0;source="";newsItem=false;
            if(visit!=null){visit.clear();visit=null;}
        }
    }
    // Called only by the bundled Python adapter. No JavaScript or raw socket interface.
    static boolean newsGuestRequest(boolean enabled,String address,String type,byte[] data){
        if(!enabled||!NEWS_GUEST.equals(address)||!"application/json".equals(type)||data.length>200)return false;
        try{
            JSONObject value=new JSONObject(new String(data,java.nio.charset.StandardCharsets.UTF_8));
            return value.length()==5&&Integer.valueOf(24).equals(value.get("aid"))
                    &&"www.toutiao.com".equals(value.get("service"))&&"cn".equals(value.get("region"))
                    &&Boolean.FALSE.equals(value.get("needFid"))&&Boolean.TRUE.equals(value.get("union"));
        }catch(Exception ignored){return false;}
    }
    public String readPublic(String method,String address,String type,String base64,String referringPage,String guest)throws Exception{
        require(++calls<=26&&System.nanoTime()<until&&bytes<24L*1024*1024&&!source.isEmpty(),"平台读取超时。");
        HttpUrl url=PhoneLinks.checked(address);
        Request.Builder b=links.request(url);
        if(visit!=null&&site(url).equals(source))b.tag(PublicVisit.class,visit);
        // The embedded reader consumes the publisher's standard document, not an app-launch page.
        if(method.equals("GET")&&((newsItem&&url.host().equals("www.toutiao.com"))
                ||(source.equals("西瓜视频")&&url.host().equals("www.ixigua.com"))))
            b.header("User-Agent","WenanStudio/2.0 (public metadata reader)");
        if(!guest.isEmpty()){
            require(newsItem&&method.equals("GET")&&url.host().equals("www.toutiao.com")
                    &&url.encodedPath().matches("/video/[0-9]{8,24}/?")&&guest.matches("ttwid=[^\\s;\\p{Cntrl}]{1,4096}"),"访客会话范围无效。");
            b.header("Cookie",guest);
        }
        if(!referringPage.isEmpty()){
            HttpUrl r=PhoneLinks.checked(referringPage);
            if(site(r).equals(source))b.header("Referer","https://"+r.host()+"/");
        }
        if("HEAD".equals(method))b.head();
        else if("POST".equals(method)){
            require(base64.length()<710000,"仅接受来源站点的公开查询。");
            String mime=type.toLowerCase(Locale.ROOT).split(";")[0].trim();
            require(Arrays.asList("application/json","application/x-www-form-urlencoded","application/json+protobuf","text/plain").contains(mime),"无法读取请求格式。");
            byte[] body=Base64.decode(base64,Base64.NO_WRAP);
            require(site(url).equals(source)||newsGuestRequest(newsItem,address,mime,body),"仅接受来源站点的公开查询。");
            b.post(RequestBody.create(body,MediaType.get(mime)));
        }else require("GET".equals(method),"请选择公开作品。");
        try(Response response=links.exchange(b.build(),true)){
            JSONObject headers=obj();
            // Permit only the publisher's transient, account-free visitor session for this item.
            if(newsItem&&method.equals("POST")&&NEWS_GUEST.equals(address)&&response.request().url().equals(url)&&response.isSuccessful()){
                for(okhttp3.Cookie c:okhttp3.Cookie.parseAll(url,response.headers())){
                    if(c.name().equals("ttwid")&&c.value().length()<=4096)headers.put("Set-Cookie",c.toString());
                }
            }
            for(String k:new String[]{"Content-Type","Content-Length","Content-Range","Last-Modified","Accept-Ranges","Date","Content-Disposition"}){
                String s=response.header(k);
                if(s!=null)headers.put(k,clip(s,1500));
            }
            byte[] data="HEAD".equals(method)||response.body()==null?new byte[0]:bounded(response.body().byteStream(),6*1024*1024);
            bytes+=data.length;
            return obj("url",response.request().url().toString(),"status",response.code(),"headers",headers,
                       "content",Base64.encodeToString(data,Base64.NO_WRAP)).toString();
        }finally{links.finished();}
    }
}

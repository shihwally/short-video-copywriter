package studio.youguang.wenan;

import org.json.*;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import android.graphics.BitmapFactory;
import java.io.*;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;
import static studio.youguang.wenan.PhoneIO.*;

/** Public links only. Redirects, media URLs and every DNS response are checked independently.
 * No desktop session, browser cookies, WebView script execution or page-provided commands. */
class PhoneLinks {
    static final Pattern LINK=Pattern.compile("https?://[^<>\\s\"'　、。，【】「」『』《》“”‘’！；（）：\u200b\ufeff]+",Pattern.CASE_INSENSITIVE);
    private static final Pattern NEXT_LINK=Pattern.compile("https?://",Pattern.CASE_INSENSITIVE);
    private static final Pattern ROUTER=Pattern.compile("(?:window\\.)?_ROUTER_DATA\\s*=\\s*");
    private static final Pattern PATH_ID=Pattern.compile("/(?:video|note|slides)/([0-9]+)(?:/|$)");
    private static final Pattern DOUYIN_POST=Pattern.compile("/video/([0-9]{15,22})/?");
    private static final long LIMIT=StudioClient.LIMIT;
    private final OkHttpClient http;
    private volatile Call active;
    private volatile boolean cancelled;
    private final PhoneModels models;
    private final PhoneSpeech speech;
    private static final ScheduledThreadPoolExecutor HEADER_TIMEOUT=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"public-link-headers");t.setDaemon(true);return t;
    });
    static {HEADER_TIMEOUT.setRemoveOnCancelPolicy(true);}
    private static boolean publiclyRoutable(InetAddress addr){
        if(addr.isAnyLocalAddress()||addr.isLoopbackAddress()||addr.isLinkLocalAddress()||addr.isSiteLocalAddress()||addr.isMulticastAddress())return false;
        byte[] x=addr.getAddress();int a=x[0]&255,b=x[1]&255,c=x[2]&255;
        if(x.length==4)return a>0&&a<224&&a!=127&&a!=10&&
                !(a==100&&b>=64&&b<128)&&!(a==169&&b==254)&&!(a==172&&b>=16&&b<=31)
                &&!(a==192&&(b==168||b==0||b==88&&c==99))&&!(a==198&&(b==18||b==19||b==51&&c==100))&&!(a==203&&b==0&&c==113);
        return x.length==16&&(a&224)==32&&!(a==32&&b==1&&(c==13&&(x[3]&255)==184||c==0))&&!(a==32&&b==2);
    }
    static List<InetAddress> publicAnswers(List<InetAddress> resolved)throws UnknownHostException{
        List<InetAddress> publicOnly=new ArrayList<>();
        for(InetAddress ip:resolved)if(publiclyRoutable(ip))publicOnly.add(ip);
        if(publicOnly.isEmpty())throw new UnknownHostException("仅支持公开站点。");
        return Collections.unmodifiableList(publicOnly);
    }
    PhoneLinks(PhoneModels db,PhoneSpeech engine){
        models=db;speech=engine;
        http=new OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).proxy(Proxy.NO_PROXY)
                .dns(host->publicAnswers(Dns.SYSTEM.lookup(host)))
                .cookieJar(CookieJar.NO_COOKIES).connectTimeout(8,TimeUnit.SECONDS).readTimeout(35,TimeUnit.SECONDS)
                .callTimeout(25,TimeUnit.MINUTES).build();
    }
    void cancel(){cancelled=true;Call c=active;if(c!=null)c.cancel();}
    boolean stopped(){return cancelled;}
    void finished(){active=null;}
    Request.Builder request(HttpUrl u){
        return new Request.Builder().url(u).header("User-Agent","Mozilla/5.0 (Android 11; Mobile) Wenan/1.0")
                .header("Accept","*/*").header("Accept-Encoding","identity");
    }
    enum Strict { INSTANCE }
    static boolean retryPublicGet(Request request,int code,String backoff,int attempt){
        // Never repeat a consent POST, a denied request, a rate limited request,
        // or a byte stream that has already started. Only retry known endpoints.
        return attempt==0&&PhoneRecovery.eligible(request)
                &&(code==502||code==503||code==504)&&backoff.isEmpty();
    }
    void pauseForRecovery()throws Failure{
        for(int tick=0;tick<10&&!cancelled;tick++){
            try{Thread.sleep(200);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new Failure("已取消。");}
        }
        require(!cancelled,"已取消。");
    }
    Response exchange(Request request,boolean metadata)throws Exception{
        boolean publicFile=request.tag(Strict.class)!=null&&(PhonePublicFiles.HOST.equals(request.url().host())
                ||PhoneVimeo.HOST.equals(request.url().host())||PhoneYouTubeFile.HOST.equals(request.url().host())
                ||PhonePostFiles.HOST.equals(request.url().host())||PhoneVideoJob.HOST.equals(request.url().host())
                ||PhoneOnline.FB_FILE.equals(request.url().host()));
        // A one-time public lookup can be slow to start. Keep it cancellable and
        // give the same POST more time, without issuing a duplicate submission.
        boolean singleLookup=metadata&&request.tag(Strict.class)!=null&&request.method().equals("POST")
                &&(PhoneChannels.SERVICE.equals(request.url().host())||PhoneYouTubeFile.HOST.equals(request.url().host()));
        int responseSeconds=singleLookup?75:publicFile?(metadata?55:PhoneVimeo.HOST.equals(request.url().host())?150:62)
                :(metadata&&PhoneRecovery.eligible(request)?35:metadata?17:23);
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(responseSeconds);
        PublicVisit visit=request.tag(PublicVisit.class);
        OkHttpClient client=visit==null?http:http.newBuilder().cookieJar(visit).build();
        if(request.tag(Strict.class)!=null&&request.method().equals("POST"))
            client=client.newBuilder().retryOnConnectionFailure(false).readTimeout(responseSeconds,TimeUnit.SECONDS).build();
        for(int i=0;i<9;i++){
            require(!cancelled,"已取消。");
            HttpUrl current=checked(request.url().toString());
            long left=until-System.nanoTime();
            if(left<=0)throw new java.net.SocketTimeoutException("response headers");
            Call c=client.newCall(request.newBuilder().url(current).build());
            if(metadata)c.timeout().timeout(responseSeconds,TimeUnit.SECONDS);
            // Keep the header deadline and 35 s read-idle timeout. Large, active
            // transfers may need more than the default 25 minutes on mobile data.
            else if(publicFile)c.timeout().timeout(2,TimeUnit.HOURS);
            active=c;
            if(cancelled)c.cancel();
            // Bound DNS, connection and redirects together. A large, healthy download may
            // legitimately stream for many minutes after the headers have arrived.
            AtomicBoolean waiting=new AtomicBoolean(true);
            ScheduledFuture<?> timeout=HEADER_TIMEOUT.schedule(()->{
                if(waiting.compareAndSet(true,false))c.cancel();
            },left,TimeUnit.NANOSECONDS);
            Response response;
            try{
                response=c.execute();
                if(!waiting.compareAndSet(true,false)){
                    response.close();throw new java.net.SocketTimeoutException("response headers");
                }
            }catch(IOException e){
                if(!cancelled&&!waiting.get())throw new java.net.SocketTimeoutException("response headers");
                if(i==0&&!cancelled&&PhoneRecovery.eligible(request)&&PhoneRecovery.interrupted(e)
                        &&until-System.nanoTime()>TimeUnit.SECONDS.toNanos(10)){
                    waiting.set(false);timeout.cancel(false);
                    pauseForRecovery();
                    continue;
                }
                throw e;
            }finally{waiting.set(false);timeout.cancel(false);}
            if(retryPublicGet(request,response.code(),response.header("Retry-After",""),i)
                    &&until-System.nanoTime()>TimeUnit.SECONDS.toNanos(6)){
                response.close();
                pauseForRecovery();
                continue;
            }
            if(!response.isRedirect())return response;
            try{
                require(request.tag(Strict.class)==null,"在线服务返回了意外的跳转，未继续传送。");
                String location=response.header("Location");
                HttpUrl next=location==null?null:current.resolve(location);
                require(next!=null,"无效的跳转链接。");
                Request.Builder b=request(checked(next.toString()));
                if(request.method().equals("HEAD"))b.head();
                else if(request.method().equals("POST")&&(response.code()==307||response.code()==308)){
                    require(current.host().equals(next.host()),"平台访问需要确认。");
                    b.post(request.body());
                }
                request=b.build();
            }finally{response.close();}
        }
        throw new Failure("链接跳转次数过多。");
    }
    static HttpUrl checked(String input)throws Failure{
        require(input!=null&&input.length()<=4096&&!input.matches("(?s).*[\\x00-\\x20\\\\].*"),"网址无效。");
        HttpUrl url=HttpUrl.parse(input);
        require(url!=null&&url.username().isEmpty()&&url.password().isEmpty()&&
                (url.isHttps()?url.port()==443:url.port()==80),"仅支持公开网页的标准端口。");
        String host=url.host().toLowerCase(Locale.ROOT);
        require(!host.equals("localhost")&&!host.endsWith(".local")&&!host.endsWith(".localhost")&&!host.endsWith(".internal"),"仅支持公开网址。");
        if(host.indexOf(':')>=0||host.matches("[0-9.]+")){
            try{require(publiclyRoutable(InetAddress.getByName(host)),"仅支持公开网址。");}
            catch(UnknownHostException e){throw new Failure("网址无效。");}
        }
        return url.isHttps()?url:url.newBuilder().scheme("https").port(443).build();
    }
    static HttpUrl link(String text)throws Failure{
        Matcher m=LINK.matcher(text);
        String address=null;
        while(m.find()){
            String current=m.group().replaceFirst("[.,;!！）):？】」》’”\\]]+$","");
            require(current.length()>=8,"请粘贴完整网址。");
            // Also guard imports submitted without the browser's one-link picker.
            require(!NEXT_LINK.matcher(current).find(8)&&(address==null||address.equals(current)),
                    "分享里有多个网址，请先选择要处理的那一条。");
            address=current;
        }
        require(address!=null,"没有找到网址，请粘贴完整分享文字或视频链接。");
        return checked(address);
    }
    private static boolean douyin(HttpUrl u){
        String host=u.host().replaceFirst("\\.$","");
        return host.equals("douyin.com")||host.endsWith(".douyin.com")||host.equals("iesdouyin.com")||host.endsWith(".iesdouyin.com");
    }
    /** Resolve a plain desktop permalink to the publisher's mobile share page for that exact work.
     * Short URLs and links with access parameters must retain their original target and query. */
    static HttpUrl mobilePage(HttpUrl u)throws Failure{
        if(!u.host().equals("www.douyin.com")&&!u.host().equals("douyin.com"))return u;
        for(String key:u.queryParameterNames()){
            if(!Arrays.asList("from","source","utm_source","utm_medium","utm_campaign","previous_page","modal_id").contains(key))return u;
        }
        Matcher video=DOUYIN_POST.matcher(u.encodedPath());
        String id=video.matches()?video.group(1):null;
        if(u.queryParameter("modal_id")!=null){
            String modal=u.queryParameter("modal_id");
            require(u.queryParameterValues("modal_id").size()==1&&(id==null||id.equals(modal)),"抖音链接包含多个作品编号，请重新分享单条视频。");
            if(id==null&&(u.encodedPath().equals("/")||u.encodedPath().startsWith("/user/")))id=modal;
        }
        if(id==null||!id.matches("[0-9]{15,22}"))return u;
        return checked("https://www.iesdouyin.com/share/video/"+id+"/");
    }
    static class Page{
        final LinkedHashSet<String> media=new LinkedHashSet<>(),images=new LinkedHashSet<>();
        String title="",description="",workId="";
        double expectedSeconds;
        boolean noDownload,channelCard;
        boolean isShare;
        String body(){return (title+(description.isEmpty()||title.equals(description)?"":"\n"+description)).trim();}
    }
    private static List<String> addresses(JSONObject object){
        JSONArray array=items(object,"url_list");List<String> found=new ArrayList<>();
        for(int i=0;i<Math.min(6,array.length());i++){
            String s=array.optString(i);if(s.startsWith("https://")&&s.length()<=4096)found.add(s);
        }
        return found;
    }
    private static boolean flag(JSONObject o,String k,boolean expected){
        if(!o.has(k))return false;String v=o.optString(k);
        return expected?v.equals("1")||v.equalsIgnoreCase("true"):v.equals("0")||v.equalsIgnoreCase("false");
    }
    private static void restrictions(JSONObject o)throws Failure{
        for(String k:new String[]{"is_private","is_delete","prevent_download","is_prohibited","is_drm","has_drm","is_block",
                "is_pay","download_disabled","no_download","disable_download","forbid_download","is_preview"})
            require(!flag(o,k,true),"作品限制保存，请使用你有权处理的本地文件。");
        for(String k:new String[]{"allow_download","can_download","allowDownload","canDownload","can_save","allow_save"})
            require(!flag(o,k,false),"作品限制保存，请使用你有权处理的本地文件。");
    }
    private static Page embedded(HttpUrl base,String html)throws Exception{
        if(!douyin(base))return null;
        Matcher id=PATH_ID.matcher(base.encodedPath());String wanted=id.find()?id.group(1):"";
        Matcher marker=ROUTER.matcher(html);
        for(int attempt=0;attempt<6&&marker.find();attempt++){
            JSONObject pages;
            try{
                Object data=new JSONTokener(html.substring(marker.end())).nextValue();
                if(!(data instanceof JSONObject))continue;
                pages=part((JSONObject)data,"loaderData");
            }catch(JSONException|StackOverflowError ignored){continue;}
            for(Iterator<String> it=pages.keys();it.hasNext();){
                JSONObject page=part(pages,it.next());
                for(String field:new String[]{"videoInfoRes","noteInfoRes"}){
                    JSONArray list=items(part(page,field),"item_list");
                    for(int i=0;i<Math.min(list.length(),12);i++){
                        JSONObject item=list.optJSONObject(i);
                        if(item==null||!wanted.isEmpty()&&!wanted.equals(item.optString("aweme_id")))continue;
                        JSONObject video=part(item,"video");
                        restrictions(item);restrictions(video);restrictions(part(item,"video_control"));restrictions(part(item,"risk_infos"));
                        restrictions(part(item,"status"));restrictions(part(item,"permissions"));
                        Page result=new Page();result.isShare=true;result.description=clip(item.optString("desc","").trim(),40000);
                        result.workId=item.optString("aweme_id","");
                        result.expectedSeconds=video.optDouble("duration",0)/1000.0;
                        result.media.addAll(addresses(part(video,"download_addr")));
                        if(result.media.isEmpty())result.media.addAll(addresses(part(video,"play_addr")));
                        JSONArray images=items(item,"images");if(images.length()==0)images=items(item,"image_infos");
                        for(int j=0;j<Math.min(images.length(),12);j++){
                            JSONObject pic=images.optJSONObject(j);if(pic==null)continue;
                            List<String> urls=addresses(pic);if(urls.isEmpty())urls=addresses(part(pic,"display_image"));
                            if(!urls.isEmpty())result.images.add(urls.get(0));
                        }
                        if(!result.media.isEmpty()||!result.images.isEmpty()||!result.description.isEmpty())return result;
                    }
                }
            }
        }
        return null;
    }
    private static void add(Set<String> values,HttpUrl base,String path){
        if(path.isEmpty()||values.size()>=12)return;
        HttpUrl u=base.resolve(path);if(u!=null)values.add(u.toString());
    }
    static Page parse(HttpUrl base,String html)throws Exception{
        Page page=embedded(base,html);if(page!=null)return page;
        Page result=new Page();result.isShare=douyin(base);
        Document doc=Jsoup.parse(html,base.toString());
        for(Element el:doc.select("video[controlslist],audio[controlslist]")){
            if(Arrays.asList(el.attr("controlslist").toLowerCase(Locale.ROOT).split("\\s+")).contains("nodownload")){
                result.noDownload=true;
                break;
            }
        }
        result.channelCard=base.host().equals("mp.weixin.qq.com")&&doc.selectFirst("#js_content mp-common-videosnap")!=null;
        for(Element tag:doc.select("video[src],audio[src],source[src]"))
            if(tag.closest("picture")==null)add(result.media,base,tag.attr("src"));
        for(Element tag:doc.select("meta[content]")){
            String key=tag.hasAttr("property")?tag.attr("property"):tag.attr("name");
            String value=tag.attr("content").trim();
            switch(key.toLowerCase(Locale.ROOT)){
                case "og:video":case "og:video:url":case "og:video:secure_url":case "og:audio":add(result.media,base,value);break;
                case "og:image":case "og:image:url":if(!result.isShare)add(result.images,base,value);break;
                case "og:title":case "twitter:title":if(result.title.isEmpty())result.title=clip(value,240);break;
                case "og:description":case "description":case "twitter:description":
                    if(result.description.isEmpty())result.description=clip(value,40000);break;
            }
        }
        if(result.title.isEmpty())result.title=clip(doc.title(),240);
        Element article=doc.selectFirst("article,main,[itemprop=articleBody],#js_content,.article-content");
        if(article!=null){
            result.description=clip(article.wholeText().replaceAll("\\n\\s*\\n+","\n").trim(),40000);
            if(!result.isShare)for(Element tag:article.select("img")){
                for(String key:new String[]{"data-src","data-original","src"})if(tag.hasAttr(key)){add(result.images,base,tag.attr(key));break;}
            }
        }else if(!html.contains("<"))result.description=clip(html.trim(),40000);
        return result;
    }
    private String suffix(String type,HttpUrl url,byte[] head){
        String signature=new String(head,StandardCharsets.ISO_8859_1);
        if(signature.startsWith("\u0089PNG"))return ".png";
        if(signature.startsWith("GIF8"))return ".gif";
        if(signature.startsWith("\u00ff\u00d8\u00ff"))return ".jpg";
        if(signature.startsWith("RIFF")&&signature.contains("WEBP"))return ".webp";
        if(signature.startsWith("RIFF")&&signature.contains("WAVE"))return ".wav";
        if(signature.startsWith("ID3"))return ".mp3";
        if(signature.length()>8&&signature.startsWith("ftyp",4))return type.startsWith("audio/")?".m4a":".mp4";
        switch(type){
            case "video/mp4":return ".mp4";case "video/webm":return ".webm";
            case "video/quicktime":return ".mov";case "video/x-matroska":return ".mkv";
            case "audio/mpeg":return ".mp3";case "audio/mp4":return ".m4a";case "audio/ogg":return ".ogg";
            case "audio/flac":return ".flac";case "audio/aac":return ".aac";case "audio/webm":return ".webm";
            case "audio/wav":case "audio/x-wav":return ".wav";
            case "image/jpeg":return ".jpg";case "image/png":return ".png";case "image/webp":return ".webp";case "image/gif":return ".gif";
        }
        String ext=ext(url.encodedPath());
        if(!type.startsWith("text/")&&(has(models.rules.optJSONArray("video"),ext)
                ||has(models.rules.optJSONArray("audio"),ext)||has(models.rules.optJSONArray("image"),ext)))return ext;
        return "";
    }
    private static class Fetch{File file;Page page;HttpUrl url;String html="";boolean playlist;}
    private Response openPage(HttpUrl start,boolean document,Progress p)throws Exception{
        try{return exchange(request(start).build(),false);}
        catch(IOException e){
            if(!document||cancelled||!PhonePermalinks.connectionFailure(e))throw e;
            HttpUrl fallback=PhonePermalinks.alternate(start);
            if(fallback==null||fallback.equals(start))throw e;
            finished();
            p.set(9,"正在尝试同一作品的另一个官方链接");
            return exchange(request(checked(fallback.toString())).build(),false);
        }
    }
    private Fetch fetch(HttpUrl start,File dir,String name,long max,boolean document,double expectedSeconds,Progress p)throws Exception{
        require(!cancelled,"已取消。");
        p.set(8,"正在读取公开链接");
        try(Response response=openPage(start,document,p)){
            HttpUrl url=response.request().url();
            ResponseBody body=response.body();
            if(response.code()==401||response.code()==403)throw new Failure("平台未授权访问此内容，请在原平台确认登录状态和下载权限。");
            if(response.code()==429)throw new Failure("平台暂时限制访问，请稍后重试。");
            if(response.code()==404||response.code()==410)throw new Failure("作品不存在或分享已过期，请重新复制链接。");
            require(response.isSuccessful()&&body!=null,"站点暂未提供可访问的文件，请确认作品公开且允许保存。");
            require(response.code()==200,"平台只返回了部分内容，未保存不完整的文件。");
            String type=response.header("Content-Type","").split(";")[0].toLowerCase(Locale.ROOT).trim();
            byte[] signature=response.peekBody(48).bytes();
            String ext=suffix(type,url,signature);Fetch result=new Fetch();result.url=url;
            if(document&&(type.contains("mpegurl")||new String(signature,StandardCharsets.UTF_8).trim().startsWith("#EXTM3U"))){
                result.playlist=true;result.page=new Page();return result;
            }
            if(ext.isEmpty()){
                require(document&&(!type.startsWith("application/")||type.contains("html")||type.equals("application/json")),"返回的不是可播放的媒体。");
                byte[] page=bounded(body.byteStream(),6<<20);
                result.html=new String(page,StandardCharsets.UTF_8);
                result.page=parse(url,result.html);
                result.page.isShare|=douyin(start);
                return result;
            }
            long size=body.contentLength();
            require(size<=max,"视频或图集超过 1 GB 处理上限。");
            require(dir.getUsableSpace()>Math.max(0,size)+67108864,"手机剩余存储不足。");
            File output=new File(dir,safe(name)+ext);
            boolean valid=false;
            try{
                try(InputStream input=body.byteStream();FileOutputStream out=new FileOutputStream(output)){
                    byte[] buf=new byte[131072];long bytes=0,last=0;
                    for(int n;(n=input.read(buf))!=-1;){
                        bytes+=n;require(bytes<=max,"视频或图集超过 1 GB 处理上限。");out.write(buf,0,n);
                        if(bytes>=last){
                            p.set(15+(size>0?(int)(70*bytes/size):0),"已读取 "+bytes/1048576+
                                    (size>0?" / "+(size+1048575)/1048576:"")+" MB");
                            last=bytes+1048576;
                        }
                    }
                    require(bytes>0&&(size<0||bytes==size),"媒体文件没有下载完整。");
                }
                if(has(models.rules.optJSONArray("image"),ext)){
                    BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
                    BitmapFactory.decodeFile(output.getPath(),opts);
                    require(opts.outWidth>0&&opts.outHeight>0,"图集文件无效。");
                }else{
                    if(name.startsWith("分享视频"))PhoneTransfers.verify(output,expectedSeconds,false);
                    else PhoneVideo.probe(output);
                }
                valid=true;result.file=output;return result;
            }finally{if(!valid)discard(output);}
        }finally{finished();}
    }
    Result approvedVideo(PhoneOnline choice,File folder,Progress p)throws Exception{
        cancelled=false;
        http.connectionPool().evictAll();
        p.set(8,"正在查询已确认的这条公开链接");
        JSONObject data=choice instanceof PhoneVideoJob?((PhoneVideoJob)choice).download(this,p):choice.resolve(this);
        p.set(12,"正在核对作品与视频来源");
        PhoneSources sources=new PhoneSources(models.app,this);
        PhoneTransfers transfers=new PhoneTransfers(this,sources,folder,p,HttpUrl.get("https://"+choice.mediaHost+"/"));
        transfers.restrictTo(choice);
        File file=transfers.first(data,false);
        require(file!=null,transfers.diagnostic.isEmpty()?"未能取得完整视频。":transfers.diagnostic);
        String desc=data.optString("description",data.optString("title",""));
        return new Result(choice.author+(desc.isEmpty()?"":"\n"+desc),
                obj("platform",choice.platform,"resolver",choice.service,
                    "mediaHost",choice.mediaHost,"note",choice.note())).add(file);
    }
    Result resolve(String task,String raw,File folder,Progress p)throws Exception{return resolve(task,raw,folder,p,"");}
    Result resolve(String task,String raw,File folder,Progress p,String terms)throws Exception{
        return resolve(task,raw,folder,p,terms,"");
    }
    Result resolve(String task,String raw,File folder,Progress p,String terms,String articleVideo)throws Exception{
        cancelled=false;
        // A previous job can leave an idle HTTP/2 connection on a lost Wi-Fi or
        // cellular network. Keep pooling across requests and segments within one job.
        http.connectionPool().evictAll();
        HttpUrl original=link(raw),start=mobilePage(original);boolean asText=task.equals("link_text");
        // Canonical public X permalink before making a request. Never switch
        // endpoints in response to a TLS failure or permission denial.
        if(!asText&&(original.host().equals("twitter.com")||original.host().equals("www.twitter.com"))){
            PhoneOnline post=PhoneOnline.alternative(original);
            if(post instanceof PhoneOnline.Twitter)start=original=checked(post.share);
        }
        PhoneSources sites=new PhoneSources(models.app,this);
        String platform=sites.site(start);
        Fetch initial;boolean pageFailed=false,foundMedia=false;
        boolean zvideo=sites.singleZvideo(start);
        try{
            if(zvideo){
                p.set(8,"正在核对知乎作品信息");
                initial=new Fetch();initial.url=start;initial.html=sites.zvideo(start);
            }else initial=fetch(start,folder,"提取素材",LIMIT,true,0,p);
        }
        catch(IOException e){
            if(cancelled)throw new Failure("已取消。");
            if(e instanceof UnknownHostException&&"仅支持公开站点。".equals(e.getMessage()))
                throw new Failure("该站点没有可用的公网地址，请检查网络或从相册导入。");
            String where=platform.isEmpty()?"来源站点":platform;
            if(e instanceof javax.net.ssl.SSLPeerUnverifiedException||e instanceof javax.net.ssl.SSLHandshakeException)
                throw new Failure(where+"未能建立安全连接，请检查手机时间和网络。");
            if(!asText&&PhonePermalinks.connectionFailure(e)){
                PhoneOnline option=PhoneOnline.downloadChoice(original);
                if(option!=null)throw option;
            }
            if(e instanceof InterruptedIOException)
                throw new Failure("连接"+where+"超时。请确认手机能打开原帖，再重新下载。");
            if(e instanceof java.net.SocketException||e instanceof UnknownHostException)
                throw new Failure("手机暂时连不上"+where+"。请检查手机网络，并确认能打开原帖。");
            if(e instanceof Failure&&(!e.getMessage().startsWith("站点暂未提供")||platform.isEmpty()||douyin(start)))throw e;
            if(platform.isEmpty()||douyin(start)||e instanceof UnknownHostException)
                throw new Failure("新分享链接需要手机联网。也可以从相册选择已保存的视频，离线处理。");
            initial=new Fetch();initial.url=start;pageFailed=true;
        }
        if(initial.url!=null&&!sites.site(initial.url).isEmpty())platform=sites.site(initial.url);
        if(initial.url==null)initial.url=start;
        if(!articleVideo.isEmpty())require(platform.equals("微信公众号")&&initial.file==null&&!initial.playlist&&!pageFailed
                &&articleVideo.matches("[A-Za-z0-9_-]{6,70}"),"无法核对之前选择的视频，请重新分享文章。");
        Page page=initial.page==null?new Page():initial.page;
        if(!original.equals(start)){
            require(start.pathSegments().get(2).equals(page.workId),"抖音手机分享页未返回指定作品，请确认原帖是否可以公开访问。");
        }
        if(page.expectedSeconds>7200.1)throw new Failure("这条作品超过两小时，未保存不完整的视频。");
        if(page.noDownload){
            require(asText&&!page.description.isEmpty(),"发布页面明确限制保存，请使用已获授权的本地文件。");
            return new Result(page.body(),obj("note","仅取得网页文字，原页面限制保存音视频。"));
        }
        List<File> files=new ArrayList<>();long left=LIMIT;
        if(initial.file!=null){files.add(initial.file);left-=initial.file.length();}
        boolean remotePost=!platform.isEmpty()&&!platform.equals("抖音")&&!platform.equals("SoundCloud");
        boolean played=initial.playlist,matchedNews=false;
        boolean channelsPage=platform.equals(PhoneChannels.LABEL)&&PhoneChannels.preview(initial.url)&&!pageFailed;
        if(initial.file==null&&(remotePost||played||(!page.isShare&&initial.html.contains("application/ld+json")))){
            PhoneTransfers transfers=new PhoneTransfers(this,sites,folder,p,initial.url);
            if(remotePost){
                page.isShare=true;
                page.images.clear();
                // The embedded player and thumbnail are not the post itself.
                if(platform.equals("YouTube")||platform.equals("小红书")||channelsPage)page.media.clear();
            }
            JSONObject data;
            if(played){
                data=obj("plans",new JSONArray().put(obj("kind","hls","url",initial.url.toString())));
            }else if(channelsPage){
                p.set(10,"正在核对腾讯公开预览和视频号原帖");
                data=PhoneChannels.lookup(this,original,initial.url,asText);
            }else{
                p.set(10,"正在读取"+(platform.isEmpty()?"视频":platform)+"作品信息");
                data=sites.describe(platform,initial.url,initial.html,asText,articleVideo);
            }
            String title=data.optString("title"),description=data.optString("description");
            if(!title.isEmpty())page.title=title;
            if(!description.isEmpty())page.description=description;
            for(int j=0;j<items(data,"images").length();j++)page.images.add(items(data,"images").optString(j));
            foundMedia=items(data,"plans").length()>0;
            File chosen=transfers.first(data,asText);
            if(chosen==null&&!articleVideo.isEmpty())throw new Failure(transfers.diagnostic.isEmpty()?
                    "未能下载指定的视频，未保存其他片段。":transfers.diagnostic);
            if(chosen==null&&remotePost&&page.images.isEmpty()&&!played&&!zvideo&&!channelsPage){
                HttpUrl from=sites.site(initial.url).isEmpty()?start:initial.url;
                if(platform.equals("微博")&&(from.host().startsWith("visitor.")||from.host().startsWith("passport.")))from=start;
                p.set(11,"正在核对"+platform+"公开下载格式");
                JSONObject details=sites.resolve(from,asText);
                if(!details.optString("title").isEmpty())page.title=details.optString("title");
                if(!details.optString("description").isEmpty())page.description=details.optString("description");
                foundMedia|=items(details,"plans").length()>0;
                chosen=transfers.first(details,asText);
                if(chosen==null&&platform.equals("西瓜视频")&&!foundMedia&&!pageFailed&&page.media.isEmpty()
                        &&transfers.diagnostic.isEmpty()&&!PhoneSources.xiguaItem(original).isEmpty()){
                    p.set(12,"正在核对西瓜与头条的作品编号、标题和时长");
                    JSONObject same=sites.matchingNews(original,initial.url,initial.html,asText);
                    if(items(same,"plans").length()>0){
                        foundMedia=true;
                        chosen=transfers.first(same,asText);
                        if(chosen!=null){matchedNews=true;page.title=same.optString("title");}
                    }
                }
            }
            if(chosen!=null){files.add(chosen);left-=chosen.length();page.media.clear();page.images.clear();}
            if(chosen==null&&!transfers.diagnostic.isEmpty())throw new Failure(transfers.diagnostic);
            if(played&&chosen==null)throw new Failure("无法取得完整的点播视频，请检查播放列表或从相册导入。");
        }
        int i=0;String error="";
        for(String url:page.media){
            if(++i>3||!files.isEmpty())break;
            p.set(13,"已找到作品，正在读取视频");
            try{
                File f=fetch(checked(url),folder,page.isShare?"分享视频":"提取视频",left,false,page.expectedSeconds,p).file;
                require(f!=null&&!has(models.rules.optJSONArray("image"),ext(f.getName())),"站点仅提供封面。");
                files.add(f);left-=f.length();
            }catch(IOException e){
                if(stopped())throw new Failure("已取消。");
                if(e instanceof Failure){
                    String reason=e.getMessage();
                    if(reason.contains("授权")||reason.contains("限制访问")||reason.contains("空间不足")||reason.contains("两小时"))throw e;
                    if(error.isEmpty()||reason.contains("1 GB")||reason.contains("部分视频"))error=reason;
                }else if(error.isEmpty())error="已找到作品，但手机未能读完视频。请检查网络后重试。";
            }
        }
        if(!asText&&(!page.isShare||page.media.isEmpty()||!page.images.isEmpty())){
            int at=0;
            for(String url:page.images){
                if(++at>12||left<1000)break;
                p.set(20,"正在读取图集 "+at+" / "+page.images.size());
                try{
                    File f=fetch(checked(url),folder,"图集"+at,left,false,0,p).file;
                    if(f!=null&&has(models.rules.optJSONArray("image"),ext(f.getName()))){files.add(f);left-=f.length();}
                }catch(IOException ignored){}
            }
        }
        if(page.isShare&&files.isEmpty()&&(!asText||!page.media.isEmpty()||pageFailed||foundMedia||page.description.isEmpty())){
            if(page.channelCard)throw new Failure("这篇公众号文章嵌入了视频号卡片，未提供可保存的原视频。请在微信中查看原帖。");
            throw new Failure(!error.isEmpty()?error:unavailable(platform,foundMedia));
        }
        if(asText&&!files.isEmpty()){
            File first=files.get(0);
            if(has(models.rules.optJSONArray("image"),ext(first.getName()))){
                try(PhoneImages images=new PhoneImages()){return images.picture(first,"ocr",obj(),folder,null,p);}
            }
            return speech.transcribe(first,folder,p,clip(terms,500)+" "+PhoneCaptions.tags(raw+"\n"+page.body()));
        }
        String text=page.body();
        require(!files.isEmpty()||!text.isEmpty(),"没有取得可公开下载的文件或正文，请使用相册导入。");
        JSONObject details=obj();
        if(!platform.isEmpty())details.put("platform",platform);
        if(matchedNews)details.put("note","已核对作品编号、标题和时长，文件来自今日头条上的同一作品。");
        if(files.isEmpty())details.put("note","仅取得网页文字，站点没有提供可直接下载的媒体。");
        else if(!asText&&page.images.size()>0&&files.size()<page.images.size())details.put("note","部分图集文件不可用，已保存成功读取的文件。");
        Result result=new Result(text.isEmpty()?"已提取 "+files.size()+" 个文件。":text,details);
        result.files.addAll(files);return result;
    }
    static String unavailable(String platform,boolean foundMedia){
        if(foundMedia)return "已找到视频，未能下载完整文件。请重新复制最新分享链接。";
        switch(platform){
            case "微信视频号":return "微信视频号分享页没有提供可保存的原视频。请打开原帖，查看作者是否已开放下载。";
            case "微信公众号":return "这篇公众号文章未提供可直接保存的视频。请打开原文，查看作者是否提供了下载链接。";
            case "西瓜视频":return "西瓜视频没有提供可保存的完整文件。请检查原帖和作者的下载设置。";
            case "YouTube":return "YouTube 未提供可直接保存的原视频。自己的作品可在 YouTube 工作室中保存到设备。";
            case "快手":return "快手没有返回这条作品的正片。请在快手单条视频中重新复制完整分享内容。";
            case "哔哩哔哩":return "B 站没有提供当前分集的完整视频，请确认分集和下载权限。";
            default:return (platform.isEmpty()?"平台":platform)+"未返回可保存的视频或图集。请检查链接，或把允许保存的视频从相册导入。";
        }
    }
}

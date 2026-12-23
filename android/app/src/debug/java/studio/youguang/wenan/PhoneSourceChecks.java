package studio.youguang.wenan;

import java.io.*;
import java.util.*;
import java.util.function.Consumer;
import java.nio.charset.StandardCharsets;
import org.json.*;
import okhttp3.HttpUrl;
import static studio.youguang.wenan.PhoneIO.*;

/** Instrumented tests, never packaged in production. Inputs are staged fixtures in private test storage. */
final class PhoneSourceChecks {
    private final File root;
    private final PhoneModels models;
    private final PhoneSources sources;
    private final PhonePublicTrace links;
    private final Consumer<String> log;
    PhoneSourceChecks(PhoneModels db,File qa,Consumer<String> logger)throws Exception{
        root=dir(new File(qa,"public"));models=db;log=logger;
        links=new PhonePublicTrace(models);
        sources=new PhoneSources(models.app,links);
    }
    private void save(String key,JSONObject result)throws Exception{
        try(FileOutputStream out=new FileOutputStream(new File(root,key+".json"))){out.write(utf(result.toString()));}
    }
    private void local()throws Exception{
        Set<String> names=new HashSet<>();
        for(int i=0;i<96;i++){
            String name=LocalFiles.albumName("分享视频.mp4");
            require(name.startsWith("分享视频-")&&name.endsWith(".mp4")&&names.add(name),"media name collision");
        }
        String longName=LocalFiles.albumName(String.join("",Collections.nCopies(26,"短视频文案"))+".jpg");
        require(utf(longName).length<240&&longName.endsWith(".jpg"),"album filename length");
        String post="https://www.douyin.com/video/1234567890123456789";
        String mobile="https://www.iesdouyin.com/share/video/1234567890123456789/";
        require(PhoneLinks.mobilePage(PhoneLinks.checked(post)).toString().equals(mobile),"mobile permalink");
        require(PhoneLinks.mobilePage(PhoneLinks.checked("https://www.douyin.com/?modal_id=1234567890123456789"))
                .toString().equals(mobile),"modal permalink");
        for(String suffix:new String[]{post+"?access=test",post.replace(".com/",".com.example.org/"),post+"/collection"}){
            HttpUrl other=PhoneLinks.checked(suffix);
            require(PhoneLinks.mobilePage(other).equals(other),"unrelated permalink rewritten");
        }
        require(PhoneLinks.parse(PhoneLinks.checked(mobile),"<video controlsList='noremotePlayback noDownload'></video>").noDownload,
                "explicit media restriction");
        require(PhoneLinks.parse(PhoneLinks.checked("https://mp.weixin.qq.com/s/article"),
                "<article id='js_content'><mp-common-videosnap></mp-common-videosnap></article>").channelCard,"card marker");
        java.net.InetAddress pub=java.net.InetAddress.getByName("1.1.1.1");
        List<java.net.InetAddress> excluded=new ArrayList<>();
        for(String address:new String[]{"127.0.0.1","0.0.0.0","10.0.2.2","172.16.0.1","192.168.0.1","198.18.1.2",
                "169.254.169.254","::1","fd12::2","fe80::2","64:ff9b::7f00:1","2001:db8::1","224.0.0.1"})
            excluded.add(java.net.InetAddress.getByName(address));
        boolean refused=false;
        try{PhoneLinks.publicAnswers(excluded);}catch(java.net.UnknownHostException e){refused=true;}
        require(refused,"non-public DNS answers");
        excluded.add(2,pub);
        require(PhoneLinks.publicAnswers(excluded).equals(Collections.singletonList(pub)),"mixed DNS answers");
        String example="https://example.org/";
        HttpUrl red=PhoneLinks.link("分享文本 《春天》 http://xhslink.com/o/Sample，复制打开【小红书】");
        require(red.toString().equals("https://xhslink.com/o/Sample")&&sources.site(red).equals("小红书"),"recognize XHS");
        require(sources.site(PhoneLinks.link("相机视频 https://xhslink.cn/o/Test。复制分享")).equals("小红书"),"recognize XHS cn");
        require(PhoneLinks.link("["+red+"]\u200b复制").equals(red),"copy from formatted message");
        require(PhoneLinks.link(red+"，"+red).equals(red),"identical entries");
        String speed=PhoneTransfers.transferStatus("下载",1048576,2097152,40960,5000000000L);
        require(speed.endsWith("8 KB/s · 约剩 3 分"),"estimate must ignore bytes from an earlier connection");
        require(!PhoneTransfers.transferStatus("下载",1048576,-1,1048576,10000000000L).contains("约剩"),"unknown length");
        require(!PhoneTransfers.transferStatus("下载",1048576,1048576,1048576,10000000000L).contains("约剩"),"finished");
        require(!PhoneTransfers.transferStatus("下载",1024,8192,1024,500000000L).contains("/s"),"first packet");
        require(PhoneTransfers.transferStatus("下载",1024,100000000,512,5000000000L).contains("当前网速较慢"),"no misleading ETA");
        for(String mixed:new String[]{red+" https://youtu.be/abcdefghijk",red+"https://youtu.be/abcdefghijk"}){
            boolean needsChoice=false;
            try{PhoneLinks.link(mixed);}catch(Failure e){needsChoice=e.getMessage().contains("多个网址");}
            require(needsChoice,"multiple pasted links require a choice");
        }
        require(sources.site(PhoneLinks.checked("https://youtube.com.example.org")).isEmpty(),"domain suffix");
        require(sources.site(PhoneLinks.checked("https://weixin.qq.com/sph/Example")).equals("微信视频号"),"channel short share");
        require(sources.site(PhoneLinks.checked("https://weixin.qq.com/")).isEmpty(),"unrelated weixin");
        require(sources.site(PhoneLinks.checked("https://mp.weixin.qq.com/s/Example")).equals("微信公众号"),"official article");
        PublicVisit guest=new PublicVisit();
        HttpUrl weibo=PhoneLinks.checked("https://weibo.com/example");
        okhttp3.Cookie sample=okhttp3.Cookie.parse(weibo,"qa=fixture; Path=/; Secure; HttpOnly");
        guest.saveFromResponse(weibo,Collections.singletonList(sample));
        require(guest.loadForRequest(weibo).size()==1,"guest flow");
        require(guest.loadForRequest(PhoneLinks.checked("https://weibo.com.example.org")).isEmpty(),"guest isolated");
        require(guest.loadForRequest(PhoneLinks.checked("https://weibo.cn/")).isEmpty(),"guest scoped");
        guest.clear();
        require(guest.loadForRequest(weibo).isEmpty(),"guest discarded");
        String service="https://ttwid.bytedance.com/ttwid/union/register/";
        byte[] form=utf(obj("service","www.toutiao.com","region","cn","aid",24,"needFid",false,"union",true).toString());
        require(PhoneSources.newsGuestRequest(true,service,"application/json",form),"public news visit");
        require(!PhoneSources.newsGuestRequest(false,service,"application/json",form)
                &&!PhoneSources.newsGuestRequest(true,service+"?other","application/json",form)
                &&!PhoneSources.newsGuestRequest(true,service,"application/json",utf("{\"user\":\"example\"}"))
                &&!PhoneSources.newsGuestRequest(true,service,"text/plain",form),"news visitor isolation");
        HttpUrl youtube=PhoneLinks.link("分享 https://youtu.be/ABCDEFG1234?si=test。");
        require(sources.site(youtube).equals("YouTube"),"recognize YouTube");
        require(!PhonePermalinks.connectionFailure(new javax.net.ssl.SSLHandshakeException("fixture"))&&
                !PhonePermalinks.connectionFailure(new Failure("fixture"))&&
                !PhonePermalinks.connectionFailure(new java.net.UnknownHostException("仅支持公开站点。"))&&
                PhonePermalinks.connectionFailure(new java.net.UnknownHostException("fixture")),"retry scope");
        for(String[] pair:new String[][]{
                {"www.youtube.com/shorts/ABCDEFG1234","m.youtube.com/watch?v=ABCDEFG1234"},
                {"m.youtube.com/watch?v=ABCDEFG1234","www.youtube.com/watch?v=ABCDEFG1234"},
                {"www.bilibili.com/video/BV1bK411W797?p=3","m.bilibili.com/video/BV1bK411W797?p=3"},
                {"www.instagram.com/p/abcde/","instagram.com/p/abcde/"},
                {"www.threads.net/@user/post/abcde","www.threads.com/@user/post/abcde"},
                {"www.tiktok.com/@user/video/123456789012345","m.tiktok.com/@user/video/123456789012345"},
                {"twitter.com/i/status/12345678","x.com/i/status/12345678"},
                {"www.twitch.tv/user/clip/abcde1234","clips.twitch.tv/abcde1234"},
                {"vimeo.com/1132937","player.vimeo.com/video/1132937"},
                {"dai.ly/x2iuewm","www.dailymotion.com/video/x2iuewm"},
                {"www.facebook.com/test/videos/123456789","m.facebook.com/test/videos/123456789"},
                {"www.pinterest.com/pin/123456789","pinterest.com/pin/123456789"},
                {"redd.it/abcde","www.reddit.com/comments/abcde/"},
                {"m.ixigua.com/video/12345678901234567","www.ixigua.com/12345678901234567"},
                {"www.toutiao.com/video/12345678901234567/","m.toutiao.com/video/12345678901234567/"}}){
            HttpUrl primary=PhoneLinks.checked("https://"+pair[0]);
            HttpUrl next=PhonePermalinks.alternate(primary);
            require(next!=null&&next.toString().equals("https://"+pair[1])
                    &&!sources.site(primary).isEmpty()&&sources.site(primary).equals(sources.site(next)),"same post "+primary.host());
        }
        for(String link:new String[]{"youtu.be/ABCDEFG1234?auth=example","www.youtube.com/watch?v=ABCDEFG1234&v=ABCDEFG1234",
                "www.youtube.com/watch?v=ABCDEFG1234&list=playlist","youtu.be/ABCDEFG1234#secret","www.youtube.com.evil.invalid/watch?v=ABCDEFG1234",
                "vimeo.com/123456789/hide","www.bilibili.com/video/BV1bK411W797?p=0","www.tiktok.com/@user/",
                "x.com/i/status/12345678?access=private","mp.weixin.qq.com/s/example","weixin.qq.com/sph/AA12345678",
                "www.ixigua.com/12345678901234567?permission=example"}){
            require(PhonePermalinks.alternate(PhoneLinks.checked("https://"+link))==null,"no unsafe alternate");
        }
        String app="window.__INITIAL_STATE__={\"extra\":undefined,\"note\":{\"noteDetailMap\":{\"a\":{\"note\":{\"type\":\"video\",\"title\":\"夏天\",\"video\":{\"media\":{\"stream\":{\"h264\":[{\"masterUrl\":\"https://example.org/main.mp4\",\"height\":720}]}}}}}}}}";
        JSONObject res=sources.describe("小红书",red,app,false);
        require(res.getJSONArray("plans").getJSONObject(0).getString("url").equals(example+"main.mp4"),"XHS primary");
        boolean denied=false;
        try{sources.describe("小红书",red,app.replace("\"title\":","\"allowDownload\":false,\"title\":"),false);}catch(Failure e){denied=true;}
        require(denied,"download disabled");
        String player="var ytInitialPlayerResponse = {\"playabilityStatus\":{\"status\":\"OK\"},\"videoDetails\":{\"videoId\":\"ABCDEFG1234\"},\"streamingData\":{\"adaptiveFormats\":[{\"mimeType\":\"video/mp4\",\"url\":\"https://example.org/v.mp4\"},{\"mimeType\":\"audio/mp4\",\"url\":\"https://example.org/a.m4a\"}]}};";
        JSONObject plan=sources.describe("YouTube",youtube,player,false).getJSONArray("plans").getJSONObject(0);
        require(plan.getString("audio").equals(example+"a.m4a")&&plan.getString("kind").equals("pair"),"pair");
        JSONObject audio=sources.describe("YouTube",youtube,player,true).getJSONArray("plans").getJSONObject(0);
        require(audio.getString("kind").equals("audio"),"audio");
        String list="#EXTM3U\n#EXTINF:1.8,\nfirst.ts\n#EXTINF:0.6,\nnext.ts\n#EXT-X-ENDLIST\n";
        JSONObject h=sources.manifest(PhoneLinks.checked(example+"demo/stream.m3u8"),list);
        require(h.getJSONArray("segments").getString(1).equals(example+"demo/next.ts")&&h.optDouble("duration")==2.4,"segments");
        denied=false;
        try{sources.manifest(red,"#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"x\"\n#EXTINF:2,\nv.ts\n#EXT-X-ENDLIST");}catch(Failure e){denied=true;}
        require(denied,"protected");
        JSONObject meta=sources.resolve(PhoneLinks.checked("https://www.youtube.com/watch?v=BAD"),false);
        log.accept("embedded adapter "+meta.optString("unavailable","loaded"));
        JSONObject checked=obj("xhs",true,"disabled",true,"pair",true,"audio",true,"segments",true,"protected",true,"suffix",true,"reader",true,"rejectedIPs",excluded.size()-1,"mixed",true);
        checked.put("albumNames",names.size()).put("douyinPermalink",true).put("noDownload",true).put("cardDetected",true);
        checked.put("transfer",new PhonePublicFixture(models,root).verify(red,app,youtube,player));
        checked.put("onlineFixtures",PhoneOnlineChecks.run());
        checked.put("downloadFixtures",PhoneDownloadChecks.run(root));
        File clip=new File(models.app.getFilesDir(),"samples/sample.mp4");
        if(clip.isFile()){
            File[] before=clip.getParentFile().listFiles((dir,name)->name.startsWith("media-probe-"));
            PhoneVideo.Info regular=PhoneVideo.probe(clip);
            JSONObject separate=PhoneVideo.probeFile(clip);
            File[] after=clip.getParentFile().listFiles((dir,name)->name.startsWith("media-probe-"));
            require(regular.video&&regular.audio&&separate.getJSONArray("streams").length()>=2&&
                    Math.abs(regular.seconds-separate.getJSONObject("format").getDouble("duration"))<.001
                    &&before!=null&&after!=null&&before.length==after.length,"isolated probe");
            checked.put("isolatedProbe",true);
        }
        File av1=new File(models.app.getFilesDir(),"samples/test-av1.mp4");
        if(av1.isFile()){
            PhoneVideo.Info v=PhoneTransfers.verify(av1,3,true);
            require("av1".equals(v.codec)&&v.width==480&&v.height==270&&v.audio&&
                    Math.abs(v.seconds-3)<.1,"AV1 test clip");
            checked.put("nativeAv1",true);
        }
        save("local",checked);
        log.accept(checked.toString());
    }
    void run(String keys)throws Exception{
        if(keys.isEmpty()||keys.equals("local")){local();return;}
        JSONObject list;
        try(InputStream data=new FileInputStream(new File(models.app.getFilesDir(),"samples/public.json"))){
            list=new JSONObject(new String(bounded(data,65536),StandardCharsets.UTF_8));
        }
        for(String key:keys.split(",")){
            require(key.matches("[0-9a-z_]{1,35}"),"keys");
            String url=list.getString(key);
            links.start();
            if(key.startsWith("info_")){
                JSONObject row=obj("case",key,"ok",false);
                HttpUrl u=PhoneLinks.link(url);
                try{
                    int all=0,local=0;
                    for(java.net.InetAddress address:okhttp3.Dns.SYSTEM.lookup(u.host())){
                        all++;
                        try{PhoneLinks.checked("https://"+(address instanceof java.net.Inet6Address?"["+address.getHostAddress()+"]":address.getHostAddress())+"/");}
                        catch(Exception ex){local++;}
                    }
                    row.put("dns",all).put("nonpublic",local);
                    try(okhttp3.Response resp=links.exchange(links.request(u).build(),true)){
                        row.put("code",resp.code()).put("docType",resp.header("Content-Type"));
                        if(resp.isSuccessful()&&resp.body()!=null&&resp.header("Content-Type","").contains("html")){
                            String html=new String(bounded(resp.body().byteStream(),6<<20),StandardCharsets.UTF_8);
                            JSONObject e=sources.describe(sources.site(u),resp.request().url(),html,false);
                            row.put("html",html.length()).put("plans",items(e,"plans").length());
                            if(items(e,"plans").length()>0){
                                String media=items(e,"plans").getJSONObject(0).getString("url");
                                try(okhttp3.Response video=links.exchange(links.request(PhoneLinks.checked(media)).build(),true)){
                                    row.put("mediaStatus",video.code());
                                }
                            }
                        }
                    }
                    row.put("ok",true);
                }catch(Exception ex){
                    row.put("problem",ex.getClass().getSimpleName()).put("denied",String.valueOf(ex.getMessage()).contains("公开站点"));
                }
                try{
                    JSONObject data=sources.resolve(u,false);
                    row.put("library",data.optString("unavailable","")).put("streamCount",items(data,"plans").length());
                }catch(Exception ex){row.put("library",ex.getClass().getSimpleName());}
                log.accept(row.toString());save(key,row.put("steps",links.steps));continue;
            }
            File output=dir(new File(root,key));
            long started=System.nanoTime();
            JSONObject report=obj("case",key,"ok",false,"platform",sources.site(PhoneLinks.link(url)));
            try{
                int[] last={-10};
                Result res=links.resolve("link_media","分享作品 "+url+" 复制链接。",output,(pct,msg)->{
                    if(pct-last[0]>=20||pct<last[0]-15){log.accept(key+" · "+msg);last[0]=pct;}
                });
                require(!res.files.isEmpty(),"no output");
                File video=res.files.get(0);
                PhoneVideo.Info v=PhoneTransfers.verify(video,0,false);
                report.put("size",video.length()).put("duration",v.seconds).put("audio",v.audio).put("video",v.video)
                      .put("codec",v.codec).put("width",v.width).put("height",v.height).put("sha256",hash(video,"SHA-256"));
                report.put("ok",true);
            }catch(Exception|LinkageError ex){
                report.put("failure",ex instanceof Failure?ex.getMessage():ex.getClass().getSimpleName());
                if(!(ex instanceof Failure))android.util.Log.e("WenanSourceTests",ex.getClass().getSimpleName()+" "+Arrays.toString(ex.getStackTrace()).substring(0,Math.min(360,Arrays.toString(ex.getStackTrace()).length())));
            }
            report.put("elapsed",Math.round((System.nanoTime()-started)*1.e-8)/10.);
            log.accept(report.toString());save(key,report.put("steps",links.steps));
        }
    }
}

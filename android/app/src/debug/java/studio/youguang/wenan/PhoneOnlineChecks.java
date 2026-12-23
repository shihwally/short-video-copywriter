package studio.youguang.wenan;

import okhttp3.HttpUrl;
import org.json.JSONArray;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** Offline tests only. No URLs from a real account and no public download credit. */
final class PhoneOnlineChecks {
    private interface Call {void run()throws Exception;}
    private static void refused(Call code)throws Exception{
        try{code.run();}catch(PhoneOnline e){throw new AssertionError("Unexpected offer");}
        catch(Failure expected){return;}
        throw new AssertionError("Expected rejection");
    }
    static JSONObject run()throws Exception{
        HttpUrl original=HttpUrl.get("https://weixin.qq.com/sph/Abcde123");
        HttpUrl preview=HttpUrl.get("https://channels.weixin.qq.com/finder-preview/pages/sph?id=Abcde123");
        String cdn="https://finder.video.qq.com/";
        JSONObject feed=obj("description","测试","createtime",1800000000,"coverUrl",cdn+"img");
        JSONObject data=obj("feedInfo",feed,"authorInfo",obj("nickname","测试发布者"),"errMsg",obj("type",0));
        JSONObject response=obj("errCode",0,"data",data);
        PhoneChannels.Choice chosen;
        try{PhoneChannels.interpret(original,preview,response,false);throw new AssertionError("missing choice");}
        catch(PhoneChannels.Choice e){chosen=e;}
        final PhoneChannels.Choice choice=chosen;
        require(choice.share.equals(original.toString())&&choice.current()&&!choice.toAlbum,"canonical short link");
        require(items(PhoneChannels.interpret(original,preview,response,true),"plans").length()==0,"text only");
        JSONObject row=obj("media_type",4,"author","测试发布者","created_at",1800000000,"description","测试",
                "cover_url",cdn+"img","h264_url",cdn+"video","h265_url",cdn+"high");
        JSONObject result=obj("ok",true,"data",row);
        require(items(choice.verified(result),"plans").length()==2,"two public formats");
        for(String key:new String[]{"author","description","created_at","cover_url","media_type","h264_url","h265_url"}){
            Object old=row.get(key);row.put(key,"https://example.org/replacement");refused(()->choice.verified(result));row.put(key,old);
        }
        refused(()->PhoneChannels.interpret(original,preview.newBuilder().setQueryParameter("id","zyx1234").build(),response,false));
        refused(()->PhoneChannels.interpret(original.newBuilder().addQueryParameter("extra","test").build(),preview,response,false));
        refused(()->PhoneChannels.interpret(original,preview.newBuilder().addQueryParameter("id","other").build(),response,false));
        data.put("errMsg",obj("type",4));refused(()->PhoneChannels.interpret(original,preview,response,false));
        data.put("errMsg",obj("type",0));
        feed.put("h264VideoInfo",obj("videoUrl",cdn+"video"));
        require(items(PhoneChannels.interpret(original,preview,response,false),"plans").length()==1,"native preview");
        for(String flag:new String[]{"isLive","isPaid","hasDRM","isEncrypted","noDownload","isPreview","isPrivate","requireLogin"}){
            feed.put(flag,true);refused(()->PhoneChannels.interpret(original,preview,response,false));feed.remove(flag);
        }
        feed.put("permissions",obj("allowDownload",false));refused(()->PhoneChannels.interpret(original,preview,response,false));
        for(String file:new String[]{"http://finder.video.qq.com/clip",cdn+"clip#bad","https://finder.video.qq.com.other.org/video",
                "https://account@finder.video.qq.com/video","https://127.0.0.1/video","https://finder.video.qq.com:1234/source"}){
            row.put("h264_url",file);refused(()->choice.verified(result));
        }
        String fb="https://www.facebook.com/Example.Page/videos/12345678901234/";
        PhoneOnline.Facebook choiceFb=(PhoneOnline.Facebook)PhoneOnline.alternative(HttpUrl.get(fb));
        require(choiceFb!=null&&choiceFb.share.equals(fb)&&choiceFb.author.equals("@Example.Page"),"facebook canonical");
        for(String address:new String[]{fb+"?id=other",fb.replace("www.facebook.com","www.facebook.com.example.org"),
                fb.replace("/videos/","/groups/"),fb+"extra/",fb.replace("Example.Page","Example..Page"),fb+"#test"})
            require(PhoneOnline.alternative(HttpUrl.get(address))==null,"reject ambiguous Facebook post");
        String mediaFile="https://d.rapidcdn.app/v2?token=sample&dl=1";
        require(items(choiceFb.parse(obj("status",true,"HD",mediaFile)),"plans").length()==1,"Facebook video");
        require(items(choiceFb.parse(obj("status",true,"Normal_video",mediaFile)),"plans").length()==1,"SD only");
        refused(()->choiceFb.parse(obj("status",false,"HD",mediaFile)));
        refused(()->choiceFb.parse(obj("status",true,"HD",mediaFile,"noDownload",true)));
        for(String address:new String[]{mediaFile+"&dl=1",mediaFile.replace("v2","other"),mediaFile.replace("sample",""),
                mediaFile.replace("rapidcdn.app","rapidcdn.app.example.org"),mediaFile.replace("dl=1","x=y")})
            refused(()->choiceFb.parse(obj("status",true,"HD",address)));
        String fbName="attachment; filename=facebook_12345678901234_hd.mp4";
        choiceFb.checkAttachment("application/octet-stream",fbName);
        choiceFb.checkAttachment("video/mp4",fbName.replace("_hd","_sd"));
        refused(()->choiceFb.checkAttachment("text/html",fbName));
        for(String attachment:new String[]{"",fbName+"; filename=other",fbName.replace("1234","12345"),
                fbName.replace("facebook","../facebook"),fbName.replace("mp4","jpg")})
            refused(()->choiceFb.checkAttachment("video/mp4",attachment));
        String pin="https://www.pinterest.com/pin/1234567890123/",ig="https://www.instagram.com/reel/FakeMediaCode/";
        for(String clean:new String[]{pin,ig,"https://www.threads.com/@sample/post/AbCd12345",
                "https://clips.twitch.tv/ExampleClip","https://www.twitch.tv/sample/clip/ExampleClip",
                "https://www.tiktok.com/@sample/video/1234567890123456789"}){
            PhoneOnline offer=PhoneOnline.alternative(HttpUrl.get(clean+"?utm_source=share&utm_medium=social"));
            require(offer instanceof PhonePublicFiles&&offer.share.equals(clean)&&offer.service.equals(offer.mediaHost),"canonical public post");
            for(String suffix:new String[]{"?private=1","?utm_source=url%3D123","?utm_source=a&utm_source=b","?utm_source=123&auth=abc","#private"})
                require(PhoneOnline.alternative(HttpUrl.get(clean+suffix))==null,"block session URL");
        }
        PhonePublicFiles video=(PhonePublicFiles)PhoneOnline.alternative(HttpUrl.get(pin));
        String home="https://"+PhonePublicFiles.HOST+"/api/download";
        okhttp3.Request get=new okhttp3.Request.Builder().url(home).tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE).build();
        require(PhoneLinks.retryPublicGet(get,502,"",0)&&!PhoneLinks.retryPublicGet(get,502,"",1)
                &&!PhoneLinks.retryPublicGet(get,503,"10",0)&&!PhoneLinks.retryPublicGet(get.newBuilder().head().build(),502,"",0)
                &&!PhoneLinks.retryPublicGet(new okhttp3.Request.Builder().url(home).build(),502,"",0),"bounded retry");
        for(int status:new int[]{200,206,301,401,403,404,410,429})
            require(!PhoneLinks.retryPublicGet(get,status,"",0),"do not retry denial");
        String videoLink=HttpUrl.get(home).newBuilder().addQueryParameter("url",pin).addQueryParameter("raw","1")
                .addQueryParameter("type","video").addQueryParameter("filename","file.mp4").build().toString();
        JSONObject single=obj("platform","pinterest","url",pin,"kind","video","type","video",
                "videoAudioMode","muxed","mediaActions",obj("video","direct-download"),"downloadVideoUrl",videoLink);
        JSONObject event=obj("success",true,"data",single);
        require(items(video.parse(event),"plans").getJSONObject(0).optString("kind").equals("full"),"public direct file");
        single.put("duration",14900);
        JSONObject ms=video.parse(event);
        require(Math.abs(video.expectedSeconds(ms,14.9)-14.9)<.01,"Pinterest milliseconds");
        refused(()->video.expectedSeconds(ms,7.1));
        single.put("duration",6000);
        JSONObject shortMs=video.parse(event);
        require(video.expectedSeconds(shortMs,6)==6&&video.expectedSeconds(shortMs,6000)==6000,"ambiguous unit");
        single.put("duration",14);
        require(video.expectedSeconds(video.parse(event),14.9)==14,"Pinterest seconds");
        single.put("duration",7_200_001);refused(()->video.parse(event));single.remove("duration");
        for(String unsafe:new String[]{videoLink+"&type=audio",videoLink.replace("1234567890123","9999999999999"),
                videoLink.replace("file.mp4","..%2Ffile.mp4"),videoLink.replace(PhonePublicFiles.HOST,"example.org"),
                videoLink.replace("api/download","other"),videoLink.replace("raw=1","raw=0")}){
            single.put("downloadVideoUrl",unsafe);refused(()->video.parse(event));
        }
        single.put("downloadVideoUrl",videoLink);
        single.put("permissions",obj("canSave",false));refused(()->video.parse(event));single.remove("permissions");
        single.put("mediaActions",obj("video","hide"));refused(()->video.parse(event));
        video.checkStream(HttpUrl.get(videoLink),"video/mp4","");
        refused(()->video.checkStream(HttpUrl.get(videoLink),"text/html",""));
        refused(()->video.checkStream(HttpUrl.get(videoLink),"audio/mp4",""));
        PhonePublicFiles reel=(PhonePublicFiles)PhoneOnline.alternative(HttpUrl.get(ig+"?igsh=publicshare"));
        require(reel.share.equals(ig),"strip IG referral");
        String ref=HttpUrl.get(videoLink).newBuilder().setQueryParameter("url",ig)
                .addQueryParameter("snapshotToken","sample").addQueryParameter("snapshotProvider","test").build().toString();
        String audio=ref.replace("type=video","type=audio");
        JSONObject tracks=obj("platform","instagram","url",ig,"kind","video","type","video","videoAudioMode","separate",
                "mediaActions",obj("video","merge-then-download","audio","direct-download"),"downloadVideoUrl",ref,
                "downloadAudioUrl",audio,"upstreamSnapshotToken","sample","upstreamSnapshotProvider","test");
        JSONObject pairEvent=obj("success",true,"data",tracks);
        JSONObject pairing=items(reel.parse(pairEvent),"plans").getJSONObject(0);
        require(pairing.optString("kind").equals("pair")&&audio.equals(pairing.optString("audio")),"matching audio file");
        reel.checkStream(HttpUrl.get(audio),"audio/mp4","");
        for(String bad:new String[]{ref,audio.replace("sample","other"),audio.replace("FakeMediaCode","incorrect"),
                audio.replace("snapshotProvider=test","extra=test"),audio+"&url=other"}){
            tracks.put("downloadAudioUrl",bad);refused(()->reel.parse(pairEvent));
        }
        String watch="https://www.youtube.com/watch?v=ExamplePost",shortUrl="https://youtu.be/ExamplePost";
        PhoneVideoLists list=(PhoneVideoLists)PhoneOnline.alternative(HttpUrl.get(watch+"&si=referral&t=3"));
        require(list.share.equals(watch)&&list.mediaHost.equals("googlevideo.com"),"exact single video");
        require(PhoneOnline.alternative(HttpUrl.get(shortUrl+"?si=referral")).share.equals(shortUrl),"youtu.be short clean");
        for(String url:new String[]{watch+"&v=AnotherPost",watch+"&list=test",watch+"#test",shortUrl+"?private=yes",
                "https://youtu.be.example.org/ExamplePost",shortUrl+"/other","https://www.youtube.com/channel/ExamplePost"})
            require(PhoneOnline.alternative(HttpUrl.get(url))==null,"no session, playlist, channel, or offsite");
        String manifest="https://manifest.googlevideo.com/api/manifest/test/sample.m3u8";
        JSONObject movie=obj("platform","youtube","url",watch,"duration",30,"kind","video","type","video","videoAudioMode","muxed",
                "mediaActions",obj("video","browser-hls-download"),"downloadVideoUrl",manifest,"originDownloadVideoUrl",manifest);
        JSONObject playlist=obj("success",true,"data",movie);
        require(items(list.parse(playlist),"plans").getJSONObject(0).optString("kind").equals("hls"),"public playlist");
        list.checkTarget(HttpUrl.get(manifest));
        list.checkTarget(HttpUrl.get("https://media-test.googlevideo.com/videoplayback/part"));
        for(String bad:new String[]{"https://example.org/videoplayback/part","https://manifest.googlevideo.com/other",
                "http://test.googlevideo.com/videoplayback","https://media.googlevideo.com.example.org/videoplayback"})
            refused(()->list.checkTarget(HttpUrl.get(bad)));
        for(String key:new String[]{"isPaid","isPrivate","requireLogin","isLive","noDownload","hasDRM"}){
            movie.put(key,true);refused(()->list.parse(playlist));movie.remove(key);
        }
        movie.put("url",shortUrl);refused(()->list.parse(playlist));movie.put("url",watch);
        movie.put("downloadVideoUrl",manifest+"x");refused(()->list.parse(playlist));movie.put("downloadVideoUrl",manifest);
        movie.put("mediaActions",obj("video","hide"));refused(()->list.parse(playlist));
        require(PhoneOnline.alternative(HttpUrl.get("https://player.vimeo.com/video/1234567")).share.equals("https://vimeo.com/1234567"),"Vimeo original");
        require(PhoneOnline.alternative(HttpUrl.get("https://vimeo.com/1234567/unknown"))==null,"no private Vimeo URL");
        require(PhoneOnline.alternative(HttpUrl.get("https://www.dailymotion.com/video/example123")) instanceof PhonePublicFiles,"Dailymotion video");
        String path="example/comments/acb123/";
        String post="https://www.reddit.com/r/"+path, x="https://x.com/NASA/status/123456789012345678";
        for(String address:new String[]{post+"?auth=anything",x+"?share=123",x+"/likes",post.replace("reddit.com","reddit.com.example.org"),x+"#id","http://x.com/NASA/status/123456789012345678"})
            require(PhoneOnline.alternative(HttpUrl.get(address))==null,"unapproved public link");
        PhoneOnline.Reddit reddit=(PhoneOnline.Reddit)PhoneOnline.alternative(HttpUrl.get(post));
        String html="<meta property='og:url' content='https://dl-reddit.com/r/"+path+"'>"+
                "<meta property='og:site_name' content='https://v.redd.it/abcde123'>"+
                "<meta property='og:type' content='video.other'><meta property='og:video:type' content='video/mp4'>"+
                "<meta property='og:video' content='https://dl-reddit.com/v/"+path+"'>";
        require(items(reddit.parse(html),"plans").length()==1,"reddit media");
        redditAudio(reddit,html);
        String withId=html.replace("dl-reddit.com/v/"+path,"dl-reddit.com/v/"+path+"?m=abcde123&amp;s=best");
        require(items(reddit.parse(withId),"plans").getJSONObject(0).getString("url").endsWith("?m=abcde123&s=best"),"media id");
        refused(()->reddit.parse(withId.replace("m=abcde123","m=other123")));
        refused(()->reddit.parse(withId.replace("s=best","s=best&amp;m=abcde123")));
        refused(()->reddit.parse(withId.replace("s=best","s=bad")));
        String root=withId.replace("m=abcde123","m=__ROOT_MEDIA");
        require(items(reddit.parse(root),"plans").getJSONObject(0).getString("url").endsWith("?m=__ROOT_MEDIA&s=best"),"root media");
        refused(()->reddit.parse(root.replace("acb123","cba456")));
        refused(()->reddit.parse(root.replace("__ROOT_MEDIA","__OTHER_FILE")));
        refused(()->reddit.parse(html.replace("acb123","cba456")));
        refused(()->reddit.parse(html.replace("dl-reddit.com/v","example.org/v")));
        refused(()->reddit.parse(html+"<video controlsList='nodownload'></video>"));
        PhoneOnline.Twitter twitter=(PhoneOnline.Twitter)PhoneOnline.alternative(HttpUrl.get(x));
        JSONObject tweet=obj("id","123456789012345678","author",obj("protected",false,"screen_name","NASA"),
                "possibly_sensitive",false,"media",obj("videos",new JSONArray().put(obj("duration",11,"url","https://video.twimg.com/file.mp4"))));
        JSONObject api=obj("code",200,"status",tweet);
        require(items(twitter.parse(api),"plans").length()==1,"twitter media");
        part(tweet,"author").put("protected",true);refused(()->twitter.parse(api));
        part(tweet,"author").put("protected",false);tweet.put("id","555");refused(()->twitter.parse(api));
        return obj("publicPreview",true,"originMatch",true,"noRestrictedFallback",true,"noSessionURLs",true,
                "redditPost",true,"redditAudio",true,"crosspostRefused",true,"xPost",true,"untrustedHostRefused",true,
                "facebookPost",true,"facebookAttachment",true,"publicVideo",true,"matchedTracks",true,"stripReferral",true,
                "playlistOrigin",true,"vimeoPost",true,"dailymotionPost",true,"durationUnits",true,"boundedRetry",true);
    }
    private static void redditAudio(PhoneOnline.Reddit reddit,String page)throws Exception{
        String audio="https://v.redd.it/abcde123/DASH_audio.mp4";
        String ordered="<script>data=[{mime:\"audio/mp4\",type:\"audio_only\",href:\""+audio+"\"}]</script>";
        String reversed="<script>data=[{mime:\"video/mp4\",type:\"video_only\",href:\""+audio+
                "\",dimension:{width:0,height:0}},{mime:\"audio/mp4\",type:\"audio_only\",href:\"https://v.redd.it/abcde123/DASH_360.mp4\"}]</script>";
        for(String offered:new String[]{ordered,ordered.replace("/","\\/").replace("<\\/script>","</script>").replace("audio\\/mp4","audio/mp4"),reversed}){
            JSONObject plan=items(reddit.parse(page+offered),"plans").getJSONObject(0);
            require(audio.equals(plan.getString("optionalAudio")),"matched root audio");
            reddit.checkTarget(HttpUrl.get(audio));
            reddit.checkTarget(HttpUrl.get(plan.getString("url")));
            refused(()->reddit.checkTarget(HttpUrl.get(audio+"?test=1")));
            refused(()->reddit.checkTarget(HttpUrl.get(audio.replace("abcde123","abcde124"))));
            refused(()->reddit.checkTarget(HttpUrl.get(plan.getString("url")+"?test=1")));
        }
        for(String mismatch:new String[]{ordered.replace("abcde123","abcde124"),ordered.replace("redd.it","redd.it.example.org"),
                ordered.replace(".mp4",".mp4?other=file"),ordered.replace("audio_only","video_only"),
                ordered.replace("DASH_audio","DASH_480"),ordered.replace("<script>","<script src='example.js'>"),""}){
            require(!items(reddit.parse(page+mismatch),"plans").getJSONObject(0).has("optionalAudio"),"unexpected reddit sound");
            refused(()->reddit.checkTarget(HttpUrl.get(audio)));
        }
        PhoneVideo.Info picture=new PhoneVideo.Info(),sound=new PhoneVideo.Info();
        picture.video=true;picture.videoSeconds=42.1;sound.audio=true;sound.seconds=42.32;
        PhoneTransfers.verifyTracks(picture,sound,true);
        sound.video=true;refused(()->PhoneTransfers.verifyTracks(picture,sound,true));
        sound.video=false;sound.seconds=55;refused(()->PhoneTransfers.verifyTracks(picture,sound,true));
        sound.seconds=42.1;sound.audio=false;refused(()->PhoneTransfers.verifyTracks(picture,sound,true));
    }
}

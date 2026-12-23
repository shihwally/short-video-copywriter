package studio.youguang.wenan;

import java.io.*;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import javax.net.ssl.SSLException;
import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** No network. These isolated fixtures cannot create an album record. */
final class PhoneDownloadChecks {
    private static final String UUID="12345678-1234-1234-1234-123456789012";
    private static final String FILE="https://"+PhoneVideoJob.HOST+"/api/download/"+UUID+"/file?token=example";
    private interface Action{void run()throws Exception;}
    private int denied;
    private void reject(Action a)throws Exception{
        try{a.run();}catch(Failure e){denied++;return;}
        throw new AssertionError("accepted invalid download fixture "+(denied+1));
    }
    private PhoneOnline provider(String url)throws Exception{
        PhoneOnline choice=PhoneOnline.downloadChoice(HttpUrl.get(url));
        require(choice!=null&&choice.select(choice.summary())==choice,"selection");
        if(choice.other!=null)require(choice.select(choice.other.summary())==choice.other,"secondary selection");
        reject(()->choice.select(choice.summary().put("service","untrusted.example")));
        reject(()->choice.select(choice.summary().put("share",url+"?extra")));
        reject(()->choice.select(choice.summary().put("verifyWith","untrusted.example")));
        return choice;
    }
    private void jobs()throws Exception{
        PhoneVideoJob job=(PhoneVideoJob)provider("https://youtu.be/ExamplePost");
        require(job.share.equals("https://youtu.be/ExamplePost")&&job.other instanceof PhoneVideoLists,"youtube permalink");
        for(String pref:new String[]{"480p","720p","1080p"})
            require(job.select(job.summary().put("quality",pref))==job,"quality");
        reject(()->job.select(job.summary().put("quality","not-a-format")));
        require(provider("https://m.youtube.com/watch?v=ExamplePost&si=example").share
                .equals("https://www.youtube.com/watch?v=ExamplePost"),"mobile YouTube");
        require(provider("https://www.youtube.com/shorts/ExamplePost?si=example").share
                .equals("https://www.youtube.com/shorts/ExamplePost"),"shorts");
        require(provider("https://www.youtube.com/embed/ExamplePost").share
                .equals("https://www.youtube.com/watch?v=ExamplePost"),"embed");
        require(provider("https://www.tiktok.com/@sample/video/1234567890123456789") instanceof PhoneVideoJob,"tiktok");
        require(provider("https://www.pinterest.com/pin/123456789012345678/").other instanceof PhoneVideoJob,"pinterest");
        for(String bad:new String[]{"http://youtu.be/ExamplePost","https://youtu.be/ExamplePost#part",
                "https://youtu.be/ExamplePost?token=random","https://youtu.be.other.example/ExamplePost"})
            require(PhoneOnline.downloadChoice(HttpUrl.get(bad))==null,"URL leakage");
        JSONObject info=obj("id","ExamplePost","title","Test Video","durationSeconds",37,"duration","0:37",
                "formats",new JSONArray().put(obj("hasVideo",true)).put(obj("hasAudio",true)));
        JSONObject created=obj("downloadId",UUID,"title","Test Video");
        JSONObject done=obj("id",UUID,"status","completed","progress",100,"title","Test Video [ExamplePost]",
                "format","mp4","fileAvailable",true,"fileName","example.mp4","sizeBytes",123456,
                "mediaType","video","duration","0:37","downloadUrl",FILE);
        reject(()->PhoneVideoJob.record(obj("success",false,"data",info)));
        reject(()->job.created(created));
        reject(()->job.info(new JSONObject(info.toString()).put("id","WrongPost")));
        for(String flag:new String[]{"ageRestricted","isPrivate","private","loginRequired","protected","isPaid","hasDRM"})
            reject(()->job.info(new JSONObject(info.toString()).put(flag,true)));
        reject(()->job.info(new JSONObject(info.toString()).put("isPublic",false)));
        reject(()->job.info(new JSONObject(info.toString()).put("downloadAllowed",false)));
        reject(()->job.info(new JSONObject(info.toString()).put("rights",obj("canDownload",false))));
        reject(()->job.info(new JSONObject(info.toString()).put("durationSeconds",0)));
        reject(()->job.info(new JSONObject(info.toString()).put("formats",
                new JSONArray().put(obj("hasVideo",true)).put(obj("hasAudio",true,"hasDrm",true)))));
        job.info(PhoneVideoJob.record(obj("success",true,"data",info)));
        reject(()->job.created(new JSONObject(created.toString()).put("title","Other title")));
        job.created(created);
        reject(()->job.created(created));
        require(job.status(obj("id",UUID,"status","queued"))==null,"pending");
        reject(()->job.checkTarget(HttpUrl.get(FILE)));
        for(String key:new String[]{"title","duration","status","id","format","fileAvailable","fileName","sizeBytes","progress","mediaType"})
            reject(()->job.status(new JSONObject(done.toString()).put(key,"wrong")));
        for(String link:new String[]{FILE.replace(UUID,UUID.replace('1','2')),FILE.replace("https:","http:"),
                FILE.replace(PhoneVideoJob.HOST,"wrong.example"),FILE+"&extra=1",FILE+"#fragment",FILE.split("\\?")[0]})
            reject(()->job.status(new JSONObject(done.toString()).put("downloadUrl",link)));
        JSONObject result=job.status(done);
        require(result.getDouble("seconds")==37&&items(result,"plans").length()==1,"confirmed result");
        job.checkTarget(HttpUrl.get(FILE));job.checkSize(123456);
        reject(()->job.checkTarget(HttpUrl.get(FILE+"2")));
        reject(()->job.checkSize(123455));
        reject(()->job.checkAttachment("text/html",""));
        require(!job.summary().toString().contains(UUID)&&!job.summary().toString().contains("token"),"private URL");
        PhoneOnline reel=provider("https://www.instagram.com/reel/SampleReel/");
        PhoneVideoJob candidate=(PhoneVideoJob)reel.other;
        reject(()->candidate.select(candidate.summary().put("quality","720p")));
        JSONObject noDuration=new JSONObject(info.toString()).put("id","SampleReel").put("durationSeconds",0)
                .put("duration","0:00").put("uploader","fixture");
        reject(()->candidate.info(noDuration));
        String thumb="https://example.org/item.jpg";
        candidate.info(noDuration.put("thumbnail",thumb));
        candidate.created(created);
        JSONObject finalVideo=new JSONObject(done.toString()).put("duration","0:00");
        reject(()->candidate.status(finalVideo));
        reject(()->candidate.status(finalVideo.put("thumbnail",thumb+"2")));
        candidate.status(finalVideo.put("thumbnail",thumb));
        PhoneVideo.Info unknown=new PhoneVideo.Info();
        unknown.video=unknown.audio=true;
        reject(()->candidate.verifyTracks(unknown));
        unknown.seconds=unknown.videoSeconds=31;unknown.audioSeconds=11;
        reject(()->candidate.verifyTracks(unknown));
        unknown.audioSeconds=31.08;candidate.verifyTracks(unknown);
    }
    private static JSONObject supplied(String platform,String link,String author)throws Exception{
        HttpUrl file=HttpUrl.get("https://"+PhonePostFiles.HOST+"/api/video").newBuilder()
                .addQueryParameter("url",link).build();
        JSONObject data=obj("title","Test Movie (720p)","platform",platform,"author",author,"duration",37,
                "directVideoUrl",link,"directIsAttachment",true,"sizeBytes",1024,"isPhotoCarousel",false);
        return obj("success",true,"metadata",data,"downloadUrl",file.encodedPath()+"?"+file.encodedQuery());
    }
    private void posts()throws Exception{
        PhonePostFiles tweet=(PhonePostFiles)provider("https://x.com/NASA/status/123456789012345678");
        String x="https://video.twimg.com/ext_tw_video/example/test.mp4";
        JSONObject known=obj("title","Test Movie","seconds",37,"plans",new JSONArray().put(obj("url",x)));
        reject(()->tweet.select(obj("service",tweet.service,"share",tweet.share)));
        reject(()->tweet.parse(known,supplied("twitter",x+"2.mp4","Example")));
        JSONObject packet=supplied("twitter",x,"Example");
        reject(()->tweet.parse(known,new JSONObject(packet.toString()).put("downloadUrl","https://example.com/media")));
        reject(()->tweet.parse(known,new JSONObject(packet.toString()).put("protected",true)));
        tweet.parse(known,packet);
        tweet.checkTarget(HttpUrl.get("https://"+PhonePostFiles.HOST+packet.getString("downloadUrl")));
        reject(()->tweet.checkTarget(HttpUrl.get(x)));
        reject(()->tweet.checkSize(1023));
        tweet.checkSize(1024);
        PhonePostFiles post=(PhonePostFiles)provider("https://www.reddit.com/r/example/comments/acb123/");
        String media="https://packaged-media.redd.it/testing123/video.mp4";
        JSONObject reddit=supplied("reddit",media,"r/example");
        reject(()->post.parse(known,reddit));
        ((PhoneOnline.Reddit)post.other).rootMedia="testing123";
        reject(()->post.parse(known,supplied("reddit",media.replace("testing123","testing321"),"r/example")));
        reject(()->post.parse(known,supplied("reddit",media,"r/somethingelse")));
        post.parse(known,reddit);
        PhonePostFiles daily=(PhonePostFiles)provider("https://www.dailymotion.com/video/example123");
        String d="https://cobaltapi.cjs.nz/tunnel?id=example";
        reject(()->daily.parse(obj("title","Incorrect title","seconds",37),supplied("dailymotion",d,"Example")));
        daily.parse(known,supplied("dailymotion",d,"Example"));
        daily.checkSize(1100);
        PhoneVideo.Info good=new PhoneVideo.Info();
        good.video=good.audio=true;good.videoSeconds=36.92;good.audioSeconds=37.04;
        daily.verifyTimeline(good,37);
        good.audioSeconds=13;reject(()->daily.verifyTimeline(good,37));
        good.audioSeconds=37;good.videoSeconds=30;reject(()->daily.verifyTimeline(good,37));
        good.videoSeconds=38.5;reject(()->daily.verifyTimeline(good,37));
        reject(()->daily.checkSize(0));
    }
    private static Response response(Request q,int total,int start,String tag){
        Response.Builder r=new Response.Builder().request(q).protocol(Protocol.HTTP_1_1)
                .code(start==0?200:206).message("test").header("Content-Type","video/mp4")
                .header("Accept-Ranges","bytes")
                .body(ResponseBody.create(new byte[total-start],MediaType.get("video/mp4")));
        if(tag!=null)r.header("ETag",tag);
        if(start>0)r.header("Content-Range","bytes "+start+"-"+(total-1)+"/"+total);
        return r.build();
    }
    private void vimeo()throws Exception{
        String url="https://vimeo.com/123456789";
        PhoneVimeo v=(PhoneVimeo)provider(url);
        require(v.other instanceof PhonePublicFiles&&v.author.equals("Vimeo · 123456789"),"Vimeo selection");
        require(PhoneOnline.downloadChoice(HttpUrl.get(url+"/secret"))==null,"private paths");
        JSONObject input=obj("platform","Vimeo","title","Example - test","duration",180.0,"uploader","Example author",
                "thumbnail","https://i.vimeocdn.com/video/123.jpg","formats",arr(obj("ext","mp4","height",720)));
        for(String name:new String[]{"is_live","private","loginRequired","hasDrm","isDRM","protected"})
            reject(()->v.parse(new JSONObject(input.toString()).put(name,true)));
        reject(()->v.parse(new JSONObject(input.toString()).put("downloadAllowed",false)));
        reject(()->v.parse(new JSONObject(input.toString()).put("video_id","123456780")));
        reject(()->v.parse(new JSONObject(input.toString()).put("url",url+"0")));
        reject(()->v.parse(new JSONObject(input.toString()).put("uploader","Unknown")));
        reject(()->v.parse(new JSONObject(input.toString()).put("duration",0)));
        reject(()->v.parse(new JSONObject(input.toString()).put("thumbnail","https://cdn.example/a.jpg")));
        reject(()->v.parse(new JSONObject(input.toString()).put("formats",arr(obj("ext","mp4","height",720,"hasDrm",true)))));
        reject(()->v.parse(new JSONObject(input.toString()).put("formats",arr(obj("ext","m4a","height",720)))));
        reject(()->v.parse(new JSONObject(input.toString()).put("platform","Other")));
        JSONObject plan=v.parse(input);
        HttpUrl target=HttpUrl.get(plan.getJSONArray("plans").getJSONObject(0).getString("url"));
        v.checkTarget(target);
        require(url.equals(target.queryParameter("url"))&&target.host().equals(PhoneVimeo.HOST)
                &&target.encodedPath().equals("/api/download")&&target.querySize()==3,"fixed target");
        reject(()->v.checkTarget(target.newBuilder().setQueryParameter("url",url+"0").build()));
        reject(()->v.checkTarget(target.newBuilder().host("other.example").build()));
        reject(()->v.checkTarget(target.newBuilder().addQueryParameter("next","video").build()));
        String attachment="attachment; filename=\"Example_-_test.mp4\"";
        v.checkAttachment("application/octet-stream",attachment);
        v.checkAttachment("video/mp4","attachment; filename=Example_-_test.mp4");
        reject(()->v.checkAttachment("text/html",attachment));
        reject(()->v.checkAttachment("video/mp4","attachment; filename=\"Different_Title.mp4\""));
        reject(()->v.checkAttachment("video/mp4","attachment; filename=\"Example_-_test.mp4.zip\""));
        PhoneVideo.Info media=new PhoneVideo.Info();
        media.video=true;media.audio=true;media.videoSeconds=media.audioSeconds=media.seconds=179.94;
        v.checkTracks(media);
        media.audioSeconds=9;reject(()->v.checkTracks(media));
        media.audioSeconds=180;media.videoSeconds=8;reject(()->v.checkTracks(media));
    }
    private void recovery(File root)throws Exception{
        Request q=new Request.Builder().url(FILE).tag(PhoneLinks.Strict.class,PhoneLinks.Strict.INSTANCE).build();
        require(PhoneLinks.retryPublicGet(q,502,"",0)&&PhoneLinks.retryPublicGet(q,504,"",0),"transient");
        for(int status:new int[]{200,206,301,400,401,403,404,410,429,451,500})
            require(!PhoneLinks.retryPublicGet(q,status,"",0),"no retry");
        require(!PhoneLinks.retryPublicGet(q,503,"15",0)&&!PhoneLinks.retryPublicGet(q,502,"",1)
                &&!PhoneRecovery.eligible(q.newBuilder().post(RequestBody.create("{}",MediaType.get("application/json"))).build())
                &&!PhoneRecovery.eligible(new Request.Builder().url(FILE).build()),"retry boundary");
        require(PhoneRecovery.interrupted(new SocketTimeoutException())&&PhoneRecovery.interrupted(new EOFException())
                &&!PhoneRecovery.interrupted(new SSLException("test"))&&!PhoneRecovery.interrupted(new Failure("test")),"drop boundary");
        int total=131072,n=86016;
        String tag="\"opaque\"";
        PhoneRecovery.FileState strong=new PhoneRecovery.FileState();
        require(strong.start(response(q,total,0,tag),0)==0&&strong.prepare(n)&&!strong.prepare(n),"one strong retry");
        Request.Builder builder=q.newBuilder();strong.request(builder);
        require(tag.equals(builder.build().header("If-Range"))&&("bytes="+n+"-").equals(builder.build().header("Range")),"If-Range");
        reject(()->strong.start(response(q,total,n,"\"changed\""),n));
        reject(()->strong.start(response(q,total,n+1,tag),n));
        reject(()->strong.start(response(q,total,n,tag).newBuilder().header("Content-Type","text/html").build(),n));
        reject(()->strong.start(response(q,total,n,tag).newBuilder().addHeader("Content-Range","bytes 0-1/5").build(),n));
        require(strong.start(response(q,total,n,tag),n)==n,"strong resume");
        for(String weak:new String[]{null,"W/"+tag}){
            PhoneRecovery.FileState reset=new PhoneRecovery.FileState();
            reset.start(response(q,total,0,weak),0);
            require(reset.prepare(n)&&reset.offset()==0,"restart weak");
            reject(()->reset.start(response(q,total,n,weak),n));
            require(reset.start(response(q,total,0,weak),n)==0,"full response restarts");
        }
        byte[] payload=new byte[total];
        new java.util.Random(42).nextBytes(payload);
        File tmp=File.createTempFile("overlap-",".part",root);
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(payload,0,n);}
            PhoneRecovery.FileState fixed=new PhoneRecovery.FileState(total);
            reject(()->fixed.start(response(q,total-4,0,null),0));
            fixed.start(response(q,total,0,null),0);
            require(fixed.prepare(n)&&fixed.offset()==n-65536,"overlap offset");
            int offset=(int)fixed.offset();
            Request.Builder resume=q.newBuilder();fixed.request(resume);
            require(("bytes="+offset+"-").equals(resume.build().header("Range"))
                    &&resume.build().header("If-Range")==null,"overlap request");
            reject(()->fixed.start(response(q,total-1,offset,null),n));
            require(fixed.start(response(q,total,offset,null),n)==n,"overlap resume");
            byte[] part=Arrays.copyOfRange(payload,offset,total);
            part[65535]^=1;
            reject(()->fixed.confirm(tmp,new ByteArrayInputStream(part)));
            part[65535]^=1;
            ByteArrayInputStream in=new ByteArrayInputStream(part);
            require(fixed.confirm(tmp,in)==65536&&in.available()==total-n,"overlap read");
            try(FileOutputStream out=new FileOutputStream(tmp,true)){out.write(part,65536,part.length-65536);}
            byte[] saved=new byte[total];
            try(DataInputStream f=new DataInputStream(new FileInputStream(tmp))){f.readFully(saved);}
            require(tmp.length()==total&&Arrays.equals(payload,saved),"resumed file exact");
        }finally{if(!tmp.delete())throw new IOException("fixture cleanup");}
    }
    private void youtubeFile()throws Exception{
        PhoneOnline menu=provider("https://www.youtube.com/shorts/ExamplePost");
        PhoneYouTubeFile hd=menu.hd;
        require(hd!=null&&menu.summary().getJSONObject("hd").getString("service").equals(PhoneYouTubeFile.HOST)
                &&menu.other instanceof PhoneVideoLists,"retained YouTube choices");
        require(PhoneOnline.downloadChoice(HttpUrl.get("https://www.tiktok.com/@sample/video/1234567890123456789")).hd==null,
                "no HD cross-platform mapping");
        require(menu.select(hd.summary().put("omegaNotice",true))==hd,"HD consent");
        reject(()->menu.select(hd.summary()));
        reject(()->menu.select(hd.summary().put("omegaNotice",false)));
        reject(()->menu.select(hd.summary().put("omegaNotice",true).put("quality","1080p")));
        reject(()->menu.select(menu.summary().put("omegaNotice",true)));
        reject(()->menu.select(hd.summary().put("omegaNotice",true).put("share","https://youtu.be/WrongSource")));
        String title="Sample Clip 42",thumb="https://i.ytimg.com/vi/ExamplePost/hqdefault.jpg";
        String path="/api/media/example-test-only";
        JSONObject format=obj("type","video","ext","mp4","quality","1080","height",1080,"id","omega-1080p",
                "filesize",10000000L,"downloadUrl",path);
        JSONObject video=obj("id","0","mediaType","video","title",title,"thumbnail",thumb,"duration",38,
                "formats",new JSONArray().put(format));
        JSONObject response=obj("title",title,"thumbnail",thumb,"duration",38,"uploader","Public Sample",
                "provider","omegatech","platform","youtube","mediaType","video","items",new JSONArray().put(video));
        for(String key:new String[]{"isPrivate","isRestricted","encrypted","hasDRM","noDownload","loginRequired",
                "ageLimit","requiresLogin","live","blocked","isPaid","has_drm"}){
            reject(()->hd.parse(new JSONObject(response.toString()).put(key,true)));
        }
        reject(()->hd.parse(new JSONObject(response.toString()).put("videoId","WrongSource")));
        reject(()->hd.parse(new JSONObject(response.toString()).put("thumbnail","https://i.ytimg.com/vi/WrongSource/hqdefault.jpg")));
        reject(()->hd.parse(new JSONObject(response.toString()).put("thumbnail","https://other.invalid/vi/ExamplePost/cover.jpg")));
        reject(()->hd.parse(new JSONObject(response.toString()).put("items",new JSONArray().put(video).put(video))));
        reject(()->hd.parse(new JSONObject(response.toString()).put("provider","unknown")));
        reject(()->hd.parse(new JSONObject(response.toString()).put("title","Other Sample")));
        reject(()->hd.parse(new JSONObject(response.toString()).put("duration",7)));
        reject(()->hd.parse(new JSONObject(response.toString()).put("originalUrl","https://youtu.be/WrongSource")));
        video.put("permissions",obj("allowDownload",false));reject(()->hd.parse(response));video.remove("permissions");
        format.put("filesize",1500000000L);reject(()->hd.parse(response));format.put("filesize",10000000L);
        format.put("type","audio");reject(()->hd.parse(response));format.put("type","video");
        format.put("canDownload",false);reject(()->hd.parse(response));format.remove("canDownload");
        for(String bad:new String[]{"//other.example/file.mp4","https://other.example/file.mp4",path+"?",path+"#v",
                "/api/media/small","/api/media/../wrong","/api/download/example-test-only"}){
            format.put("downloadUrl",bad);reject(()->hd.parse(response));
        }
        format.put("downloadUrl",path);
        hd.parse(response);
        String file="https://"+PhoneYouTubeFile.HOST+path;
        hd.checkTarget(HttpUrl.get(file));
        reject(()->hd.checkTarget(HttpUrl.get(file+"other")));
        reject(()->hd.checkTarget(HttpUrl.get(file.replace(PhoneYouTubeFile.HOST,"wrong.example"))));
        hd.checkAttachment("video/mp4","attachment; filename=\"Sample Clip 42.mp4\"");
        reject(()->hd.checkAttachment("video/mp4","attachment; filename=\"Wrong Video.mp4\""));
        reject(()->hd.checkAttachment("text/html","attachment; filename=\"Sample Clip 42.mp4\""));
        hd.checkSize(10006326L);
        reject(()->hd.checkSize(-1));reject(()->hd.checkSize(900000));
        PhoneVideo.Info clip=new PhoneVideo.Info();clip.audio=true;clip.video=true;clip.width=1080;clip.height=1920;
        clip.audioSeconds=38.099;clip.seconds=38.099;clip.videoSeconds=38;hd.checkTracks(clip);
        clip.audioSeconds=3;reject(()->hd.checkTracks(clip));clip.audioSeconds=38;
        clip.videoSeconds=19;reject(()->hd.checkTracks(clip));
        clip.videoSeconds=38;clip.audio=false;reject(()->hd.checkTracks(clip));
    }
    static JSONObject run(File root)throws Exception{
        PhoneDownloadChecks checks=new PhoneDownloadChecks();
        checks.jobs();checks.youtubeFile();checks.posts();checks.vimeo();checks.recovery(root);
        return obj("jobIdentity",true,"hdSource",true,"originalPost",true,"vimeoAttachment",true,"streamEnd",true,"immutableOverlap",true,
                "strongRange",true,"denied",checks.denied);
    }
}

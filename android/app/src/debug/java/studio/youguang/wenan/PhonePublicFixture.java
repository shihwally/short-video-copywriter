package studio.youguang.wenan;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import okhttp3.*;
import org.json.JSONObject;
import static studio.youguang.wenan.PhoneIO.*;

/** Simulate public document responses only. Real page readers, file IO, FFmpeg and checks run offline. */
final class PhonePublicFixture extends PhoneLinks {
    private final Map<String,byte[]> replies=new HashMap<>();
    private final Map<String,String> types=new HashMap<>();
    private final File root,clip;
    private int requests;
    private HttpUrl outage;
    private boolean rejected;
    PhonePublicFixture(PhoneModels models,File parent)throws Exception{
        super(models,new PhoneSpeech(models));
        root=dir(new File(parent,"controlled"));
        clip=new File(models.app.getFilesDir(),"samples/sample.mp4");
        require(clip.isFile()&&clip.length()>12000&&clip.length()<8*1024*1024,"stage sample.mp4");
    }
    @Override Response exchange(Request request,boolean metadata)throws IOException{
        String key=request.url().toString();
        if(request.url().equals(outage)){
            requests++;
            if(!rejected)throw new java.net.SocketTimeoutException("fixture timeout");
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(403).message("Not authorized").body(ResponseBody.create(new byte[0],null)).build();
        }
        byte[] array=replies.get(key);
        if(array==null)throw new AssertionError("unexpected request in offline test");
        requests++;
        String type=types.get(key);
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type",type)
                .body(ResponseBody.create(array,MediaType.get(type))).build();
    }
    private void reply(String address,String type,byte[] data){
        replies.put(address,data);types.put(address,type);
    }
    private byte[] track(boolean audio)throws Exception{
        File f=new File(root,audio?"sound.m4a":"picture.mp4");
        List<String> args=PhoneVideo.src(clip);
        Collections.addAll(args,"-map",audio?"0:a:0":"0:v:0","-c","copy",f.getAbsolutePath());
        PhoneVideo.run(args);
        byte[] data=Files.readAllBytes(f.toPath());discard(f);
        return data;
    }
    private File roundtrip(String key,HttpUrl link,String html,String platform)throws Exception{
        reply(link.toString(),"text/html",utf(html));
        File folder=dir(new File(root,key));
        Result result=resolve("link_media","分享给你「样片」"+link+"，复制后打开",folder,(pct,note)->{});
        require(result.files.size()==1&&result.details.optString("platform").equals(platform),"unexpected output");
        File f=result.files.get(0);
        PhoneVideo.Info info=PhoneTransfers.verify(f,PhoneVideo.probe(clip).seconds,true);
        require(info.height==PhoneVideo.probe(clip).height,"size changed");
        List<String> a=PhoneVideo.src(f);
        Collections.addAll(a,"-xerror","-map","0:v:0","-map","0:a:0","-f","null","-");
        PhoneVideo.run(a);
        require(folder.listFiles()!=null&&folder.listFiles().length==1,"stray file");
        return f;
    }
    JSONObject verify(HttpUrl red,String app,HttpUrl youtube,String player)throws Exception{
        String cdn="https://example.org/";
        reply(cdn+"main.mp4","video/mp4",Files.readAllBytes(clip.toPath()));
        reply(cdn+"v.mp4","video/mp4",track(false));
        reply(cdn+"a.m4a","audio/mp4",track(true));
        File x=roundtrip("red",red,app,"小红书");
        require(hash(x,"SHA-256").equals(hash(clip,"SHA-256")),"byte mismatch");
        File y=roundtrip("youtube",youtube,player,"YouTube");
        require(requests==5,"missing fixture requests");
        boolean denied=false,truncated=false;
        try{roundtrip("forbidden",red,app.replace("\"title\":","\"allowDownload\":false,\"title\":"),"小红书");}
        catch(Failure e){denied=true;}
        require(denied&&requests==6,"explicit restrictions should stop on page");
        try{PhoneTransfers.verify(x,PhoneVideo.probe(clip).seconds+60,true);}
        catch(Failure e){truncated=e.getMessage().contains("部分视频");}
        require(truncated,"incorrect duration accepted");
        String url="https://www.iesdouyin.com/share/video/1234567890123456789/";
        String html="window._ROUTER_DATA={\"loaderData\":{\"share\":{\"videoInfoRes\":{\"item_list\":["+
                "{\"aweme_id\":\"1234567890123456789\",\"video\":{\"play_addr\":{\"url_list\":[\""+cdn+"main.mp4\"]}}}]}}}}";
        reply(url,"text/html",utf(html));
        HttpUrl post=PhoneLinks.checked("https://www.douyin.com/video/1234567890123456789");
        File douyin=roundtrip("permalink",post,"","抖音");
        require(hash(douyin,"SHA-256").equals(hash(clip,"SHA-256")),"wrong video");
        for(String invalid:new String[]{html.replace("1234567890123456789","2345678901234567890"),
                html.replace("\"video\":","\"status\":{\"allow_download\":false},\"video\":"),
                html.replace("\"video\":{","\"video\":{\"duration\":35999000,")}){
            int before=requests;
            reply(url,"text/html",utf(invalid));
            boolean refused=false;
            try{roundtrip("invalid",post,"","抖音");}catch(Failure e){refused=true;}
            require(refused&&requests==before+1,"mismatch, restriction and duration must stop before media");
        }
        outage=youtube;
        HttpUrl second=PhonePermalinks.alternate(youtube);
        require(second!=null&&second.toString().equals("https://www.youtube.com/watch?v=ABCDEFG1234"),"video identity");
        reply(second.toString(),"text/html",utf(player));
        int before=requests;
        File retry=roundtrip("alternate",youtube,"","YouTube");
        require(requests-before==4&&retry.isFile(),"one alternative only");
        rejected=true;before=requests;
        boolean auth=false;
        try{roundtrip("restricted-alt",youtube,"","YouTube");}catch(Failure e){auth=e.getMessage().contains("授权");}
        require(auth&&requests-before==1,"no fallback after refusal");
        return obj("offline",true,"alternateOnTimeout",true,"stopOn403",true,
                "redBytes",x.length(),"youtubeBytes",y.length(),"redSameHash",true,
                "readBothToEnd",true,"splitMerged",true,"rejectTruncated",true,"honorRestriction",true,
                "seconds",PhoneVideo.probe(y).seconds);
    }
}

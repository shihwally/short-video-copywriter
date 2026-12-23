package studio.youguang.wenan;

import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import okhttp3.HttpUrl;

/** A second official address for one public post, only on connection failure.
 * Never move session/query parameters between sites, or retry HTTP/permission/TLS errors. */
final class PhonePermalinks {
    private PhonePermalinks(){}
    static boolean connectionFailure(IOException error){
        return error instanceof SocketException || error instanceof SocketTimeoutException ||
                (error instanceof UnknownHostException&&!"仅支持公开站点。".equals(error.getMessage()));
    }
    static HttpUrl alternate(HttpUrl from){
        if(!from.isHttps()||from.port()!=443||!from.username().isEmpty()||!from.password().isEmpty()||
                from.fragment()!=null)return null;
        String host=from.host(),path=from.encodedPath();
        List<String> parts=from.pathSegments();
        if(Arrays.asList("www.youtube.com","m.youtube.com","youtube.com","youtu.be","www.youtube-nocookie.com").contains(host)){
            String id;
            boolean watch=path.equals("/watch")&&!host.equals("youtu.be")&&!host.endsWith("-nocookie.com");
            if(watch)id=from.queryParameter("v");
            else if(host.equals("youtu.be")&&path.matches("/[a-zA-Z0-9_-]{11}/?"))id=parts.get(0);
            else if(!host.equals("youtu.be")&&path.matches("/(shorts|embed|live)/[a-zA-Z0-9_-]{11}/?"))id=parts.get(1);
            else return null;
            if(id==null||!id.matches("[a-zA-Z0-9_-]{11}"))return null;
            for(String key:from.queryParameterNames()){
                if(from.queryParameterValues(key).size()!=1)return null;
                if(key.equals("v")&&watch)continue;
                if(!Arrays.asList("si","t","feature","start").contains(key))return null;
            }
            String alt=host.equals("www.youtube.com")?"m.youtube.com":"www.youtube.com";
            return HttpUrl.parse("https://"+alt+"/watch?v="+id);
        }
        if(host.equals("www.bilibili.com")||host.equals("m.bilibili.com")){
            if(!path.matches("/video/(BV[0-9A-Za-z]{10}|av[0-9]{1,20})/?"))return null;
            if(from.query()!=null&&(!from.encodedQuery().matches("p=[1-9][0-9]{0,3}")))return null;
            return from.newBuilder().host(host.startsWith("m.")?"www.bilibili.com":"m.bilibili.com").build();
        }
        if(from.query()!=null)return null;
        if(host.equals("dai.ly")&&path.matches("/[a-zA-Z0-9]{4,16}/?"))
            return HttpUrl.parse("https://www.dailymotion.com/video/"+parts.get(0));
        if(host.equals("www.dailymotion.com")&&path.matches("/video/[a-zA-Z0-9]{4,16}/?"))
            return HttpUrl.parse("https://dai.ly/"+parts.get(1));
        if(host.equals("player.vimeo.com")&&path.matches("/video/[1-9][0-9]{1,15}/?"))
            return HttpUrl.parse("https://vimeo.com/"+parts.get(1));
        if(host.equals("vimeo.com")&&path.matches("/[1-9][0-9]{1,15}/?"))
            return HttpUrl.parse("https://player.vimeo.com/video/"+parts.get(0));
        if(host.equals("www.twitch.tv")&&path.matches("/[a-zA-Z0-9_]{1,40}/clip/[a-zA-Z0-9_-]{6,128}/?"))
            return HttpUrl.parse("https://clips.twitch.tv/"+parts.get(2));
        if(host.equals("redd.it")&&path.matches("/[a-zA-Z0-9]{4,16}/?"))
            return HttpUrl.parse("https://www.reddit.com/comments/"+parts.get(0)+"/");
        if(host.equals("www.reddit.com")&&path.matches("/(?:r/\\w{1,40}/)?comments/[a-zA-Z0-9]{4,16}/?"))
            return from.newBuilder().host("old.reddit.com").build();
        if((host.equals("m.ixigua.com")||host.equals("www.ixigua.com"))&&!PhoneSources.xiguaItem(from).isEmpty())
            return HttpUrl.parse((host.startsWith("m.")?"https://www.ixigua.com/":"https://m.ixigua.com/video/")+
                    PhoneSources.xiguaItem(from));
        for(String[] option:new String[][]{
                {"www.instagram.com","instagram.com","/(?:p|reel|tv)/[a-zA-Z0-9_-]{5,32}/?"},
                {"www.threads.com","www.threads.net","/@[.a-zA-Z0-9_-]{1,40}/post/[a-zA-Z0-9_-]{5,32}/?"},
                {"www.facebook.com","m.facebook.com","/(?:[a-zA-Z0-9._-]{1,100}/videos|reel)/[0-9]{5,24}/?"},
                {"x.com","twitter.com","/\\w{1,30}/status/[0-9]{5,24}/?"},
                {"www.pinterest.com","pinterest.com","/pin/[0-9]{5,24}/?"},
                {"www.tiktok.com","m.tiktok.com","/@[.a-zA-Z0-9_-]{1,40}/video/[0-9]{12,24}/?"},
                {"www.toutiao.com","m.toutiao.com","/video/[0-9]{15,22}/?"}}){
            if((host.equals(option[0])||host.equals(option[1]))&&path.matches(option[2]))
                return from.newBuilder().host(host.equals(option[0])?option[1]:option[0]).build();
        }
        return null;
    }
}

package studio.youguang.wenan;

import java.util.*;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

/** Per-item guest state for a public Weibo visitor redirect. Never touches a WebView or disk. */
final class PublicVisit implements CookieJar {
    private final ArrayList<Cookie> values=new ArrayList<>();
    private static boolean accepted(String host){
        return host.equals("weibo.com")||host.endsWith(".weibo.com")||host.equals("weibo.cn")||host.endsWith(".weibo.cn");
    }
    @Override public synchronized void saveFromResponse(HttpUrl u,List<Cookie> next){
        if(!u.isHttps()||!accepted(u.host()))return;
        for(Cookie c:next){
            if(!accepted(c.domain())||c.name().length()>128||c.value().length()>4096)continue;
            values.removeIf(x->x.name().equals(c.name())&&x.domain().equals(c.domain())&&x.path().equals(c.path()));
            if(values.size()<32&&c.expiresAt()>System.currentTimeMillis())values.add(c);
        }
    }
    @Override public synchronized List<Cookie> loadForRequest(HttpUrl u){
        if(!u.isHttps()||!accepted(u.host()))return Collections.emptyList();
        ArrayList<Cookie> result=new ArrayList<>();
        for(Cookie c:values)if(c.expiresAt()>System.currentTimeMillis()&&c.matches(u))result.add(c);
        return result;
    }
    synchronized void clear(){values.clear();}
}

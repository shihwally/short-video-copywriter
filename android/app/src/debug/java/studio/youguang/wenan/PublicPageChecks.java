package studio.youguang.wenan;

import android.annotation.SuppressLint;
import android.app.Instrumentation;
import android.net.Uri;
import android.os.Build;
import android.webkit.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.json.*;
import static studio.youguang.wenan.PhoneIO.*;

/**
 * QA-only: render a public landing page as a guest and count visible media/download controls.
 * No WebView from the studio is used. No account information, URLs, response data or scripts
 * are collected. There is no native interface, playback, login or automatic click.
 */
final class PublicPageChecks {
    private final Instrumentation test;
    private final PhoneModels models;
    private final File root;
    private final Set<String> staticHosts = new HashSet<>(Arrays.asList(
        "haokan.baidu.com","bdstatic.com","baidu.com","qq.com","gtimg.cn","gtimg.com","qpic.cn","weixin.qq.com","wechat.com","wechatpay.cn",
        "weibo.com","weibo.cn","sinaimg.cn","sina.com.cn","sinaimg.com","weibocdn.com",
        "toutiao.com","ixigua.com","byteimg.com","pstatp.com","bytedance.com","bytetos.com",
        "douyin.com","iesdouyin.com","toutiaostatic.com","ixiguavideo.com","bytecdn.cn","snssdk.com",
        "ks-cdn.com","kwimgs.com","kspkg.com","kuaishou.com","chenzhongtech.com","gifshow.com",
        "xiaohongshu.com","xhslink.com","xhslink.cn","xhscdn.com","rednote.com",
        "youtube.com","youtu.be","youtube-nocookie.com","ytimg.com","google.com","googlevideo.com",
        "gstatic.com","googleapis.com","ggpht.com","vimeo.com","vimeocdn.com","bilibili.com","hdslb.com","biliimg.com"
    ));
    PublicPageChecks(Instrumentation owner,PhoneModels db,File checks)throws Exception{
        test=owner;models=db;root=dir(new File(checks,"public"));
    }
    private boolean supported(Uri url){
        String h=url.getHost();
        if(!"https".equals(url.getScheme())||h==null||url.getUserInfo()!=null||!(url.getPort()==-1||url.getPort()==443))return false;
        for(String host:staticHosts)if(h.equals(host)||h.endsWith("."+host))return true;
        return false;
    }
    private static final String COUNTS="""
        (() => {
          let text=(document.body?.innerText||'').slice(0,6000);
          let signals=['下载视频','保存视频','保存到相册','保存至相册','下载到本地','下载原视频','下载原片','打开微信',
            '微信内打开','打开视频号','确认访问','微信扫码','请使用微信','作品暂时不可用','无法查看','已失效','视频暂不可用',
            '去微信','内容不可用','内容无法查看','内容已删除','请登录','登录后','登录查看','访问异常','网络异常','网络错误',
            '验证码','安全验证','请完成验证','加载失败','访问受限','请在客户端','已过期','打开App','下载App','仅支持',
            '加载中','Access Denied','Sign in','Download video','下载','观看','微信','播放','手机','二维码','视频号','无效','扫描','扫码','浏览器','链接','登录','打开','查看','继续','重试','访问','视频已','暂时','已停止','无法在','在客户端','已下架','不可播放','用微信','已关闭','出错','微信中','提示','安全','暂不支持','分享','已结束','未公开','原片','禁止','未授权','过期','下架','该内容','保存'].filter(s=>text.includes(s));
          const elements=(s)=>Array.from(document.querySelectorAll(s)).filter(el=>el.offsetWidth>0&&el.offsetHeight>0);
          return {bodyLength:text.length,signals,visibility:document.visibilityState,
            controls:elements('button, a, [role="button"]').map(e=>(e.innerText||'').trim()).filter(s=>s.length<18&&/下载|打开|保存|播放|登录|观看|微信|重试|视频号|继续/.test(s)&&/^[一-龥 A-Za-z]+$/.test(s)).slice(0,10),
            playersAll:document.querySelectorAll('video').length,links:elements('a[download]').length,
            video:elements('video').map(v=>({current:v.currentSrc.startsWith('https:'),
              normalSrc:(v.src||'').startsWith('https:'),hasMedia:!!v.currentSrc,
              noDownload:v.controlsList?.contains('nodownload')||false,
              quality:v.videoHeight||0,status:v.readyState})).slice(0,4),
            players:elements('iframe').length,mediaTags:document.querySelectorAll('meta[property="og:video"],meta[itemprop="contentUrl"]').length};
        })()
        """;
    @SuppressLint("SetJavaScriptEnabled")
    void run(String key)throws Exception{
        require(Build.VERSION.SDK_INT>=28&&key.matches("guest_[0-9a-z_]{1,29}"),"QA guest key");
        JSONObject list;
        try(InputStream data=new FileInputStream(new File(models.app.getFilesDir(),"samples/public.json"))){
            list=new JSONObject(new String(bounded(data,65536),java.nio.charset.StandardCharsets.UTF_8));
        }
        final String address=PhoneLinks.link(list.getString(key)).toString();
        require(supported(Uri.parse(address)),"unexpected QA host");
        final AtomicInteger http=new AtomicInteger(),error=new AtomicInteger(),external=new AtomicInteger();
        final AtomicInteger finished=new AtomicInteger();
        final AtomicReference<WebView> web=new AtomicReference<>();
        final CountDownLatch loaded=new CountDownLatch(1);
        final JSONObject report=obj("case",key,"downloadTest",false);
        if(android.os.Build.VERSION.SDK_INT<28)throw new IllegalStateException("Isolated QA requires API 28");
        test.runOnMainSync(()->{
            if(android.os.Build.VERSION.SDK_INT>=28)WebView.setDataDirectorySuffix("qa_public_guest");
        });
        GuestScreen screen=(GuestScreen)test.startActivitySync(
                new android.content.Intent(models.app,GuestScreen.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        test.runOnMainSync(()->{
            WebView w=new WebView(screen);
            screen.setContentView(w);
            web.set(w);
            WebSettings s=w.getSettings();
            s.setAllowContentAccess(false);s.setAllowFileAccess(false);s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setSupportMultipleWindows(false);s.setJavaScriptCanOpenWindowsAutomatically(false);
            s.setCacheMode(WebSettings.LOAD_NO_CACHE);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setMediaPlaybackRequiresUserGesture(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(w,false);
            w.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest req){
                    boolean skip=!supported(req.getUrl());
                    if(skip)external.incrementAndGet();
                    return skip;
                }
                @Override public void onReceivedError(WebView view,WebResourceRequest req,WebResourceError e){
                    if(req.isForMainFrame()){error.set(e.getErrorCode());loaded.countDown();}
                }
                @Override public void onReceivedHttpError(WebView view,WebResourceRequest req,WebResourceResponse r){
                    if(req.isForMainFrame()){http.set(r.getStatusCode());loaded.countDown();}
                }
                @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest req){
                    return supported(req.getUrl())?null:StudioWebView.blocked();
                }
                @Override public void onPageFinished(WebView view,String url){
                    finished.incrementAndGet();loaded.countDown();
                }
            });
            CookieManager.getInstance().removeAllCookies(v->w.loadUrl(address));
        });
        try{
            boolean done=loaded.await(20,TimeUnit.SECONDS);
            if(error.get()==0&&http.get()==0)Thread.sleep(8500);
            CountDownLatch evaluated=new CountDownLatch(1);
            AtomicReference<String> answer=new AtomicReference<>();
            test.runOnMainSync(()->web.get().evaluateJavascript(COUNTS,res->{answer.set(res);evaluated.countDown();}));
            if(evaluated.await(6,TimeUnit.SECONDS)&&answer.get()!=null&&answer.get().startsWith("{"))
                report.put("page",new JSONObject(answer.get()));
            report.put("done",done).put("loads",finished.get()).put("navigationOutside",external.get());
            report.put("error",error.get()).put("httpError",http.get());
        }finally{
            test.runOnMainSync(()->{
                WebView w=web.get();w.stopLoading();w.clearCache(true);
                if(w.getParent() instanceof android.view.ViewGroup)((android.view.ViewGroup)w.getParent()).removeView(w);
                w.destroy();screen.finish();
                CookieManager.getInstance().removeAllCookies(null);
                WebStorage.getInstance().deleteAllData();
            });
        }
        try(FileOutputStream out=new FileOutputStream(new File(root,key+".json"))){
            out.write(utf(report.toString()));
        }
    }
}

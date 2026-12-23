package studio.youguang.wenan;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.Uri;
import android.webkit.*;
import java.io.*;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** The only executable web content is bundled into the signed APK. */
final class StudioWebView extends WebViewClient {
    static final String START="https://wenan.local/index.html";
    private final Context context;
    private final StudioClient api;
    private final LocalFiles local;
    StudioWebView(Context c,StudioClient api,LocalFiles files){this.context=c;this.api=api;local=files;}
    @SuppressLint("SetJavaScriptEnabled")
    void install(WebView web,MainActivity.Bridge bridge){
        WebSettings s=web.getSettings();
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);
        s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);s.setSupportZoom(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);s.setDatabaseEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        CookieManager.getInstance().setAcceptCookie(false);
        web.setWebViewClient(this);
        web.addJavascriptInterface(bridge,"Workstation");
        web.loadUrl(START);
    }
    @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest req){return true;}
    static WebResourceResponse blocked(){
        return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
    }
    @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest req){
        Uri u=req.getUrl();
        if(!"GET".equals(req.getMethod())||!"https".equals(u.getScheme())||!"wenan.local".equals(u.getAuthority()))return blocked();
        String path=u.getPath();
        if(path==null)return blocked();
        try{
            if(path.matches("/(stream|picked)/[0-9a-f]{32}")&&!req.isForMainFrame()){
                String range=null;
                for(Map.Entry<String,String> header:req.getRequestHeaders().entrySet())
                    if("range".equalsIgnoreCase(header.getKey()))range=header.getValue();
                return path.startsWith("/picked/")?local.preview(path.substring(8),range):api.preview(path.substring(8),range);
            }
            if(path.matches("/texts/[0-9a-f]{32}")&&!req.isForMainFrame())return local.readBatch(path.substring(7));
            boolean sponsor=path.startsWith("/")&&LocalFiles.sponsorImage(path.substring(1));
            if(!sponsor&&!path.matches("/(index\\.html|style\\.css|sunrise\\.svg|(catalog|materials|platforms)\\.json|(actions|account|core|icons|pages|migration|dictation|capture|phone)\\.js)"))return blocked();
            InputStream src=context.getAssets().open(path.substring(1));
            String mime=sponsor?LocalFiles.mime(LocalFiles.extension(path)):path.endsWith(".html")?"text/html":path.endsWith(".css")?"text/css":
                path.endsWith(".json")?"application/json":path.endsWith(".svg")?"image/svg+xml":"application/javascript";
            Map<String,String> headers=new HashMap<>();
            headers.put("Cache-Control","no-store");
            headers.put("X-Content-Type-Options","nosniff");
            headers.put("Content-Security-Policy","default-src 'self'; frame-src 'none'; object-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; base-uri 'none'; connect-src 'self'; img-src 'self' data:; media-src 'self' blob:; form-action 'none'");
            return new WebResourceResponse(mime,sponsor?null:"UTF-8",200,"OK",headers,src);
        }catch(Exception e){return blocked();}
    }
}

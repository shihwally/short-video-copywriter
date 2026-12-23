package studio.youguang.wenan;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.FrameLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLException;
import static studio.youguang.wenan.StudioClient.Problem;

/** Native operations are available only to the bundled interface. */
public final class MainActivity extends Activity {
    private static final int PICK=110,RECORD=111;
    private final ExecutorService pool=Executors.newFixedThreadPool(4);
    private StudioClient api;
    private LocalFiles files;
    private WebView web;
    private FrameLayout root;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback exitFullscreen;
    private StudioPlayer player;
    private volatile boolean ended;
    private Pending pending;
    private Intent incoming;
    private MediaRecorder recorder;
    private LiveRecording live;
    private File recording;
    private static final class Pending {
        final int id;final String action;final JSONObject args;File camera;
        Pending(int id,String action,JSONObject args){this.id=id;this.action=action;this.args=args;}
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        api=StudioClient.shared(getApplicationContext());
        files=new LocalFiles(getApplicationContext(),api);
        pool.execute(files::cleanup);
        if(state==null)receive(getIntent());
        root=new FrameLayout(this);
        int paper=Color.rgb(242,246,245);
        root.setBackgroundColor(paper);
        if(Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,win)->{
                android.graphics.Insets inset=win.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime()|WindowInsets.Type.displayCutout());
                v.setPadding(inset.left,inset.top,inset.right,inset.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        WebView.setWebContentsDebuggingEnabled(false);
        web=new WebView(this);web.setBackgroundColor(paper);
        web.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        root.addView(web,new FrameLayout.LayoutParams(-1,-1));
        setContentView(root);
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::handleBack);
        new StudioWebView(this,api,files).install(web,new Bridge());
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onShowCustomView(View view,CustomViewCallback cb){
                if(ended||fullscreen!=null){cb.onCustomViewHidden();return;}
                fullscreen=view;exitFullscreen=cb;
                view.setBackgroundColor(Color.BLACK);
                root.addView(view,new FrameLayout.LayoutParams(-1,-1));
                web.setVisibility(View.INVISIBLE);
            }
            @Override public void onHideCustomView(){leaveFullscreen();}
        });
    }
    private void leaveFullscreen(){
        if(fullscreen==null)return;
        root.removeView(fullscreen);fullscreen=null;
        web.setVisibility(View.VISIBLE);
        WebChromeClient.CustomViewCallback cb=exitFullscreen;exitFullscreen=null;
        if(cb!=null)cb.onCustomViewHidden();
    }
    private void receive(Intent i){
        if(i==null)return;
        if(Intent.ACTION_SEND.equals(i.getAction())||Intent.ACTION_VIEW.equals(i.getAction()))incoming=i;
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);receive(intent);
        if(incoming!=null)js("if(window.handleShared){window.handleShared().catch(function(e){toast(e.message);});}");
    }
    @Override public void onBackPressed(){
        handleBack();
    }
    private void handleBack(){
        if(fullscreen!=null){leaveFullscreen();return;}
        if(ended||web==null){finish();return;}
        web.evaluateJavascript("typeof window.wenanBack==='function' && window.wenanBack()",response->{
            if(!"true".equals(response))moveTaskToBack(true);
        });
    }
    @Override protected void onStop(){
        if(player!=null)player.pause();
        if(recorder!=null||live!=null){
            try{
                JSONObject meta=stopRecording();
                js("if(window.recordingEnded)window.recordingEnded("+meta+");");
            }catch(Exception ex){js("if(window.recordingEnded)window.recordingEnded(null);");}
        }
        super.onStop();
    }
    @Override protected void onDestroy(){
        if(player!=null)player.close();
        leaveFullscreen();
        ended=true;pool.shutdownNow();
        if(recorder!=null){recorder.release();recorder=null;}
        if(live!=null){try{live.finish(false);}catch(Exception ignored){}live=null;}
        if(web!=null){web.removeJavascriptInterface("Workstation");web.stopLoading();web.destroy();web=null;}
        super.onDestroy();
    }
    private void js(String code){
        if(!ended)runOnUiThread(()->{if(!ended&&web!=null)web.evaluateJavascript(code,null);});
    }
    private void reply(int id,JSONObject out){
        String safe=out.toString().replace("\u2028","\\u2028").replace("\u2029","\\u2029");
        js("if(window.nativeReply)window.nativeReply("+id+","+safe+");");
    }
    private void result(int id,Object value){
        try{reply(id,new JSONObject().put("data",value==null?JSONObject.NULL:value));}catch(Exception ignored){}
    }
    private void failure(int id,Exception e){
        String msg;int status=0;
        if(e instanceof Problem){msg=e.getMessage();status=((Problem)e).status;}
        else if(e instanceof PhoneIO.Failure)msg=e.getMessage();
        else if(e instanceof SSLException)msg="证书无法核对，请检查电脑和手机时间，并重新扫码。";
        else if(e instanceof java.net.SocketTimeoutException)msg="连接超时，请检查电脑和手机是否在同一网络。";
        else if(e instanceof java.net.SocketException||e instanceof java.net.UnknownHostException)msg="无法连接工作室，请检查后台、电脑地址和网络。";
        else if(e instanceof ActivityNotFoundException)msg="没有找到可用的系统应用，请选择其他方式。";
        else if(e instanceof FileNotFoundException)msg="无法打开所选文件，请重新选择。";
        else if(e instanceof SecurityException)msg="系统未授权此操作，请核对文件或麦克风权限。";
        else if(e instanceof IOException)msg="传输没有完成，请检查工作室连接、文件和可用空间。";
        else msg="操作未完成，请重试。";
        try{reply(id,new JSONObject().put("status",status).put("error",msg));}catch(Exception ignored){}
    }
    private interface Value {Object run() throws Exception;}
    private void work(int id,Value call){
        if(!ended)pool.execute(()->{try{result(id,call.run());}catch(Exception e){failure(id,e);}});
    }
    public final class Bridge {
        @JavascriptInterface public void post(String packet){
            if(ended||packet==null||packet.length()>2000000)return;
            try{
                JSONObject req=new JSONObject(packet);
                int id=req.getInt("id");
                String action=req.getString("action");
                JSONObject args=req.getJSONObject("data");
                if(id<1||action.length()>40)return;
                runOnUiThread(()->{
                    if(ended)return;
                    try{dispatch(id,action,args);}catch(Exception e){failure(id,e);}
                });
            }catch(Exception ignored){}
        }
    }
    private void dispatch(int id,String op,JSONObject d) throws Exception {
        switch(op){
            case "play":
                if(player!=null)player.close();
                player=new StudioPlayer(this,api,files,d);player.show();break;
            case "status":work(id,api::status);return;
            case "mode":work(id,()->api.change(d.optString("mode")));return;
            case "model":work(id,()->{
                if(d.optBoolean("enhanced")&&!api.phone().models.plusAvailable())throw new Problem("请先导入增强模型。");
                api.phone().models.prefs.edit().putBoolean("prefer4",d.optBoolean("enhanced")).apply();
                return api.status();
            });return;
            case "connect":work(id,()->api.connect(d));return;
            case "api":work(id,()->api.post(d.getString("op"),d.getJSONObject("body")));return;
            case "forget":api.forget();break;
            case "upload":
                work(id,()->files.upload(d.getString("id"),pct->js("if(window.nativeProgress)window.nativeProgress("+pct+");")));return;
            case "album":work(id,()->{files.album(d.getString("path"),d.getString("name"));return true;});return;
            case "importTranslation":case "importPlus":case "scan":case "camera":case "qrImage":case "pairFile":case "pick":case "download":case "folder":
                pick(new Pending(id,op,d));return;
            case "takeDocument":work(id,()->files.take(d.getString("ref")));return;
            case "recordStart":
                if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                    if(pending!=null)throw new Problem("请先完成上一次选择。");
                    pending=new Pending(id,op,d);
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},RECORD);return;
                }
                startRecording(d);break;
            case "recordStop":result(id,stopRecording());return;
            case "copy":
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("文案",d.optString("text")));break;
            case "paste":{
                ClipData clip=getSystemService(ClipboardManager.class).getPrimaryClip();
                CharSequence t=clip!=null&&clip.getItemCount()>0?clip.getItemAt(0).getText():null;
                result(id,new JSONObject().put("text",t==null?"":t.toString()));return;
            }
            case "share":
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT,d.getString("text")),"分享文案"));break;
            case "shareApk":{
                Uri content=TransferProvider.uri(TransferProvider.APP);
                Intent send=new Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                    .putExtra(Intent.EXTRA_STREAM,content).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri("短视频文案",content));
                startActivity(Intent.createChooser(send,"分享安装包"));break;
            }
            case "permissions":startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName())));break;
            case "open":{
                Uri url=Uri.parse(d.getString("url"));
                if(!"https".equals(url.getScheme())||url.getHost()==null||url.getUserInfo()!=null)throw new Problem("请检查网页地址。");
                startActivity(new Intent(Intent.ACTION_VIEW,url).addCategory(Intent.CATEGORY_BROWSABLE));break;
            }
            case "incoming":{
                Intent shared=incoming;incoming=null;
                work(id,()->sharedContent(shared));return;
            }
            default:throw new Problem("未提供此操作。");
        }
        result(id,true);
    }
    private Object sharedContent(Intent share) throws Exception {
        if(share==null)return null;
        Bundle extras=share.getExtras();
        Object stream=extras==null?null:extras.get(Intent.EXTRA_STREAM);
        Uri u=Intent.ACTION_VIEW.equals(share.getAction())?share.getData():(stream instanceof Uri?(Uri)stream:null);
        if(u!=null){
            LocalFiles.external(u);
            if(checkUriPermission(u,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)!=PackageManager.PERMISSION_GRANTED)
                throw new Problem("请在应用内重新选择这个文件。");
            return files.add(u);
        }
        CharSequence text=share.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(text!=null&&text.length()>0)return new JSONObject().put("text",text.subSequence(0,Math.min(200000,text.length())).toString());
        return null;
    }
    private void pick(Pending req) throws Exception {
        if(pending!=null)throw new Problem("请完成上一次选择。");
        Intent i;
        switch(req.action){
            case "importTranslation":case "importPlus":{
                i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");break;
            }
            case "folder":{
                i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);break;
            }
            case "scan":case "camera":{
                req.camera=new File(TransferProvider.cameraFolder(this),LocalFiles.id()+".jpg");
                Uri output=TransferProvider.uri(req.camera.getName());
                i=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,output)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.setClipData(ClipData.newRawUri("拍摄",output));break;
            }
            case "download":{
                String name=LocalFiles.safeName(req.args.optString("name","文案.txt"));
                i=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(LocalFiles.mime(LocalFiles.extension(name))).putExtra(Intent.EXTRA_TITLE,name);break;
            }
            default:{
                String filter="qrImage".equals(req.action)?"image/*":"pairFile".equals(req.action)?".json":req.args.optString("type");
                // File providers disagree on the MIME names for CSV, Markdown and TSV.
                // Only read supported text extensions in readBatch after a user explicitly chooses a file.
                String[] types=req.args.optBoolean("notes",false)?new String[]{"*/*"}:LocalFiles.accepted(filter);
                i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(types.length==1?types[0]:"*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,req.args.optBoolean("multi",false));
                if(types.length>1)i.putExtra(Intent.EXTRA_MIME_TYPES,types);
            }
        }
        pending=req;
        try{startActivityForResult(i,PICK);}
        catch(Exception e){pending=null;throw e;}
    }
    @Override protected void onActivityResult(int request,int code,Intent response){
        super.onActivityResult(request,code,response);
        if(request!=PICK||pending==null)return;
        Pending req=pending;pending=null;
        if(req.camera!=null)
            revokeUriPermission(TransferProvider.uri(req.camera.getName()),Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(code!=RESULT_OK){
            if(req.camera!=null)req.camera.delete();
            failure(req.id,new Problem("用户取消"));return;
        }
        work(req.id,()->readResult(req,response));
    }
    private Object readResult(Pending req,Intent response) throws Exception {
        if(req.camera!=null){
            if(!req.camera.isFile()||req.camera.length()==0)throw new Problem("拍照没有保存，请从相册选择。");
            if("scan".equals(req.action)){
                try{return files.decode(null,req.camera);}finally{req.camera.delete();}
            }
            return new JSONArray().put(files.add(req.camera,"拍照.jpg"));
        }
        if(response==null)throw new Problem("用户取消");
        Uri u=response.getData();
        switch(req.action){
            case "importTranslation":
                LocalFiles.external(u);
                try(java.io.InputStream input=getContentResolver().openInputStream(u)){
                    api.phone().models.importTranslation(input,(n,s)->js("if(window.modelProgress)window.modelProgress("+JSONObject.quote(s)+");"));
                }
                return api.status();
            case "importPlus":
                LocalFiles.external(u);
                try(java.io.InputStream input=getContentResolver().openInputStream(u)){
                    if(input==null)throw new Problem("无法打开增强模型包。");
                    api.phone().models.importPlus(input,(n,s)->js("if(window.modelProgress)window.modelProgress("+JSONObject.quote(s)+");"));
                }
                return api.status();
            case "folder":return files.scanTree(u);
            case "pairFile":return files.pairText(u);
            case "qrImage":return files.decode(u,null);
            case "download":files.save(req.args.getString("path"),u);return true;
            default:{
                JSONArray picked=new JSONArray();
                ClipData clip=response.getClipData();
                if(clip!=null){
                    int max=req.args.optBoolean("multi",false)?(req.args.optBoolean("notes",false)?64:8):1;
                    if(clip.getItemCount()>max)throw new Problem("本次最多可以选择 "+max+" 个文件。");
                    for(int i=0;i<Math.min(max,clip.getItemCount());i++)picked.put(files.add(clip.getItemAt(i).getUri()));
                }else picked.put(files.add(u));
                return picked;
            }
        }
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request!=RECORD||pending==null)return;
        int id=pending.id;JSONObject args=pending.args;pending=null;
        if(results.length==0||results[0]!=PackageManager.PERMISSION_GRANTED){
            failure(id,new Problem("没有获得麦克风权限。可到设置里授权，或选择本地录音。"));return;
        }
        try{startRecording(args);result(id,true);}catch(Exception e){failure(id,e);}
    }
    private void startRecording(JSONObject args) throws Exception {
        if(recorder!=null||live!=null)throw new Problem("录音已开始。");
        if(args.optBoolean("live")){
            int session=args.getInt("session");
            live=new LiveRecording(this,chunk->js("if(window.livePart)window.livePart("+session+",'"+chunk+"');"));
            return;
        }
        recording=File.createTempFile("recording",".m4a",getCacheDir());
        MediaRecorder r=Build.VERSION.SDK_INT>=31?new MediaRecorder(this):new MediaRecorder();
        try{
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioChannels(1);r.setAudioSamplingRate(44100);
            r.setAudioEncodingBitRate(96000);
            r.setOutputFile(recording.getAbsolutePath());
            r.prepare();r.start();recorder=r;
        }catch(Exception e){
            r.release();recording.delete();throw new Problem("麦克风暂时无法使用，请检查录音权限。");
        }
    }
    private JSONObject stopRecording() throws Exception {
        if(live!=null){
            LiveRecording current=live;live=null;
            return files.add(current.finish(true),"我的录音.wav").put("recorded",true);
        }
        MediaRecorder r=recorder;recorder=null;
        if(r==null)throw new Problem("录音已结束。");
        try{r.stop();}catch(Exception e){recording.delete();throw new Problem("录音太短或录制中断，请重试。");}
        finally{r.release();}
        return files.add(recording,"我的录音.m4a").put("recorded",true);
    }
}

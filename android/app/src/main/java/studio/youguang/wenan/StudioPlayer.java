package studio.youguang.wenan;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.PixelCopy;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;
import org.json.JSONObject;

/** Full-screen player for a selected local file or an authenticated workstation output. */
final class StudioPlayer {
    final Activity activity;
    final Dialog dialog;
    final StudioClient api;
    final LocalFiles local;
    final MediaPlayer player=new MediaPlayer();
    final Handler ui=new Handler(Looper.getMainLooper());
    final FrameLayout stage;
    final SurfaceView surface;
    final TextView status,time;
    final Button toggle,capture;
    final SeekBar timeline;
    MediaDataSource source;
    boolean ready,dragging,started,done,ended,autoplay=true;
    int duration;
    int dp(int n){return (int)(n*activity.getResources().getDisplayMetrics().density+.5f);}
    static String clock(int ms){
        int seconds=Math.max(0,ms/1000);
        return String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60);
    }
    TextView text(String value,int size){
        TextView v=new TextView(activity);
        v.setTextColor(Color.WHITE);v.setText(value);v.setTextSize(size);v.setGravity(Gravity.CENTER);
        return v;
    }
    Button control(String value){
        Button b=new Button(activity);
        b.setText(value);b.setTextColor(Color.WHITE);b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinimumWidth(0);b.setMinWidth(0);b.setPadding(dp(8),0,dp(8),0);
        return b;
    }
    StudioPlayer(Activity a,StudioClient client,LocalFiles files,JSONObject spec){
        activity=a;api=client;local=files;
        dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar_Fullscreen);
        LinearLayout box=new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);box.setBackgroundColor(Color.BLACK);
        if(Build.VERSION.SDK_INT>=30){
            box.setOnApplyWindowInsetsListener((v,win)->{
                android.graphics.Insets inset=win.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
                v.setPadding(inset.left,inset.top,inset.right,inset.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        LinearLayout top=new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button close=control("返回");close.setOnClickListener(v->close());
        top.addView(close,dp(66),dp(54));
        TextView title=text(spec.optString("name","播放"),15);
        title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        top.addView(title,new LinearLayout.LayoutParams(0,-1,1));
        capture=control("截帧");
        capture.setContentDescription("截帧，保存当前画面到相册");
        capture.setVisibility(View.INVISIBLE);
        capture.setOnClickListener(v->captureFrame());
        top.addView(capture,dp(66),dp(54));box.addView(top,-1,dp(54));
        stage=new FrameLayout(activity);
        surface=new SurfaceView(activity);
        stage.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        stage.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->fit());
        status=text("正在载入…",16);status.setPadding(dp(22),0,dp(22),0);
        stage.addView(status,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        box.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
        timeline=new SeekBar(activity);timeline.setEnabled(false);
        timeline.setContentDescription("播放进度");
        box.addView(timeline,-1,dp(42));
        LinearLayout bottom=new LinearLayout(activity);bottom.setGravity(Gravity.CENTER);
        toggle=control("播放");toggle.setEnabled(false);
        time=text("00:00 / 00:00",14);
        bottom.addView(toggle,dp(76),dp(52));
        bottom.addView(time,new LinearLayout.LayoutParams(0,-1,1));
        Button rewind=control("−10 秒"),forward=control("+10 秒");
        bottom.addView(rewind,dp(64),dp(52));bottom.addView(forward,dp(64),dp(52));
        box.addView(bottom,-1,dp(52));
        dialog.setContentView(box);
        Window window=dialog.getWindow();
        if(window!=null){window.setLayout(-1,-1);window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
        dialog.setOnDismissListener(d->release());
        toggle.setOnClickListener(v->toggle());
        stage.setOnClickListener(v->toggle());
        rewind.setOnClickListener(v->jump(-10000));forward.setOnClickListener(v->jump(10000));
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar v){dragging=true;}
            public void onProgressChanged(SeekBar v,int pos,boolean fromUser){if(fromUser)showTime(pos);}
            public void onStopTrackingTouch(SeekBar v){dragging=false;seek(v.getProgress());}
        });
        surface.getHolder().addCallback(new SurfaceHolder.Callback(){
            public void surfaceCreated(SurfaceHolder h){
                if(ended)return;
                player.setDisplay(h);
                if(!started){started=true;load(spec);}
            }
            public void surfaceChanged(SurfaceHolder h,int fmt,int w,int height){fit();}
            public void surfaceDestroyed(SurfaceHolder h){if(!ended){pause();player.setDisplay(null);}}
        });
    }
    void show(){dialog.show();}
    void fit(){
        if(!ready||ended)return;
        int w=player.getVideoWidth(),h=player.getVideoHeight();
        if(w<=0||h<=0)return;
        if(Build.VERSION.SDK_INT>=29)capture.setVisibility(View.VISIBLE);
        float scale=Math.min((float)stage.getWidth()/w,(float)stage.getHeight()/h);
        if(scale<=0)return;
        int x=Math.max(1,Math.round(w*scale)),y=Math.max(1,Math.round(h*scale));
        if(surface.getLayoutParams().width!=x||surface.getLayoutParams().height!=y)
            surface.setLayoutParams(new FrameLayout.LayoutParams(x,y,Gravity.CENTER));
    }
    void load(JSONObject d){
        try{
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            player.setOnErrorListener((p,what,extra)->{failed();return true;});
            player.setOnCompletionListener(p->{if(ready&&!ended){done=true;toggle.setText("重播");showTime(duration);timeline.setProgress(duration);}});
            player.setOnVideoSizeChangedListener((p,w,h)->fit());
            player.setOnPreparedListener(p->{
                if(ended)return;
                ready=true;duration=p.getDuration();fit();
                status.setText(p.getVideoWidth()>0?"":"音频");
                timeline.setMax(Math.max(1,duration));timeline.setEnabled(duration>0);toggle.setEnabled(true);
                int at=d.optInt("at",-1);
                if(at>=0&&duration>0){
                    autoplay=false;
                    seek(at);
                }else if(autoplay&&dialog.isShowing()&&surface.getHolder().getSurface().isValid())toggle();
                update();
            });
            if(d.optBoolean("local"))local.play(player,d.getString("id"));
            else{source=api.source(d.getString("id"),d.getLong("size"));player.setDataSource(source);}
            player.prepareAsync();
        }catch(Exception e){failed();}
    }
    void failed(){
        if(ended)return;
        capture.setVisibility(View.INVISIBLE);
        ready=false;toggle.setEnabled(false);timeline.setEnabled(false);
        status.setText("无法播放。请检查文件格式与工作室连接，或返回后保存文件。");
    }
    void showTime(int pos){time.setText(activity.getString(R.string.playback_position,clock(pos),clock(duration)));}
    void update(){
        if(!ready||ended)return;
        if(!dragging&&!done){int pos=player.getCurrentPosition();timeline.setProgress(pos);showTime(pos);}
        ui.postDelayed(this::update,300);
    }
    void seek(int target){
        if(!ready||ended)return;
        int pos=Math.min(duration-1,Math.max(0,target));
        if(pos<0)return;
        done=false;player.seekTo(pos,MediaPlayer.SEEK_CLOSEST);timeline.setProgress(pos);showTime(pos);
    }
    void jump(int delta){if(ready&&!ended)seek(player.getCurrentPosition()+delta);}
    void toggle(){
        if(!ready||ended)return;
        if(player.isPlaying()){pause();return;}
        if(done)seek(0);
        player.start();toggle.setText("暂停");
    }
    void pause(){
        autoplay=false;
        if(ready&&!ended&&player.isPlaying()){player.pause();toggle.setText("播放");}
    }
    private void frameNotice(String text){
        if(!ended)capture.setEnabled(true);
        Toast.makeText(activity.getApplicationContext(),text,Toast.LENGTH_SHORT).show();
    }
    private void captureFrame(){
        if(!ready||ended||!capture.isEnabled())return;
        pause();
        int w=player.getVideoWidth(),h=player.getVideoHeight();
        if(w<=0||h<=0||!surface.getHolder().getSurface().isValid()){
            frameNotice("请等视频画面出现后再截帧。");return;
        }
        int position=Math.max(0,player.getCurrentPosition());
        // Copy only the currently displayed video surface. No system screen capture or controls.
        float scale=Math.min(1f,3840f/Math.max(w,h));
        Bitmap still;
        try{
            still=Bitmap.createBitmap(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)),Bitmap.Config.ARGB_8888);
        }catch(IllegalArgumentException|OutOfMemoryError e){
            frameNotice("暂时没有足够内存截帧，请稍后再试。");return;
        }
        capture.setEnabled(false);
        // Use a separate handler so dismissing the player cannot drop a pending bitmap release.
        Handler completion=new Handler(Looper.getMainLooper());
        try{
            PixelCopy.request(surface,still,result->{
                if(result!=PixelCopy.SUCCESS){
                    still.recycle();frameNotice("当前画面还没有准备好，请播放后暂停再试。");return;
                }
                new Thread(()->{
                    try{
                        local.saveFrame(still,position);
                        completion.post(()->frameNotice("已保存到相册 · 短视频文案"));
                    }catch(Exception e){
                        completion.post(()->frameNotice("截帧保存失败，请检查存储空间。"));
                    }finally{still.recycle();}
                },"wenan-frame").start();
            },completion);
        }catch(IllegalArgumentException|IllegalStateException e){
            still.recycle();frameNotice("视频已关闭或画面不可用。");
        }
    }
    void close(){dialog.dismiss();release();}
    void release(){
        if(ended)return;
        ended=true;ready=false;ui.removeCallbacksAndMessages(null);
        if(source!=null)try{source.close();}catch(Exception ignored){}
        player.release();
    }
}

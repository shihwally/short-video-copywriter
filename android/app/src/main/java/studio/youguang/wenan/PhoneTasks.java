package studio.youguang.wenan;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.PowerManager;

/** Keep user-initiated file processing alive while the screen is off. No scheduled jobs. */
public final class PhoneTasks extends Service {
    private static final String CHANNEL="offline-creation";
    private static final int NOTICE=7824;
    private PowerManager.WakeLock wake;
    private static volatile PhoneTasks active;
    private static final android.os.Handler main=new android.os.Handler(android.os.Looper.getMainLooper());
    private static boolean requested,starting;
    private static final Runnable finishIfIdle=()->{
        PhoneTasks service=active;
        if(!requested&&!starting&&service!=null)service.stopSelf();
    };
    private long last;
    private int lastPct;
    static void begin(Context app){
        main.post(()->{
            requested=true;main.removeCallbacks(finishIfIdle);
            if(starting||active!=null)return;
            starting=true;
            try{app.startForegroundService(new Intent(app,PhoneTasks.class));}
            catch(RuntimeException e){starting=false;android.util.Log.w("Wenan","Background execution unavailable");}
        });
    }
    static void end(Context app){
        main.post(()->{
            requested=false;main.removeCallbacks(finishIfIdle);
            main.postDelayed(finishIfIdle,1800);
        });
    }
    static void update(int n,String text){
        PhoneTasks service=active;if(service==null||System.currentTimeMillis()-service.last<3000&&n>0)return;
        if(android.os.Build.VERSION.SDK_INT>=33&&service.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        service.last=System.currentTimeMillis();service.lastPct=Math.max(n,0);
        try{service.getSystemService(NotificationManager.class).notify(NOTICE,service.card(text));}catch(RuntimeException ignored){}
    }
    private Notification card(String label){
        Intent open=new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent launch=PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setContentTitle("短视频文案").setContentText(label)
                .setSmallIcon(R.mipmap.ic_launcher).setContentIntent(launch).setOnlyAlertOnce(true)
                .setProgress(100,lastPct,lastPct==0).setOngoing(true).build();
    }
    @Override public void onCreate(){
        super.onCreate();NotificationManager manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"手机创作进度",NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTICE,card("正在准备创作工具"));
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Wenan:PhoneTask");
        wake.setReferenceCounted(false);wake.acquire(3L*60*60*1000);
        active=this;
    }
    @Override public int onStartCommand(Intent i,int flags,int id){
        starting=false;
        startForeground(NOTICE,card("正在处理本机任务"));
        if(!requested)main.postDelayed(finishIfIdle,1800);
        return START_NOT_STICKY;
    }
    @Override public void onTimeout(int startId,int type){requested=false;stopSelf();}
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onDestroy(){
        active=null;if(wake!=null&&wake.isHeld())wake.release();stopForeground(STOP_FOREGROUND_REMOVE);
        if(requested)begin(getApplicationContext());super.onDestroy();
    }
}

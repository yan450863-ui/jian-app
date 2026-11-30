package cn.jianapp.downloader;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.*;
import cn.jianapp.AppIcons;
import java.util.*;

/** A foreground service exists only while the persistent queue has active transfers. */
public final class DownloadService extends Service {
    private static final String CHANNEL="jian.download.active",RESULTS="jian.download.results";
    private static final int FOREGROUND=7301;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Map<String,DownloadTask.State> observed=new HashMap<>();
    private Downloads downloads;
    private NotificationManager notifications;
    private PowerManager.WakeLock wake;
    private final long startedAt=System.currentTimeMillis();
    private final Runnable tick=new Runnable(){@Override public void run(){
        downloads.pump();List<DownloadTask> tasks=downloads.list();
        for(DownloadTask t:tasks){DownloadTask.State old=observed.put(t.id,t.state);
            if((old!=null&&old!=t.state||old==null&&t.created>=startedAt)&&(t.state==DownloadTask.State.COMPLETED||t.state==DownloadTask.State.FAILED))finished(t);
        }
        if(!downloads.hasWork()){stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();return;}
        notifications.notify(FOREGROUND,summary(tasks));
        if(wake!=null&&!wake.isHeld())wake.acquire(10*60*1000L);
        handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(){
        super.onCreate();downloads=Downloads.get(this);notifications=getSystemService(NotificationManager.class);
        for(DownloadTask t:downloads.list())observed.put(t.id,t.state);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,"正在下载",NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(RESULTS,"下载结果",NotificationManager.IMPORTANCE_DEFAULT));
        Notification n=summary(downloads.list());
        if(Build.VERSION.SDK_INT>=29)startForeground(FOREGROUND,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(FOREGROUND,n);
        PowerManager power=getSystemService(PowerManager.class);wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Jian:Download");wake.setReferenceCounted(false);wake.acquire(10*60*1000L);
    }
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i!=null){String id=i.getStringExtra("taskId"),action=i.getAction();
            try{
                if("pause".equals(action))downloads.pause(id);else if("cancel".equals(action))downloads.cancel(id);
                else if("resume".equals(action))downloads.resume(id);
            }catch(IllegalStateException ignored){ /* Durable error remains visible in the task page. */ }
        }
        handler.removeCallbacks(tick);handler.post(tick);return START_STICKY;
    }
    private PendingIntent page(String id){
        Intent i=new Intent().setClassName(this,"cn.jianapp.DownloaderActivity").putExtra("taskId",id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this,id==null?0:id.hashCode(),i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private PendingIntent action(String verb,String id){
        Intent i=new Intent(this,DownloadService.class).setAction(verb).putExtra("taskId",id);
        return PendingIntent.getForegroundService(this,Objects.hash(verb,id),i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification summary(List<DownloadTask> tasks){
        int count=0;DownloadTask first=null;for(DownloadTask t:tasks)if(t.active()){count++;if(first==null)first=t;}
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(AppIcons.resource("download"))
                .setContentTitle(count==0?"准备下载":"正在下载 · "+count+" 个任务")
                .setContentText(first==null?"正在恢复下载队列":first.name).setContentIntent(page(first==null?null:first.id))
                .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS);
        if(first!=null){int percent=first.total>0?(int)Math.min(100,first.done*100.0/first.total):0;
            b.setProgress(100,percent,first.total<=0)
                .addAction(new Notification.Action.Builder(AppIcons.resource("pause"),"暂停",action("pause",first.id)).build())
                .addAction(new Notification.Action.Builder(AppIcons.resource("close"),"取消",action("cancel",first.id)).build());
        }return b.build();
    }
    private void finished(DownloadTask t){
        Notification.Builder b=new Notification.Builder(this,RESULTS).setSmallIcon(AppIcons.resource(t.state==DownloadTask.State.COMPLETED?"check_circle":"info"))
                .setContentTitle(t.state==DownloadTask.State.COMPLETED?"下载完成":"下载未完成")
                .setContentText(t.name+(t.hls&&t.state==DownloadTask.State.COMPLETED?" · 可转为 MP4":""))
                .setContentIntent(page(t.id)).setAutoCancel(true);
        notifications.notify(t.id,1,b.build());
    }
    @Override public void onTimeout(int startId,int fgsType){downloads.pauseAll("系统后台下载时限已到，请打开下载页继续。");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);downloads.pauseAll("后台任务已暂停，打开下载页可继续。");if(wake!=null&&wake.isHeld())wake.release();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}

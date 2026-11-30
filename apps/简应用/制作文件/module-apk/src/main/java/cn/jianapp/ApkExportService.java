// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;
import android.app.*;
import android.content.Intent;
import android.os.*;

/** Finite foreground lifetime for the single active export; no sticky restart or automatic replay. */
public final class ApkExportService extends Service {
    private static final String CHANNEL="apk-export-v1"; private static final int NOTIFICATION=7412;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private ApkExportTasks tasks; private boolean stopping;
    private final Runnable tick=new Runnable(){public void run(){if(stopping)return;if(!tasks.active()){stopNow();return;}
        getSystemService(NotificationManager.class).notify(NOTIFICATION,notification());handler.postDelayed(this,1000);}};
    @Override public void onCreate(){super.onCreate();tasks=ApkExportTasks.get(this);getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(CHANNEL,"安装包导出",NotificationManager.IMPORTANCE_LOW));}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        stopping=false;
        String id=intent==null?null:intent.getStringExtra("taskId");
        try{if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,notification(),android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);else startForeground(NOTIFICATION,notification());}
        catch(RuntimeException denied){tasks.serviceRejected(id);stopNow();return START_NOT_STICKY;}
        if(intent!=null&&"cancel".equals(intent.getAction())){try{tasks.cancel(id);}catch(UnsupportedOperationException finishing){}}
        else tasks.execute(id);
        handler.removeCallbacks(tick);handler.post(tick);return START_NOT_STICKY;
    }
    private Notification notification(){
        ApkExportTasks.Item active=null;for(ApkExportTasks.Item item:tasks.list())if(!item.state.terminal()){active=item;break;}
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,ExportApkActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=new Notification.Builder(this,CHANNEL).setSmallIcon(AppIcons.resource("package")).setContentTitle("简应用 · 安装包导出")
                .setContentText(active==null?"正在准备":active.message).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true);
        if(active!=null){b.setProgress(100,Math.max(0,active.progress),active.progress<0);PendingIntent cancel=PendingIntent.getService(this,active.id.hashCode(),new Intent(this,ApkExportService.class).setAction("cancel").putExtra("taskId",active.id),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);b.addAction(new Notification.Action.Builder(AppIcons.resource("close"),"取消",cancel).build());}
        return b.build();
    }
    private void stopNow(){stopping=true;handler.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    @Override public void onTimeout(int startId,int type){tasks.stopServiceWork();stopNow();}
    @Override public void onDestroy(){handler.removeCallbacksAndMessages(null);if(!stopping&&tasks!=null)tasks.stopServiceWork();super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return null;}
}

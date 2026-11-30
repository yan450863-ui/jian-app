package cn.jianapp;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import cn.jianapp.contract.TaskState;

/** User-started finite service; deliberately not the existing PDF ConversionService. */
public final class VideoConvertService extends Service {
    private static final String CHANNEL = "video-conversion-v1";
    private static final int NOTIFICATION = 7410;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private VideoConversions tasks;
    private boolean stopped;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (stopped) return;
            if (!tasks.hasActive()) { stopNow(); return; }
            getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
            handler.postDelayed(this, 1000);
        }
    };
    @Override public void onCreate() {
        super.onCreate(); tasks = VideoConversions.get(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "视频转换", NotificationManager.IMPORTANCE_LOW));
        tasks.setIdleListener(this::stopNow);
    }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopNow(); return START_NOT_STICKY; }
        String id = intent.getStringExtra("taskId");
        try {
            if (Build.VERSION.SDK_INT >= 35)
                startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            else if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFICATION, notification());
        } catch (RuntimeException e) {
            tasks.rejectServiceStart(id); stopNow(); return START_NOT_STICKY;
        }
        if ("cancel".equals(intent.getAction())) tasks.cancel(id);
        tasks.execute(id);
        handler.removeCallbacks(refresh); handler.post(refresh);
        return START_NOT_STICKY;
    }
    private Notification notification() {
        VideoConversions.Item active = null;
        for (VideoConversions.Item item : tasks.list()) if (!item.state.terminal()) { active = item; break; }
        Intent open = new Intent(this, VideoConvertActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("视频转换")
                .setContentText(active == null ? "正在准备任务" : active.message)
                .setContentIntent(content).setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS);
        if (active != null) {
            builder.setProgress(100, Math.max(0, active.progress), active.progress < 0);
            Intent cancel = new Intent(this, VideoConvertService.class).setAction("cancel").putExtra("taskId", active.id);
            PendingIntent action = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, "取消", action).build());
        }
        return builder.build();
    }
    @Override public void onTimeout(int startId, int fgsType) {
        // Android 15 grants only a short grace period. Stop foreground immediately; the worker
        // still owns its leases until the native session returns, then cleans and reports failure.
        tasks.stopForTimeout(); stopNow();
    }
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null); tasks.setIdleListener(null);
        if (tasks.hasActive()) tasks.stopForServiceEnd();
        super.onDestroy();
    }
    private void stopNow() {
        if (stopped) return; stopped = true;
        handler.removeCallbacksAndMessages(null); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}

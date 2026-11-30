// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import cn.jianapp.AppIcons;
import cn.jianapp.ArchiveActivity;

/** Runs only while this module has work. Not connected to the downloader queue. */
public final class ArchiveService extends Service {
    private static final String CHANNEL = "jian.archive.active";
    private static final int NOTIFICATION = 7411;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ArchiveTasks tasks;
    private NotificationManager notifications;
    private PowerManager.WakeLock wake;
    private boolean stoppedWithoutWork;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!tasks.active()) { stoppedWithoutWork = true; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return; }
            notifications.notify(NOTIFICATION, notification());
            if (wake != null && !wake.isHeld()) wake.acquire(10 * 60 * 1000L);
            handler.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate(); tasks = ArchiveTasks.get(this);
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "压缩任务", NotificationManager.IMPORTANCE_LOW));
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NOTIFICATION, notification());
            PowerManager power = getSystemService(PowerManager.class);
            wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Jian:Archive");
            wake.setReferenceCounted(false); wake.acquire(10 * 60 * 1000L);
        } catch (RuntimeException error) { tasks.cancelAll(); stopSelf(); }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        stoppedWithoutWork = false;
        if (intent != null && "cancel".equals(intent.getAction())) tasks.cancel(intent.getStringExtra(ArchiveEntry.TASK));
        handler.removeCallbacks(tick); handler.post(tick); return START_NOT_STICKY;
    }

    private Notification notification() {
        ArchiveTasks.Snapshot active = null;
        for (ArchiveTasks.Snapshot task : tasks.list()) if (task.active()) { active = task; break; }
        Intent page = new Intent(this, ArchiveActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (active != null) page.putExtra(ArchiveEntry.TASK, active.id);
        PendingIntent open = PendingIntent.getActivity(this, 0, page, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL).setSmallIcon(AppIcons.resource("package"))
                .setContentTitle(active == null ? "准备压缩任务" : active.name)
                .setContentText(active == null ? "正在准备…" : active.message).setContentIntent(open)
                .setOnlyAlertOnce(true).setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS);
        if (active != null) {
            builder.setProgress(100, active.total > 0 ? (int) Math.min(100, active.bytes * 100.0 / active.total) : 0, active.total <= 0);
            Intent cancel = new Intent(this, ArchiveService.class).setAction("cancel").putExtra(ArchiveEntry.TASK, active.id);
            PendingIntent action = PendingIntent.getService(this, active.id.hashCode(), cancel, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(AppIcons.resource("close"), "取消", action).build());
        }
        return builder.build();
    }

    @Override public void onTimeout(int startId, int type) {
        tasks.cancelAll(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf();
    }
    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (!stoppedWithoutWork && tasks != null && tasks.active()) tasks.cancelAll();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}

package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One lightweight foreground check; downloads and installation remain user actions. */
final class AppUpdatePrompt {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final long CHECK_INTERVAL = TimeUnit.HOURS.toMillis(6);
    private static final long FAILURE_RETRY = TimeUnit.MINUTES.toMillis(15);
    private static final long REMIND_INTERVAL = TimeUnit.DAYS.toMillis(1);
    private static boolean checking, showing;
    private static long nextAttempt;
    private static AppUpdateFeed cached;

    private AppUpdatePrompt() { }

    static void check(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed() || !activity.hasWindowFocus()) return;
        if (cached != null) show(activity, cached);
        long now = SystemClock.elapsedRealtime();
        if (checking || now < nextAttempt) return;
        nextAttempt = now + CHECK_INTERVAL;
        checking = true;
        Context context = activity.getApplicationContext();
        WeakReference<Activity> page = new WeakReference<>(activity);
        WORKER.execute(() -> {
            AppUpdateFeed result = null;
            boolean unavailable = false;
            try {
                AppUpdateFeed latest = AppUpdater.check();
                if (latest.code > AppUpdater.installedCode(context)) result = latest;
            } catch (Exception failure) { unavailable = true; /* Manual check remains available. */ }
            AppUpdateFeed latest = result;
            boolean retrySoon = unavailable;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                checking = false;
                if (retrySoon) nextAttempt = SystemClock.elapsedRealtime() + FAILURE_RETRY;
                cached = latest;
                Activity current = page.get();
                if (current != null && latest != null) show(current, latest);
            });
        });
    }

    private static void show(Activity activity, AppUpdateFeed latest) {
        if (showing || activity.isFinishing() || activity.isDestroyed() || !activity.hasWindowFocus()) return;
        try { if (latest.code <= AppUpdater.installedCode(activity)) return; }
        catch (java.io.IOException unavailable) { return; }
        SharedPreferences preferences = activity.getSharedPreferences("app-update-prompt", Context.MODE_PRIVATE);
        long last = preferences.getLong("shownAt", 0), now = System.currentTimeMillis();
        if (preferences.getLong("shownCode", 0) == latest.code && now >= last && now - last < REMIND_INTERVAL) return;
        showing = true;
        android.app.Dialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle("发现新版本 " + latest.version)
                .setNegativeButton("稍后", null)
                .setNeutralButton("GitHub", (d, which) -> openGitHub(activity, latest))
                .setPositiveButton("更新", (d, which) -> activity.startActivity(new Intent(activity, AppUpdateActivity.class)
                        .putExtra(AppUpdateActivity.CHECK_ON_OPEN, true)))
                .create();
        dialog.setOnDismissListener(d -> showing = false);
        try {
            dialog.show();
            preferences.edit().putLong("shownCode", latest.code).putLong("shownAt", now).apply();
        } catch (android.view.WindowManager.BadTokenException unavailable) { showing = false; }
    }

    static void openGitHub(Activity activity, AppUpdateFeed latest) {
        openPage(activity, latest == null ? AppUpdateFeed.RELEASES_URL
                : "https://github.com/yan450863-ui/jian-app/releases/tag/" + latest.tag);
    }

    static void openWebsite(Activity activity) {
        openPage(activity, AppUpdateFeed.WEBSITE);
    }

    private static void openPage(Activity activity, String address) {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address))); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            android.widget.Toast.makeText(activity, "没有可用浏览器", android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}

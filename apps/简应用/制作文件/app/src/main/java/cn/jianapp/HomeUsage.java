package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Foreground sessions span transitions between the host's activities. */
final class HomeUsage {
    private static int started;
    private static long session = android.os.SystemClock.elapsedRealtimeNanos();
    private static boolean rotating;

    static void started() {
        if (started++ == 0 && !rotating) session++;
        rotating = false;
    }

    static void stopped(Activity page) {
        if (--started == 0) rotating = page.isChangingConfigurations();
    }

    static long session() { return session; }

    static List<String> recent(Context context) {
        return Arrays.asList(prefs(context).getString("recent", "").split(","));
    }

    static void opened(Activity page) {
        String id = switch (page.getClass().getName()) {
            case "cn.jianapp.FileWorkspaceActivity" -> "documents";
            case "cn.jianapp.DownloaderActivity" -> "downloader";
            case "cn.jianapp.FileManagerActivity", "cn.jianapp.DeviceDirectoryActivity" -> "files";
            case "cn.jianapp.ExportApkActivity" -> "apk";
            case "cn.jianapp.BiliActivity" -> "bili";
            case "cn.jianapp.CloudShareActivity" -> "cloudshare";
            case "cn.jianapp.VideoConvertActivity" -> "converter";
            case "cn.jianapp.PlayerEntryActivity" -> "player";
            default -> null;
        };
        if (id == null) return;
        List<String> ids = new ArrayList<>(recent(page));
        if (!ids.isEmpty() && id.equals(ids.get(0))) return;
        ids.remove("");
        ids.remove(id);
        ids.add(0, id);
        prefs(page).edit().putString("recent", String.join(",", ids)).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("host-home-v3", Context.MODE_PRIVATE);
    }
}

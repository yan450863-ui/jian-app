package cn.jianapp;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

/** Copies installed APK bytes unchanged, including every installed split. No re-signing. */
final class ApkExporter {
    interface Progress { void update(long copied, long total); }

    static final class Snapshot {
        final String packageName, label, version;
        final long versionCode, updatedAt, totalBytes;
        final String[] paths;
        final long[] sizes;
        final boolean system;

        Snapshot(PackageManager pm, PackageInfo info) throws IOException {
            ApplicationInfo app = info.applicationInfo;
            if (app == null || app.sourceDir == null) throw new IOException("找不到应用安装文件。");
            packageName = info.packageName;
            label = String.valueOf(app.loadLabel(pm));
            version = info.versionName == null ? "未知版本" : info.versionName;
            versionCode = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            updatedAt = info.lastUpdateTime;
            system = (app.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            String[] splits = app.splitSourceDirs;
            paths = new String[1 + (splits == null ? 0 : splits.length)];
            paths[0] = app.sourceDir;
            if (splits != null) System.arraycopy(splits, 0, paths, 1, splits.length);
            sizes = new long[paths.length];
            long total = 0;
            for (int i = 0; i < paths.length; i++) {
                File file = new File(paths[i]);
                sizes[i] = file.length();
                if (!file.isFile() || !file.canRead() || sizes[i] == 0)
                    throw new IOException("系统不允许读取这个应用的完整安装文件。");
                total = Math.addExact(total, sizes[i]);
            }
            totalBytes = total;
        }
        boolean split() { return paths.length > 1; }
        String mime() { return split() ? "application/octet-stream" : "application/vnd.android.package-archive"; }
        String fileName() {
            String stem = safeName(label, 45) + "_" + safeName(version, 20) + "_" + packageName;
            while (stem.getBytes(StandardCharsets.UTF_8).length > 220)
                stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
            return stem + (split() ? ".apks" : ".apk");
        }
    }

    static Snapshot inspect(PackageManager pm, String packageName) throws IOException {
        try { return new Snapshot(pm, pm.getPackageInfo(packageName, 0)); }
        catch (PackageManager.NameNotFoundException e) { throw new IOException("应用已被卸载，请刷新列表后重试。", e); }
    }

    static void assertUnchanged(PackageManager pm, Snapshot old) throws IOException {
        Snapshot now = inspect(pm, old.packageName);
        if (old.versionCode != now.versionCode || old.updatedAt != now.updatedAt ||
                !Arrays.equals(old.paths, now.paths) || !Arrays.equals(old.sizes, now.sizes))
            throw new IOException("应用刚刚发生更新，请刷新列表后重新导出。");
    }

    static void write(Snapshot snapshot, OutputStream destination, AtomicBoolean cancelled, Progress progress) throws IOException {
        check(cancelled);
        // Refuse incomplete/unreadable APK sets before writing the first byte.
        for (String path : snapshot.paths) {
            try (ZipFile apk = new ZipFile(path)) {
                if (apk.getEntry("AndroidManifest.xml") == null) throw new IOException("安装文件不完整，无法导出。");
            }
        }
        long copied = 0;
        if (!snapshot.split()) {
            copy(snapshot.paths[0], destination, cancelled, progress, 0, snapshot.totalBytes);
        } else {
            // SAI-compatible APKS is a ZIP containing base.apk and all splits.
            try (ZipOutputStream zip = new ZipOutputStream(destination)) {
                zip.setLevel(0); // APKs already contain compressed data; prioritise speed.
                for (int i = 0; i < snapshot.paths.length; i++) {
                    check(cancelled);
                    zip.putNextEntry(new ZipEntry(i == 0 ? "base.apk" : "split_" + i + ".apk"));
                    copied = copy(snapshot.paths[i], zip, cancelled, progress, copied, snapshot.totalBytes);
                    zip.closeEntry();
                }
                try {
                    JSONObject meta = new JSONObject();
                    meta.put("package", snapshot.packageName);
                    meta.put("label", snapshot.label);
                    meta.put("version_code", snapshot.versionCode);
                    meta.put("version_name", snapshot.version);
                    meta.put("export_timestamp", System.currentTimeMillis());
                    zip.putNextEntry(new ZipEntry("meta.sai_v1.json"));
                    zip.write(meta.toString().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                } catch (org.json.JSONException e) { throw new IOException("无法写入安装包信息。", e); }
                zip.finish();
            }
        }
        check(cancelled);
    }

    private static long copy(String path, OutputStream out, AtomicBoolean cancelled, Progress progress, long done, long total) throws IOException {
        byte[] buffer = new byte[128 * 1024];
        try (InputStream in = new BufferedInputStream(new FileInputStream(path))) {
            int count;
            while ((count = in.read(buffer)) != -1) {
                check(cancelled);
                out.write(buffer, 0, count);
                done += count;
                progress.update(done, total);
            }
        }
        return done;
    }
    private static void check(AtomicBoolean cancelled) {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }
    private static String safeName(String value, int limit) {
        String safe = value.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (safe.isEmpty()) safe = "应用";
        int count = safe.codePointCount(0, safe.length());
        return count <= limit ? safe : safe.substring(0, safe.offsetByCodePoints(0, limit));
    }
}

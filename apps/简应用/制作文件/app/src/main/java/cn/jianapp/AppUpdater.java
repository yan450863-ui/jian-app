package cn.jianapp;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;

import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;

final class AppUpdater {
    private static final long MAX_FEED = 32 * 1024;
    private static final String CACHE = "host-updates";

    private AppUpdater() { }

    static AppUpdateFeed check() throws IOException {
        try {
            return checkFeed(AppUpdateFeed.WEB_URL);
        } catch (IOException first) {
            if (Thread.currentThread().isInterrupted()) throw first;
            try {
                return checkFeed(AppUpdateFeed.URL);
            } catch (IOException second) {
                if (Thread.currentThread().isInterrupted()) throw second;
                try { return checkFeed(AppUpdateFeed.API_URL); }
                catch (IOException third) { third.addSuppressed(first); third.addSuppressed(second); throw third; }
            }
        }
    }

    private static AppUpdateFeed checkFeed(String address) throws IOException {
        HttpURLConnection connection = open(address, true);
        try (InputStream in = body(connection); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            copy(in, out, MAX_FEED, null);
            return AppUpdateFeed.parse(new String(out.toByteArray(), StandardCharsets.UTF_8), AppUpdateFeed.WEB_URL.equals(address));
        } finally {
            connection.disconnect();
        }
    }

    static long installedCode(Context context) throws IOException {
        return PackageInfoCompat.getLongVersionCode(installed(context, 0));
    }

    static AppUpdateFeed.Patch matchingPatch(Context context, AppUpdateFeed feed) throws IOException {
        AppUpdateFeed.Patch patch = feed.patches.get(installedCode(context));
        if (patch == null || patch.asset.size * 10 >= feed.apk.size * 9) return null;
        if (context.getApplicationInfo().splitSourceDirs != null && context.getApplicationInfo().splitSourceDirs.length != 0) return null;
        File base = new File(context.getApplicationInfo().sourceDir);
        if (base.length() <= 0 || base.length() > AppUpdateFeed.MAX_APK) return null;
        return patch.baseHash.equals(sha256(base, AppUpdateFeed.MAX_APK)) ? patch : null;
    }

    static File prepare(Context context, AppUpdateFeed feed, AppUpdateFeed.Patch selected) throws IOException {
        File folder = new File(context.getCacheDir(), CACHE);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法准备更新缓存。");
        cleanOld(folder);
        if (feed.code <= installedCode(context)) throw new IOException("当前版本已是最新版本。");
        File apk = File.createTempFile("update-", ".apk", folder);
        File patch = null;
        boolean ready = false;
        try {
            if (selected == null) {
                download(feed.apk, apk);
            } else {
                if (matchingPatch(context, feed) != selected) throw new IOException("当前版本与补丁不匹配。");
                // A separate temporary patch never enters the provider directory.
                patch = File.createTempFile("jian-delta-", ".bsdiff", context.getCacheDir());
                download(selected.asset, patch);
                ApkDelta.apply(new File(context.getApplicationInfo().sourceDir), patch, apk, feed.apk.size);
                if (apk.length() != feed.apk.size || !feed.apk.hash.equals(sha256(apk, feed.apk.size))) {
                    throw new IOException("补丁生成的安装包校验失败。");
                }
            }
            verifyApk(context, apk, feed);
            ApkDelta.checkInterrupted();
            ready = true;
            return apk;
        } finally {
            if (patch != null) patch.delete();
            if (!ready) apk.delete();
        }
    }

    private static void cleanOld(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1);
        for (File file : files) if (file.isFile() && file.lastModified() < cutoff) file.delete();
    }

    private static void download(AppUpdateFeed.Asset asset, File target) throws IOException {
        try {
            downloadFrom(asset.url, asset, target);
        } catch (IOException first) {
            // Never change the version, size or digest approved on the update screen.
            ApkDelta.checkInterrupted();
            try { downloadFrom(asset.fallback, asset, target); }
            catch (IOException second) { second.addSuppressed(first); throw second; }
        }
    }

    private static void downloadFrom(String url, AppUpdateFeed.Asset asset, File target) throws IOException {
        HttpURLConnection connection = open(url);
        MessageDigest digest = digest();
        try (InputStream in = body(connection); FileOutputStream out = new FileOutputStream(target)) {
            long advertised = connection.getContentLengthLong();
            if (advertised >= 0 && advertised != asset.size) throw new IOException("下载文件大小与清单不符。");
            if (copy(in, out, asset.size, digest) != asset.size || !asset.hash.equals(hex(digest.digest()))) {
                throw new IOException("下载文件的 SHA-256 校验失败。");
            }
        } finally {
            connection.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private static void verifyApk(Context context, File apk, AppUpdateFeed feed) throws IOException {
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo local = installed(context, flags);
        PackageInfo candidate = context.getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (candidate == null || !context.getPackageName().equals(candidate.packageName)
                || PackageInfoCompat.getLongVersionCode(candidate) != feed.code || !feed.version.equals(candidate.versionName)
                || feed.code <= PackageInfoCompat.getLongVersionCode(local)) throw new IOException("更新包的包名或版本不匹配。");
        Signature[] expected = signers(local), found = signers(candidate);
        if (expected == null || expected.length == 0 || found == null
                || !new HashSet<>(Arrays.asList(expected)).equals(new HashSet<>(Arrays.asList(found)))) {
            throw new IOException("更新包与当前应用的签名不同。");
        }
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        return info.signatures;
    }

    private static PackageInfo installed(Context context, int flags) throws IOException {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), flags); }
        catch (PackageManager.NameNotFoundException missing) { throw new IOException("无法读取已安装版本。", missing); }
    }

    static boolean isReadyFile(Context context, File file) {
        return file != null && file.isFile() && file.getName().matches("update-[0-9]+\\.apk")
                && new File(context.getCacheDir(), CACHE).equals(file.getParentFile());
    }

    static Intent installer(Context context, File file) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".updatefiles", file);
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setClipData(ClipData.newRawUri("简应用更新", uri));
        return intent;
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static String sha256(File file, long max) throws IOException {
        MessageDigest digest = digest();
        try (InputStream in = new FileInputStream(file)) { copy(in, null, max, digest); }
        return hex(digest.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) text.append(Character.forDigit((b & 0xff) >> 4, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static long copy(InputStream in, java.io.OutputStream out, long max, MessageDigest digest) throws IOException {
        long total = 0;
        byte[] buffer = new byte[64 * 1024];
        for (int n; (n = in.read(buffer)) != -1;) {
            ApkDelta.checkInterrupted();
            if (n > max - total) throw new IOException("更新文件超过清单允许的大小。");
            total += n;
            if (out != null) out.write(buffer, 0, n);
            if (digest != null) digest.update(buffer, 0, n);
        }
        return total;
    }

    private static HttpURLConnection open(String address) throws IOException {
        return open(address, false);
    }

    private static HttpURLConnection open(String address, boolean feed) throws IOException {
        URL url = new URL(address);
        for (int i = 0; i < 6; i++) {
            ApkDelta.checkInterrupted();
            String host = url.getHost();
            boolean contentsApi = feed && url.toString().equals(AppUpdateFeed.API_URL);
            if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443)
                    || !(host.equals("jian.sugardot.top") || host.equals("github.com") || host.equals("raw.githubusercontent.com")
                    || host.equals("release-assets.githubusercontent.com") || host.equals("objects.githubusercontent.com")
                    || contentsApi)) {
                throw new IOException("更新地址不属于官方发布渠道。");
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(feed ? 4_000 : 10_000);
            connection.setReadTimeout(feed ? 8_000 : 25_000);
            connection.setUseCaches(false);
            if (contentsApi) {
                connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
                connection.setRequestProperty("User-Agent", "JianApp-Update");
            }
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("下载跳转无效。");
                    url = new URL(url, location);
                    connection.disconnect();
                } else if (status == 200) {
                    return connection;
                } else {
                    throw new IOException(status == 404 ? "更新文件尚未发布。" : "暂时无法提供更新（" + status + "）。");
                }
            } catch (IOException failure) {
                connection.disconnect();
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("更新已取消。");
                throw failure;
            }
        }
        throw new IOException("下载跳转次数过多。");
    }

    private static InputStream body(HttpURLConnection connection) throws IOException { return connection.getInputStream(); }
}

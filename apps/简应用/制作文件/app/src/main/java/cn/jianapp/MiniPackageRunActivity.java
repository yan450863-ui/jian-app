// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.ConsoleMessage;
import android.webkit.GeolocationPermissions;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;
import android.widget.LinearLayout;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Restricted WebView runner for a verified schema-3 package. */
public final class MiniPackageRunActivity extends Activity {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static boolean profileReady;
    private static final String CSP = "default-src 'self' data:; script-src 'self'; "
            + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; media-src 'self'; "
            + "font-src 'self' data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; "
            + "object-src 'none'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'";

    private WebView web;
    private LinearLayout root;
    private boolean failed, errorPending, ready, resumed;
    private record Opened(ZipFile zip, MiniPackage.Info info, String origin, boolean legacyStorage) { }
    private Opened pending;
    private Runnable whenResumed;
    private ZipFile zip;
    private MiniPackage.Info info;
    private File previewFile;
    private String origin;
    private String runId;
    private boolean preview;

    static Intent intent(Context context, String id) {
        return new Intent(context, MiniPackageRunActivity.class).setData(Uri.parse("jianapp://mini/" + id))
                .putExtra("id", id);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ToolUi.window(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ToolUi.BG);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right,
                    Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom));
            return insets;
        });
        setContentView(root);
        ToolUi.header(this, root, "小应用");
        preview = getIntent().getBooleanExtra("preview", false);
        runId = getIntent().getStringExtra("runId");
        if (preview) {
            String path = getIntent().getStringExtra("file");
            File candidate = path == null ? null : new File(path);
            if (candidate == null || !MiniGateway.isPreviewName(candidate.getName())
                    || !new File(getNoBackupFilesDir(), "mini-v3").equals(candidate.getParentFile())) {
                fail("预览文件不可用，请重新预览");
                return;
            }
            previewFile = candidate;
        }
        reportRun("starting", "正在打开小应用");
        final Intent request = new Intent(getIntent());
        IO.execute(() -> {
            try {
                Opened result = openPackage(request);
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || failed) { closeZip(result.zip); return; }
                    pending = result;
                    startWhenVisible();
                });
            } catch (MiniPackage.Failure failure) {
                runOnUiThread(() -> fail(failure.getMessage()));
            } catch (Exception failure) {
                runOnUiThread(() -> fail(preview ? "预览文件不可用，请重新预览" : "小应用无法打开，请返回后重新检查安装包"));
            }
        });
    }

    private void startWhenVisible() {
        if (!resumed || isFinishing() || isDestroyed() || failed) return;
        if (whenResumed != null) {
            Runnable next = whenResumed;
            whenResumed = null;
            next.run();
            return;
        }
        if (pending == null) return;
        zip = pending.zip;
        info = pending.info;
        origin = pending.origin;
        boolean legacyStorage = pending.legacyStorage;
        pending = null;
        try {
            prepareProfile();
            String title = preview ? "预览 · " + info.name : info.name;
            setTitle(title);
            // Keep the original toolbar and its back action even if the app is named 简应用.
            LinearLayout toolbar = root.findViewWithTag("jian-toolbar");
            if (toolbar != null && toolbar.getChildAt(1) instanceof android.widget.TextView label) label.setText(title);
            if (legacyStorage) {
                MiniLegacyStorage.isEmpty(this, origin, empty ->
                        onVisible(() -> {
                            if ("true".equals(empty)) askImport();
                            else if ("false".equals(empty)) launchCurrent();
                            else fail("无法检查本地数据，请返回后重试");
                        }));
            } else launchPage();
        } catch (RuntimeException unavailable) {
            fail("小应用无法启动，请检查系统 WebView");
        }
    }

    private void onVisible(Runnable next) {
        if (isFinishing() || isDestroyed() || failed) return;
        whenResumed = next;
        startWhenVisible();
    }

    private void launchPage() {
        try { createWebView(root); }
        catch (RuntimeException unavailable) { fail("小应用无法启动，请检查系统 WebView"); }
    }

    // An update, removal or link change may have happened while the user was deciding.
    private void launchCurrent() {
        Context app = getApplicationContext();
        String id = info.id, hash = getIntent().getStringExtra("sha256");
        int version = info.version;
        IO.execute(() -> {
            Bundle current = legacyCall(app, MiniGateway.RESOLVE, id, null);
            boolean same = current != null && hash.equals(current.getString("sha256"))
                    && version == current.getInt("version") && (runId == null || linkedEnabled());
            runOnUiThread(() -> onVisible(() -> {
                if (same) launchPage();
                else fail("程序或授权已变化，请返回后重新打开");
            }));
        });
    }

    private void askImport() {
        new AlertDialog.Builder(this).setTitle("导入“" + info.name + "”的旧版数据？")
                .setMessage("仅复制旧版网页本地存储，可能包含之前预览时的数据。原件保留。直接打开后若写入了新数据，将无法再导入。")
                .setPositiveButton("导入并打开", (d, w) -> readLegacy())
                .setNegativeButton("直接打开", (d, w) -> onVisible(this::launchCurrent))
                .setOnCancelListener(d -> finish()).show();
    }

    private void readLegacy() {
        Context app = getApplicationContext();
        String id = info.id;
        Bundle keys = new Bundle();
        keys.putInt("version", info.version);
        keys.putString("sha256", getIntent().getStringExtra("sha256"));
        IO.execute(() -> {
            Bundle response = legacyCall(app, MiniGateway.LEGACY_READ, id, keys);
            runOnUiThread(() -> onVisible(() -> {
                if (response == null || !"ok".equals(response.getString("code"))) {
                    fail(response != null && "limit_exceeded".equals(response.getString("code"))
                            ? "旧数据超过 256 KiB，未导入。原件仍保留。" : "无法读取旧版数据，原件仍保留。请返回后重试。");
                    return;
                }
                MiniLegacyStorage.importIntoEmpty(this, origin, response.getByteArray("snapshot"), value -> {
                    if ("true".equals(value)) {
                        IO.execute(() -> legacyCall(app, MiniGateway.LEGACY_DONE, id, keys));
                        onVisible(this::launchCurrent);
                    } else onVisible(() -> fail("false".equals(value) ? "已有新数据，未覆盖。请重新打开。"
                            : "无法完成导入，旧版原件仍保留。请返回后重试。"));
                });
            }));
        });
    }

    private static Bundle legacyCall(Context app, String method, String id, Bundle keys) {
        try { return app.getContentResolver().call(providerUri(app), method, id, keys); }
        catch (RuntimeException unavailable) { return null; }
    }

    private boolean linkedEnabled() {
        try {
            Bundle status = getContentResolver().call(Uri.parse("content://" + getPackageName() + ".multiapp"),
                    "status", null, null);
            return status != null && status.getInt("schemaVersion") == 1 && status.getBoolean("enabled");
        } catch (RuntimeException unavailable) { return false; }
    }

    private void prepareProfile() {
        if (Build.VERSION.SDK_INT < 28) throw new IllegalStateException("需要 Android 9 或更高版本");
        if (!ApplicationProcess.isMiniRunner()) throw new SecurityException("小应用必须在独立进程中运行");
        if (!profileReady) {
            WebView.setDataDirectorySuffix("jian_mini_apps");
            profileReady = true;
        }
    }

    private Opened openPackage(Intent request) throws Exception {
        String id = request.getStringExtra("id");
        if (!PersonalModule.validId(id)) throw new IOException("小应用标识无效");
        if (runId != null && !linkedEnabled()) throw new MiniPackage.Failure("link_disabled", "多应用联通已关闭");
        String hash = request.getStringExtra("sha256");
        int version = request.getIntExtra("version", -1);
        File file = previewFile;
        String expectedManifest = null;
        boolean legacyStorage = false;
        String shareSpace = "";
        if (!preview) {
            Bundle resolved = getContentResolver().call(providerUri(this), MiniGateway.RESOLVE, id, null);
            if (resolved == null || !"ok".equals(resolved.getString("code")))
                throw new MiniPackage.Failure("storage_error", "程序不可用，请返回模块管理器重新检查");
            MiniPackage.require(hash != null && hash.equals(resolved.getString("sha256"))
                    && version == resolved.getInt("version"), "version_conflict", "程序已更新，请返回后重新打开");
            file = new File(resolved.getString("file"));
            expectedManifest = resolved.getString("manifest");
            legacyStorage = resolved.getBoolean("legacyStorage");
            shareSpace = resolved.getString("shareSpace", "");
        }
        MiniPackage.require(hash != null && hash.equals(MiniPackage.hash(file, MiniPackage.MAX)),
                "hash_mismatch", "程序包校验失败，请重新检查安装包");
        ZipFile opened = new ZipFile(file);
        try {
            String manifest = MiniPackage.readManifest(opened);
            MiniPackage.valid(preview || manifest.equals(expectedManifest), "程序清单与安装记录不符");
            MiniPackage.Info parsed = new MiniPackage.Info(manifest);
            parsed.requireRunnable();
            MiniPackage.valid(parsed.id.equals(id) && parsed.version == version && opened.getEntry(parsed.entry) != null,
                    "程序版本、标识或入口无效");
            if (runId != null && !linkedEnabled()) throw new MiniPackage.Failure("link_disabled", "多应用联通已关闭");
            String host = preview ? "preview-" + UUID.randomUUID()
                    : !shareSpace.isEmpty() ? "local-" + sha256(id + ":" + shareSpace).substring(0, 32)
                    : "mini-" + sha256(id).substring(0, 32);
            return new Opened(opened, parsed, "https://" + host + ".jian.local", legacyStorage);
        } catch (Exception failure) {
            closeZip(opened);
            throw failure;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView(LinearLayout root) {
        WebView view = new WebView(this);
        web = view;
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(info.capabilities.contains("storage"));
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSafeBrowsingEnabled(true);
        settings.setGeolocationEnabled(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        WebView.setWebContentsDebuggingEnabled(false);
        CookieManager.getInstance().setAcceptCookie(false);
        view.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage message) {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) showRuntimeError();
                return true;
            }
            @Override public boolean onJsAlert(WebView v, String url, String message, android.webkit.JsResult result) {
                result.cancel(); return true;
            }
            @Override public boolean onJsConfirm(WebView v, String url, String message, android.webkit.JsResult result) {
                result.cancel(); return true;
            }
            @Override public boolean onJsPrompt(WebView v, String url, String message, String value,
                    android.webkit.JsPromptResult result) {
                result.cancel(); return true;
            }
            @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
            @Override public void onGeolocationPermissionsShowPrompt(String requestOrigin,
                    GeolocationPermissions.Callback callback) {
                callback.invoke(requestOrigin, false, false);
            }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                callback.onReceiveValue(null); return true;
            }
        });
        view.setDownloadListener((url, userAgent, disposition, mimeType, length) -> { });
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (!isOwnOrigin(uri)) return true;
                String path = pathFor(uri);
                return path == null || !("/".equals(path) || info.pages.contains(path.substring(1)));
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                if (!"GET".equals(request.getMethod()) || !isOwnOrigin(request.getUrl())) return blocked();
                String path = pathFor(request.getUrl());
                if (path == null) return blocked();
                if ("/".equals(path)) path = "/" + info.entry;
                String resource = path.substring(1);
                if (!MiniPackage.pathOk(resource) || !info.files.contains(resource)) return blocked();
                try {
                    ZipEntry entry = zip.getEntry(resource);
                    if (entry == null || entry.isDirectory()) return blocked();
                    String mime = mimeType(resource);
                    String charset = mime.startsWith("text/") || mime.endsWith("+xml")
                            || mime.equals("application/javascript") || mime.equals("application/json")
                            ? "UTF-8" : null;
                    Map<String, String> headers = new HashMap<>();
                    headers.put("X-Content-Type-Options", "nosniff");
                    headers.put("Cache-Control", "no-store");
                    headers.put("Referrer-Policy", "no-referrer");
                    if ("text/html".equals(mime)) headers.put("Content-Security-Policy", CSP);
                    return new WebResourceResponse(mime, charset, 200, "OK", headers,
                            zip.getInputStream(entry));
                } catch (Exception unavailable) {
                    return blocked();
                }
            }

            @Override public void onReceivedError(WebView v, WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                if (v == web && request.isForMainFrame()) showRuntimeError();
            }

            @Override public void onReceivedHttpError(WebView v, WebResourceRequest request,
                    WebResourceResponse response) {
                if (v == web && request.isForMainFrame()) showRuntimeError();
            }

            @Override public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                if (v == web && !ready && !errorPending && !failed && url != null) {
                    Uri uri = Uri.parse(url);
                    if (isOwnOrigin(uri) && ("/" + info.entry).equals(pathFor(uri))) {
                        ready = true;
                        reportRun("ready", "小应用已打开");
                    }
                }
            }

            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail detail) {
                if (v == web) {
                    closeWebView();
                    showRuntimeError();
                }
                return true;
            }
        });

        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        view.resumeTimers();
        view.loadUrl(origin + "/" + info.entry);
    }

    private boolean isOwnOrigin(Uri uri) {
        if (uri == null || uri.getUserInfo() != null || !"https".equals(uri.getScheme())
                || !originHost().equals(uri.getHost())) return false;
        return uri.getPort() == -1 || uri.getPort() == 443;
    }

    private String originHost() { return Uri.parse(origin).getHost(); }

    private String pathFor(Uri uri) {
        String path = uri.getPath();
        if (path == null || !path.startsWith("/")) return null;
        return path;
    }

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    }

    private static String mimeType(String path) {
        String extension = MimeTypeMap.getFileExtensionFromUrl(path).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        if (mime != null) return mime;
        switch (extension) {
            case "js": case "mjs": return "application/javascript";
            case "json": return "application/json";
            case "svg": return "image/svg+xml";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            case "vtt": return "text/vtt";
            default: return "application/octet-stream";
        }
    }

    private void showRuntimeError() {
        // Do not destroy the WebView inside a WebChromeClient callback.
        if (failed || errorPending || isDestroyed() || isFinishing()) return;
        errorPending = true;
        reportRun("error", "小应用已停止，请返回后重试");
        root.post(() -> fail("小应用已停止，请返回后重试"));
    }

    private void fail(String message) {
        if (failed || isFinishing() || isDestroyed()) return;
        failed = true;
        if (!errorPending) reportRun("error", message);
        closeWebView();
        closePackage();
        View status = ToolUi.status(this, message);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, root, status, 12);
    }

    private void closeWebView() {
        if (web == null) return;
        WebView view = web;
        web = null;
        root.removeView(view);
        view.destroy();
    }

    private void closePackage() {
        if (pending != null) closeZip(pending.zip);
        pending = null;
        closeZip(zip);
        zip = null;
    }

    private static void closeZip(ZipFile opened) {
        try { if (opened != null) opened.close(); } catch (IOException ignored) { }
    }

    private static Uri providerUri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".webmodules");
    }

    private void reportRun(String state, String detail) {
        if (runId == null) return;
        String receipt = runId;
        Context app = getApplicationContext();
        Bundle values = new Bundle();
        values.putString("id", getIntent().getStringExtra("id"));
        values.putInt("version", getIntent().getIntExtra("version", -1));
        values.putBoolean("preview", preview);
        values.putString("state", state);
        values.putString("detail", detail);
        IO.execute(() -> {
            try { app.getContentResolver().call(providerUri(app), MiniGateway.REPORT, receipt, values); }
            catch (RuntimeException unavailable) { /* The program can still run locally. */ }
        });
    }

    private static String sha256(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder(digest.length * 2);
        for (byte b : digest) out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return out.toString();
    }

    @Override protected void onPause() {
        resumed = false;
        if (web != null) { web.onPause(); web.pauseTimers(); }
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (web != null) { web.resumeTimers(); web.onResume(); }
        startWhenVisible();
    }

    @Override protected void onDestroy() {
        if (isFinishing() && !failed && !errorPending) reportRun("closed", "小应用已关闭");
        closeWebView();
        closePackage();
        if (preview) {
            if (profileReady && origin != null) WebStorage.getInstance().deleteOrigin(origin);
            File temporary = previewFile;
            if (temporary != null && !isChangingConfigurations()) IO.execute(temporary::delete);
        }
        super.onDestroy();
    }

    private static final class ApplicationProcess {
        static boolean isMiniRunner() {
            return Build.VERSION.SDK_INT >= 28 && android.app.Application.getProcessName().endsWith(":mini_web");
        }
    }
}

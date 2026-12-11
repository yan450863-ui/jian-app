package cn.jianapp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.CookieManager;
import android.webkit.ConsoleMessage;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.View;
import android.view.WindowInsets;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Private runner in a separate process/WebView profile. No Android JavaScript bridge. */
public final class PersonalModuleRunActivity extends Activity {
    private static final String DATA = "definition";
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src data:; connect-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; "
            + "form-action 'none'; base-uri 'none'; frame-ancestors 'none'";
    // Run before all user code. These APIs are not part of the offline module runtime.
    private static final String GUARD = "for (const k of ['RTCPeerConnection','webkitRTCPeerConnection',"
            + "'WebTransport','WebSocket','EventSource','Worker','SharedWorker','open']) {"
            + "try { Object.defineProperty(window,k,{value:undefined,writable:false,configurable:false}); } catch (_) {} }";
    private static boolean separateProfile;
    private WebView web;
    private LinearLayout body;
    private TextView errorState;

    static Intent intent(Context context, PersonalModule module, boolean linked) {
        return new Intent(context, PersonalModuleRunActivity.class)
                .setData(new Uri.Builder().scheme("jian-module").authority(linked ? "linked" : "local").appendPath(module.id).build())
                .putExtra(DATA, module.bytes());
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setBackgroundColor(ToolUi.BG);
        ToolUi.window(this);
        if (Build.VERSION.SDK_INT >= 35) body.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
            v.setPadding(bars.left, bars.top, bars.right, bottom);
            return insets;
        });
        setContentView(body);
        ToolUi.header(this, body, "模块运行台");
        if (Build.VERSION.SDK_INT < 28) { showError("网页模块需要 Android 9 或更高版本"); return; }
        Uri link = getIntent().getData();
        if (link != null && "linked".equals(link.getHost()) && !linkedEnabled()) {
            showError("多应用联通已关闭"); return;
        }
        try {
            byte[] payload = getIntent().getByteArrayExtra(DATA);
            if (payload == null) throw new IOException("没有模块程序");
            PersonalModule module = PersonalModule.parse(payload);
            if (link == null || !module.id.equals(link.getLastPathSegment())) throw new IOException("模块标识不符");
            if (!android.app.Application.getProcessName().endsWith(":module_web"))
                throw new SecurityException("The runner must use its own WebView process");
            if (!separateProfile) {
                WebView.setDataDirectorySuffix("jian_web_modules");
                separateProfile = true;
            }
            setTitle(module.name);
            WebView.setWebContentsDebuggingEnabled(false);
            WebView view = new WebView(this);
            web = view;
            CookieManager.getInstance().setAcceptCookie(false);
            WebSettings settings = view.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setBlockNetworkLoads(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setAllowFileAccessFromFileURLs(false);
            settings.setAllowUniversalAccessFromFileURLs(false);
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            settings.setSupportMultipleWindows(false);
            settings.setJavaScriptCanOpenWindowsAutomatically(false);
            settings.setGeolocationEnabled(false);
            settings.setMediaPlaybackRequiresUserGesture(true);
            settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
            view.setDownloadListener((url, ua, disposition, mime, bytes) -> {});
            view.setWebChromeClient(new WebChromeClient() {
                @Override public boolean onConsoleMessage(ConsoleMessage message) {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) showError("程序运行出错，可返回恢复上一版");
                    });
                    return true;
                }
                @Override public boolean onJsAlert(WebView v, String url, String message, android.webkit.JsResult result) {
                    result.cancel(); return true;
                }
                @Override public boolean onJsConfirm(WebView v, String url, String message, android.webkit.JsResult result) {
                    result.cancel(); return true;
                }
                @Override public boolean onJsPrompt(WebView v, String url, String message, String value, android.webkit.JsPromptResult result) {
                    result.cancel(); return true;
                }
                @Override public void onPermissionRequest(PermissionRequest request) { request.deny(); }
                @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                    callback.invoke(origin, false, false);
                }
                @Override public boolean onShowFileChooser(WebView view, android.webkit.ValueCallback<Uri[]> cb, FileChooserParams params) {
                    cb.onReceiveValue(null); return true;
                }
            });
            final String origin = module.origin();
            view.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                    Uri url = request.getUrl();
                    return !request.isForMainFrame() || !"/".equals(pathFor(origin, url));
                }
                @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                    if (!"GET".equals(request.getMethod())) return blocked();
                    String route = pathFor(origin, request.getUrl());
                    if (route == null) return blocked();
                    switch (route) {
                        case "/": return request.isForMainFrame() ? resource("text/html", document(module)) : blocked();
                        case "/app.css": return resource("text/css", module.css);
                        case "/app.js": return resource("application/javascript", module.js);
                        case "/guard.js": return resource("application/javascript", GUARD);
                        default: return blocked();
                    }
                }
                @Override public void onReceivedError(WebView v, WebResourceRequest request, android.webkit.WebResourceError error) {
                    if (request.isForMainFrame() && web == v) {
                        closeWeb();
                        showError("网页模块未能加载，请检查 Android System WebView。");
                    }
                }
                @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                    closeWeb();
                    showError("模块已停止。请返回模块列表后重试或恢复上一版。");
                    return true;
                }
            });
            body.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
            view.loadUrl(origin + "/");
        } catch (IOException | RuntimeException error) {
            closeWeb();
            showError("无法在受限环境打开网页模块");
        }
    }

    static String pathFor(String origin, Uri u) {
        if (!"https".equals(u.getScheme()) || u.getHost() == null || u.getUserInfo() != null || u.getPort() != -1
                || !origin.equals("https://" + u.getHost()) || u.getEncodedQuery() != null) return null;
        return u.getEncodedPath();
    }

    // The runner has a separate process: read the main process instead of stale SharedPreferences.
    private boolean linkedEnabled() {
        try {
            Bundle state = getContentResolver().call(Uri.parse("content://" + getPackageName() + ".multiapp"),
                    "status", null, null);
            return state != null && state.getInt("schemaVersion") == 1 && state.getBoolean("enabled", false);
        } catch (RuntimeException unavailable) { return false; }
    }

    private static String document(PersonalModule module) {
        return "<!doctype html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<script src=\"/guard.js\"></script><link rel=\"stylesheet\" href=\"/app.css\">"
                + "<script defer src=\"/app.js\"></script></head><body>" + module.html + "</body></html>";
    }

    private static WebResourceResponse resource(String type, String content) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Security-Policy", CSP);
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Cache-Control", "no-store");
        headers.put("Referrer-Policy", "no-referrer");
        headers.put("X-DNS-Prefetch-Control", "off");
        return new WebResourceResponse(type, "UTF-8", 200, "OK", headers,
                new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }
    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                java.util.Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private void showError(String message) {
        if (errorState == null) {
            errorState = ToolUi.status(this, message);
            errorState.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(errorState, 1, new LinearLayout.LayoutParams(-1, -2));
        }
        errorState.setText(message);
    }
    private void closeWeb() {
        if (web == null) return;
        WebView view = web; web = null; body.removeView(view); view.destroy();
    }
    @Override protected void onPause() { if (web != null) { web.onPause(); web.pauseTimers(); } super.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) { web.resumeTimers(); web.onResume(); } }
    @Override protected void onDestroy() { closeWeb(); super.onDestroy(); }
}

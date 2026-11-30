// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import cn.jianapp.downloader.Downloads;
import cn.jianui.JianUi;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Presents each provider's own share page and hands off its file download only after confirmation. */
public final class CloudShareActivity extends Activity {
    private Set<String> enabledProviders;
    private EditText input;
    private TextView status, webStatus, codeButton;
    private ScrollView form;
    private LinearLayout browser;
    private FrameLayout webFrame;
    private ProgressBar loading;
    private WebView web;
    private WebView popup;
    private CloudShareLinks.Share share;
    private androidx.appcompat.app.AlertDialog confirmation;

    @Override protected void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        try { enabledProviders = readProviders(); }
        catch (Exception invalid) {
            LinearLayout page = ToolUi.page(this, "网盘解析");
            ToolUi.add(this, page, ToolUi.status(this, "请在模块管理器导入或更新网盘解析 ZIP。"), 0);
            return;
        }
        LinearLayout root = JianUi.root(this);
        root.addView(JianUi.toolbar(this, "网盘解析", this::onBackPressed));
        form = new ScrollView(this);
        form.setFillViewport(true);
        LinearLayout body = JianUi.content(this);
        form.addView(body, new ScrollView.LayoutParams(-1, -2));
        root.addView(form, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView label = ToolUi.text(this, "分享链接", 16);
        input = ToolUi.input(this, "粘贴链接或分享文字");
        input.setId(View.generateViewId());
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8192)});
        label.setLabelFor(input.getId());
        ToolUi.add(this, body, label, 0);
        ToolUi.add(this, body, input, 6);
        ToolUi.add(this, body, ToolUi.subtitle(this, "夸克 · UC · 迅雷 · 139 · 123 · 115"), 8);
        ToolUi.add(this, body, ToolUi.primary(this, "打开分享", this::openShare), 16);
        status = ToolUi.status(this, "");
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, body, status, 12);

        browser = new LinearLayout(this);
        browser.setOrientation(LinearLayout.VERTICAL);
        browser.setVisibility(View.GONE);
        root.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));
        codeButton = ToolUi.button(this, "复制提取码", this::copyCode);
        browser.addView(codeButton, new LinearLayout.LayoutParams(-1, -2));
        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setIndeterminate(true);
        browser.addView(loading, new LinearLayout.LayoutParams(-1, ToolUi.dp(this, 4)));
        webStatus = ToolUi.status(this, "");
        webStatus.setVisibility(View.GONE);
        webStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        browser.addView(webStatus, new LinearLayout.LayoutParams(-1, -2));
        webFrame = new FrameLayout(this);
        browser.addView(webFrame, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Set<String> readProviders() throws Exception {
        try (InputStream in = ModuleDataStore.asset(this, "cloudshare", "providers.json")) {
            var config = new JSONObject(new String(ModuleDataStore.read(in, 4096), StandardCharsets.UTF_8));
            if (config.getInt("format") != 1) throw new IllegalArgumentException();
            JSONArray list = config.getJSONArray("providers");
            Set<String> keys = new HashSet<>();
            for (int index = 0; index < list.length(); index++) {
                String key = list.getString(index);
                if (java.util.Arrays.stream(CloudShareLinks.Provider.values()).noneMatch(provider -> provider.key.equals(key)) || !keys.add(key)) {
                    throw new IllegalArgumentException();
                }
            }
            if (keys.isEmpty()) throw new IllegalArgumentException();
            return Set.copyOf(keys);
        }
    }

    private void openShare() {
        share = CloudShareLinks.parse(input.getText().toString(), enabledProviders);
        if (share == null) {
            status.setText("请粘贴支持的网盘分享链接。");
            status.setVisibility(View.VISIBLE);
            return;
        }
        status.setVisibility(View.GONE);
        android.view.inputmethod.InputMethodManager ime = getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
        try {
            web = createWebView();
            webFrame.addView(web, new FrameLayout.LayoutParams(-1, -1));
            form.setVisibility(View.GONE);
            browser.setVisibility(View.VISIBLE);
            codeButton.setVisibility(share.code().isEmpty() ? View.GONE : View.VISIBLE);
            webMessage("");
            loading.setVisibility(View.VISIBLE);
            web.loadUrl(share.uri().toASCIIString());
        } catch (RuntimeException unavailable) {
            returnToForm();
            status.setText("系统网页组件不可用。");
            status.setVisibility(View.VISIBLE);
        }
    }

    private WebView createWebView() {
        WebView view = new WebView(this);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setSupportMultipleWindows(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false);
        view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView current, WebResourceRequest request) {
                URI target = CloudShareLinks.parseUri(request.getUrl().toString());
                if (!request.isForMainFrame()) return !CloudShareLinks.webUrl(target);
                if (share.provider().owns(target)) return false;
                showUnsupportedNavigation(target, request.hasGesture());
                return true;
            }

            @Override public void onPageStarted(WebView current, String url, android.graphics.Bitmap favicon) {
                URI target = CloudShareLinks.parseUri(url);
                if (!share.provider().owns(target)) {
                    current.stopLoading();
                    showUnsupportedNavigation(target, false);
                } else {
                    webMessage("");
                    loading.setVisibility(View.VISIBLE);
                }
            }

            @Override public void onPageFinished(WebView current, String url) { loading.setVisibility(View.INVISIBLE); }

            @Override public void onReceivedError(WebView current, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) webMessage("网页加载失败，请返回后重试。");
            }

            @Override public boolean onRenderProcessGone(WebView current, android.webkit.RenderProcessGoneDetail detail) {
                returnToForm();
                status.setText("网页组件已关闭，请重新打开分享。");
                status.setVisibility(View.VISIBLE);
                return true;
            }
        });
        view.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView source, boolean dialog, boolean gesture, android.os.Message message) {
                if (!gesture || popup != null || message == null || !(message.obj instanceof WebView.WebViewTransport transport)) return false;
                popup = createWebView();
                webFrame.addView(popup, new FrameLayout.LayoutParams(-1, -1));
                transport.setWebView(popup);
                message.sendToTarget();
                return true;
            }

            @Override public void onCloseWindow(WebView window) { if (window == popup) closePopup(); }
        });
        view.setDownloadListener((url, ua, disposition, mime, length) -> confirmDownload(view, url, ua, disposition, mime));
        return view;
    }

    private void showUnsupportedNavigation(URI target, boolean gesture) {
        loading.setVisibility(View.INVISIBLE);
        if (!CloudShareLinks.webUrl(target)) {
            webMessage("网盘要求在官方客户端处理此操作。");
            return;
        }
        if (!gesture) {
            webMessage("网盘跳转到外部站点。可返回并重试。");
            return;
        }
        if (confirmation != null) return;
        confirmation = new MaterialAlertDialogBuilder(this).setTitle("在浏览器打开网页？")
                .setMessage(target.getHost()).setPositiveButton("打开", (dialog, which) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target.toASCIIString()))); }
                    catch (android.content.ActivityNotFoundException unavailable) { webMessage("找不到可用的浏览器。"); }
                }).create();
        confirmation.setOnDismissListener(dialog -> confirmation = null);
        confirmation.show();
    }

    private void confirmDownload(WebView source, String url, String userAgent, String disposition, String mime) {
        if (share == null || isFinishing() || isDestroyed() || confirmation != null) return;
        URI target = CloudShareLinks.parseUri(url);
        URI page = CloudShareLinks.parseUri(source.getUrl());
        if (!share.provider().owns(page) || !CloudShareLinks.webUrl(target)) {
            webMessage("此下载由网页或官方客户端处理，无法交给简下载器。");
            return;
        }
        String name = android.webkit.URLUtil.guessFileName(url, disposition, mime);
        String safeName = name.replaceAll("[\\p{Cc}\\p{Cf}/\\\\]", "_").trim();
        String preferred = safeName.isEmpty() ? "download" : safeName.substring(0, Math.min(160, safeName.length()));
        confirmation = new MaterialAlertDialogBuilder(this).setTitle("交给简下载器？")
                .setMessage(preferred + "\n" + target.getHost())
                .setPositiveButton("下载", (dialog, which) -> enqueue(target, page, preferred, userAgent)).create();
        confirmation.setOnDismissListener(dialog -> confirmation = null);
        confirmation.show();
    }

    private void enqueue(URI target, URI page, String filename, String userAgent) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (userAgent != null && !userAgent.isBlank()) headers.put("User-Agent", userAgent);
        if (share.provider().owns(target)) {
            headers.put("Referer", "https://" + page.getHost() + "/");
            String cookies = CookieManager.getInstance().getCookie(target.toASCIIString());
            if (cookies != null && !cookies.isBlank()) headers.put("Cookie", cookies);
        }
        try { Downloads.get(this).enqueue(target.toASCIIString(), filename, headers, false); }
        catch (RuntimeException failure) {
            webMessage("无法加入下载列表，请检查下载设置后重试。");
            return;
        }
        webMessage("已加入简下载器。");
        Downloads.open(this);
    }

    private void copyCode() {
        if (share == null || share.code().isEmpty()) return;
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText("网盘提取码", share.code());
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "已复制提取码", Toast.LENGTH_SHORT).show();
    }

    private void webMessage(String text) {
        webStatus.setText(text);
        webStatus.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (popup != null) { closePopup(); return; }
        if (web == null) { super.onBackPressed(); return; }
        if (web.canGoBack()) web.goBack(); else returnToForm();
    }

    private void returnToForm() {
        closePopup();
        WebView previous = web;
        web = null;
        dispose(previous);
        if (browser != null) browser.setVisibility(View.GONE);
        if (form != null) form.setVisibility(View.VISIBLE);
    }

    private void closePopup() {
        WebView previous = popup;
        popup = null;
        dispose(previous);
    }

    private static void dispose(WebView view) {
        if (view == null) return;
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
        view.stopLoading();
        view.setDownloadListener(null);
        view.destroy();
    }

    @Override protected void onDestroy() {
        if (confirmation != null) confirmation.dismiss();
        returnToForm();
        super.onDestroy();
    }
}

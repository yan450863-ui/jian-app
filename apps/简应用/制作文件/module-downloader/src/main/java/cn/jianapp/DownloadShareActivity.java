package cn.jianapp;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collections;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import cn.jianapp.downloader.Downloads;

/** Confirmation screen for links shared by a browser or another application. */
public final class DownloadShareActivity extends Activity {
    private static final int NOTIFICATION_REQUEST = 7312;
    private static final Pattern HTTP_URL = Pattern.compile("https?://[^\\s]+",
            Pattern.CASE_INSENSITIVE);
    private static final String TRAILING_PUNCTUATION = ".,;:!?)]}>\"'，。；：！？）】》";

    private String sourceUrl;
    private EditText nameInput;
    private CheckBox hlsInput;
    private TextView status;
    private TextView startButton;
    private boolean notificationPermissionRequested;
    private DownloadNameSuggestion nameSuggestion;
    private String suggestedName;
    private String sourceReferer;
    private boolean sourceHls;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try{sourceUrl = extractSourceUrl(getIntent());}catch(RuntimeException ignored){sourceUrl=null;}
        try {
            Intent intent = getIntent();
            String name = intent.getStringExtra(Intent.EXTRA_TITLE);
            if (name != null && !name.isBlank() && name.length() <= 240
                    && !name.matches("(?s).*[\\p{Cc}\\p{Cf}<>:\"/\\\\|?*].*")
                    && !name.equals(".") && !name.equals("..")) suggestedName = name.trim();
            String mime = intent.getType();
            sourceHls = mime != null && mime.toLowerCase(Locale.ROOT).matches("(?:application|audio|video)/(?:vnd\\.apple\\.mpegurl|x-mpegurl|mpegurl)");
            Object referrer = intent.getParcelableExtra(Intent.EXTRA_REFERRER);
            if (referrer instanceof Uri) sourceReferer = validHttpUrl((Uri) referrer);
        } catch (RuntimeException ignored) { suggestedName = null; sourceReferer = null; sourceHls = false; }
        buildUi();
    }

    private void buildUi() {
        LinearLayout page = ToolUi.page(this, "下载链接");
        Context theme = DownloadUi.theme(this);
        LinearLayout sourceCard = DownloadUi.container(this);
        ToolUi.add(this, page, sourceCard, 0);
        if (sourceUrl == null) {
            TextView unavailable = DownloadUi.heading(this, "没有可下载的链接", 16);
            unavailable.setTextColor(ToolUi.ERROR);
            ToolUi.add(this, sourceCard, unavailable, 0);
            ToolUi.add(this, sourceCard, ToolUi.subtitle(this,
                    "请返回原应用，分享完整的 HTTP 或 HTTPS 链接。"), 6);
            return;
        }
        TextView url = ToolUi.text(this, sourceUrl, 14);
        url.setSingleLine(true);
        url.setHorizontallyScrolling(true);
        url.setTextIsSelectable(true);
        android.widget.HorizontalScrollView linkScroll=new android.widget.HorizontalScrollView(this);
        linkScroll.setFillViewport(true);linkScroll.setHorizontalScrollBarEnabled(true);
        linkScroll.addView(url,new android.widget.FrameLayout.LayoutParams(-2,-2));
        ToolUi.add(this, sourceCard, linkScroll, 0);

        nameInput = ToolUi.input(this, "自动识别");
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        nameInput.setSingleLine(true);
        nameInput.setMinimumHeight(ToolUi.dp(this, 52));
        nameInput.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        nameInput.setSaveEnabled(false);
        nameInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (suggestedName != null) nameInput.setText(suggestedName);
        DownloadUi.label(this, page, "文件名（可选）", nameInput, 16);
        ToolUi.add(this, page, nameInput, 4);
        nameSuggestion=new DownloadNameSuggestion(this,page,nameInput);
        nameSuggestion.lookup(sourceUrl,0);

        hlsInput = DownloadUi.checkBox(theme, "按未加密 M3U8 下载");
        hlsInput.setChecked(sourceHls || looksLikeHls(sourceUrl));
        ToolUi.add(this, page, hlsInput, 4);
        ToolUi.add(this, page, ToolUi.subtitle(this, "不会从分享内容读取登录信息。"), 4);
        status = ToolUi.subtitle(this, "");
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, page, status, 8);
        startButton = DownloadUi.action(theme, "确认下载", "download", true, this::requestDownload);
        ToolUi.add(this, page, startButton, 12);
    }

    private void requestDownload() {
        if (sourceUrl == null || !startButton.isEnabled()) return;
        startButton.setEnabled(false);
        requestNotificationPermissionOnce();
        String requestedName = nameInput.getText().toString().trim();
        try {
            Downloads.get(this).enqueue(sourceUrl,
                    requestedName.isEmpty() ? null : requestedName,
                    sourceReferer == null ? Collections.emptyMap() : Collections.singletonMap("Referer", sourceReferer),
                    hlsInput.isChecked());
        } catch (IllegalArgumentException error) {
            showError("链接或文件名无效。");
            return;
        } catch (IllegalStateException error) {
            showError("无法启动后台下载，请稍后重试。");
            return;
        } catch (RuntimeException error) {
            showError("添加任务失败，请检查网络与存储空间。");
            return;
        }
        nameInput.setText("");
        try {
            startActivity(new Intent(this, DownloaderActivity.class));
            finish();
        } catch (RuntimeException unavailable) {
            DownloadUi.status(status, "任务已加入队列。请返回后打开下载器。", ToolUi.SUCCESS);
            startButton.setVisibility(View.GONE);
        }
    }

    @Override protected void onDestroy(){if(nameSuggestion!=null)nameSuggestion.close();super.onDestroy();}

    private void showError(String message) {
        DownloadUi.status(status, message, ToolUi.ERROR);
        startButton.setEnabled(true);
    }

    private void requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33 || notificationPermissionRequested
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        notificationPermissionRequested = true;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                NOTIFICATION_REQUEST);
    }

    private String extractSourceUrl(Intent intent) {
        if (intent == null) return null;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            return validHttpUrl(intent.getData());
        }
        if (!Intent.ACTION_SEND.equals(action)) return null;

        CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (shared == null && intent.getClipData() != null
                && intent.getClipData().getItemCount() > 0) {
            ClipData.Item item = intent.getClipData().getItemAt(0);
            shared = item.getText();
            if(shared==null&&item.getUri()!=null)shared=item.getUri().toString();
        }
        if (shared == null||shared.length()>65536) return null;

        Matcher matcher = HTTP_URL.matcher(shared.toString());
        while (matcher.find()) {
            String candidate = trimTrailingPunctuation(matcher.group());
            String valid = validHttpUrl(Uri.parse(candidate));
            if (valid != null) return valid;
        }
        return null;
    }

    private static String validHttpUrl(Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme() == null
                ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!("http".equals(scheme) || "https".equals(scheme))
                || TextUtils.isEmpty(uri.getHost())||uri.toString().length()>32768||uri.getUserInfo()!=null) {
            return null;
        }
        return uri.toString();
    }

    private static String trimTrailingPunctuation(String value) {
        int end = value.length();
        while (end > 0 && TRAILING_PUNCTUATION.indexOf(value.charAt(end - 1)) >= 0) {
            end--;
        }
        return value.substring(0, end);
    }

    private static boolean looksLikeHls(String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        String path = uri.getPath();
        return path != null && path.toLowerCase(Locale.ROOT).endsWith(".m3u8");
    }
}

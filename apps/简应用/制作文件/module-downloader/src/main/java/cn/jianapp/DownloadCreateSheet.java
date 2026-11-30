package cn.jianapp;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.NestedScrollView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import cn.jianapp.downloader.Downloads;

/** Manual entry only. External links still use DownloadShareActivity for confirmation. */
final class DownloadCreateSheet {
    private final Activity activity;
    private final Context theme;
    private final BottomSheetDialog dialog;
    private final EditText url, name, agent, referer, cookie;
    private final CheckBox forceHls, authorized;
    private final TextView error;
    private final DownloadNameSuggestion nameSuggestion;

    DownloadCreateSheet(Activity activity, Context theme, Runnable onAdded, Runnable onDismissed) {
        this.activity = activity;
        this.theme = theme;
        dialog = new BottomSheetDialog(theme);
        NestedScrollView scroll = new NestedScrollView(theme);
        LinearLayout form = new LinearLayout(theme);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(20));
        form.setFocusableInTouchMode(true);
        scroll.addView(form, new ViewGroup.LayoutParams(-1, -2));
        // Exclude links/credentials from saved state and autofill.
        form.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        dialog.setContentView(scroll);

        View handle = new View(theme);
        handle.setBackground(ToolUi.shape(activity, ToolUi.OUTLINE_INTERACTIVE, 3, 0));
        handle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(28), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        form.addView(handle, handleParams);
        TextView title = DownloadUi.heading(activity, "新建下载", 20);
        ToolUi.add(activity, form, title, 8);

        LinearLayout linkRow = new LinearLayout(theme);
        linkRow.setGravity(Gravity.CENTER_VERTICAL);
        url = input("HTTP 或 HTTPS 链接", InputType.TYPE_TEXT_VARIATION_URI);
        url.setImeOptions(EditorInfo.IME_ACTION_NEXT | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        linkRow.addView(url, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton paste = DownloadUi.action(theme, "粘贴", null, false, this::paste);
        paste.setContentDescription("粘贴下载链接");
        LinearLayout.LayoutParams pasteParams = new LinearLayout.LayoutParams(-2, -2);
        pasteParams.setMarginStart(dp(4));
        linkRow.addView(paste, pasteParams);
        DownloadUi.label(activity, form, "下载链接", url, 8);
        ToolUi.add(activity, form, linkRow, 4);

        name = input("自动识别", InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        url.setNextFocusForwardId(name.getId());
        DownloadUi.label(activity, form, "文件名（可选）", name, 8);
        ToolUi.add(activity, form, name, 4);
        nameSuggestion=new DownloadNameSuggestion(activity,form,name);
        nameSuggestion.watch(url);
        ToolUi.add(activity, form, DownloadUi.action(theme, "开始下载", "download", true,
                () -> submit(onAdded)), 8);
        error = ToolUi.subtitle(activity, "");
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(activity, form, error, 4);

        LinearLayout advanced = new LinearLayout(theme);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        MaterialButton advancedToggle = DownloadUi.action(theme, "高级选项", "chevron_down", false, null);
        advancedToggle.setOnClickListener(v -> {
            boolean show = advanced.getVisibility() != View.VISIBLE;
            advanced.setVisibility(show ? View.VISIBLE : View.GONE);
            advancedToggle.setText(show ? "收起高级选项" : "高级选项");
            if (show) advancedToggle.setIcon(null);
            else advancedToggle.setIconResource(AppIcons.resource("chevron_down"));
            if (android.os.Build.VERSION.SDK_INT >= 30) advancedToggle.setStateDescription(show ? "已展开" : "已收起");
            if (show) expand();
        });
        ToolUi.add(activity, form, advancedToggle, 4);
        ToolUi.add(activity, form, advanced, 0);
        if (android.os.Build.VERSION.SDK_INT >= 30) advancedToggle.setStateDescription("已收起");
        forceHls = DownloadUi.checkBox(theme, "手动指定为未加密 M3U8");
        ToolUi.add(activity, advanced, forceHls, 0);
        authorized = DownloadUi.checkBox(theme, "授权使用自定义请求头");
        ToolUi.add(activity, advanced, authorized, 0);
        LinearLayout headerFields = DownloadUi.container(activity);
        headerFields.setVisibility(View.GONE);
        ToolUi.add(activity, advanced, headerFields, 0);
        ToolUi.add(activity, headerFields, ToolUi.subtitle(activity,
                "请求头只用于此链接的来源站点，不写入日志。"), 4);
        agent = input("", InputType.TYPE_TEXT_VARIATION_NORMAL);
        referer = input("", InputType.TYPE_TEXT_VARIATION_URI);
        cookie = input("", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        DownloadUi.label(activity, headerFields, "User-Agent（可选）", agent, 8);
        ToolUi.add(activity, headerFields, agent, 4);
        DownloadUi.label(activity, headerFields, "Referer（可选）", referer, 8);
        ToolUi.add(activity, headerFields, referer, 4);
        DownloadUi.label(activity, headerFields, "Cookie（仅本次任务，可选）", cookie, 8);
        ToolUi.add(activity, headerFields, cookie, 4);
        authorized.setOnCheckedChangeListener((button, checked) ->
                headerFields.setVisibility(checked ? View.VISIBLE : View.GONE));
        url.setOnFocusChangeListener((view, focused) -> { if (focused) expand(); });
        name.setOnFocusChangeListener((view, focused) -> { if (focused) expand(); });
        dialog.setOnDismissListener(ignored -> {
            nameSuggestion.close();
            url.setText(""); name.setText(""); agent.setText(""); referer.setText(""); cookie.setText("");
            onDismissed.run();
        });
        form.requestFocus();
    }

    void show() {
        dialog.getBehavior().setFitToContents(true);
        dialog.getBehavior().setSkipCollapsed(false);
        android.graphics.Rect visible = new android.graphics.Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        dialog.getBehavior().setPeekHeight((int) (visible.height() * .40f));
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_COLLAPSED);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        View sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null && sheet.getParent() instanceof View) {
            View bounds = (View) sheet.getParent();
            bounds.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (b - t != ob - ot) dialog.getBehavior().setPeekHeight((int) ((b - t) * .40f));
            });
            if (bounds.getHeight() > 0) dialog.getBehavior().setPeekHeight((int) (bounds.getHeight() * .40f));
        }
    }

    void dismiss() {
        dialog.dismiss();
    }

    private void expand() {
        if (dialog.isShowing()) dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private void paste() {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            showError("剪贴板中没有下载链接。");
            return;
        }
        ClipData.Item item = clip.getItemAt(0);
        // Read literal clipboard text only; do not resolve arbitrary content URIs.
        CharSequence pasted = item.getText();
        if (pasted == null && item.getUri() != null) pasted = item.getUri().toString();
        if (pasted != null && pasted.length() <= 32768) {
            url.setText(pasted.toString().trim());
            url.setSelection(url.length());
            DownloadUi.status(error, "", ToolUi.ERROR);
            expand();
        } else showError("剪贴板内容无法作为下载链接。");
    }

    private void submit(Runnable onAdded) {
        String rawUrl = url.getText().toString().trim();
        Uri source = Uri.parse(rawUrl);
        String scheme = source.getScheme() == null ? "" : source.getScheme().toLowerCase(Locale.ROOT);
        if (!("http".equals(scheme) || "https".equals(scheme)) || TextUtils.isEmpty(source.getHost())) {
            showError("请输入有效的 HTTP 或 HTTPS 链接。");
            url.requestFocus();
            return;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (authorized.isChecked()) {
            addHeader(headers, "User-Agent", agent);
            addHeader(headers, "Referer", referer);
            addHeader(headers, "Cookie", cookie);
            for (String value : headers.values()) {
                if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                    showError("请求信息不能包含换行。");
                    return;
                }
            }
        }
        try {
            String requested = name.getText().toString().trim();
            Downloads.get(activity).enqueue(rawUrl, requested.isEmpty() ? null : requested, headers, forceHls.isChecked());
        } catch (IllegalArgumentException failure) {
            showError("链接、文件名或请求信息无效，或任务无法保存。");
            return;
        } catch (RuntimeException failure) {
            showError("无法添加任务，请检查网络与存储空间。");
            return;
        }
        dismiss();
        onAdded.run();
    }

    private void showError(String message) {
        DownloadUi.status(error, message, ToolUi.ERROR);
        expand();
    }

    private static void addHeader(Map<String, String> headers, String key, EditText input) {
        String value = input.getText().toString().trim();
        if (!value.isEmpty()) headers.put(key, value);
    }

    private EditText input(String hint, int variation) {
        EditText field = ToolUi.input(activity, hint);
        field.setId(View.generateViewId());
        field.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        field.setSingleLine(true);
        field.setMinimumHeight(dp(52));
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setSaveEnabled(false);
        return field;
    }

    private int dp(int n) { return ToolUi.dp(activity, n); }
}

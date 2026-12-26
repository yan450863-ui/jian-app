package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.jianapp.viewer.office.OfficePreview;
import cn.jianui.JianUi;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Plain-text Office content preview. This Activity must be declared exported=false by the host. */
public final class OfficePreviewActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "office-preview"));
    private final CancellationSignal signal = new CancellationSignal();
    private volatile InputStream activeInput;
    private volatile boolean destroyed;
    private OfficePreview.Document preview;
    private Context material;
    private TextView title, status, content;
    private MaterialButton selector, previous, next, copy, edit;
    private ScrollView scroll;
    private int position;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) position = state.getInt("officePosition", 0);
        buildUi();
        Uri source = getIntent().getData();
        String name = getIntent().getStringExtra(OfficeEntry.EXTRA_NAME), mime = getIntent().getType();
        if (source == null || !"content".equals(source.getScheme()) || source.getAuthority() == null) { failed("INVALID_INPUT", "请通过文件查看器或系统文件选择器打开文档。"); return; }
        worker.execute(() -> read(source, name, mime));
    }

    private void buildUi() {
        ToolUi.window(this);
        material = new ContextThemeWrapper(this, cn.jianapp.common.R.style.Theme_JianHostMaterial);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(JianUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        toolbar.setTag("jian-toolbar");
        toolbar.addView(iconAction("back", "返回", this::onBackPressed), actionSize());
        TextView heading = new TextView(material);
        heading.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge);
        heading.setText("办公内容预览");
        heading.setTextColor(JianUi.TEXT_PRIMARY);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(iconAction("help", "使用帮助", () -> HelpActivity.open(this)), actionSize());
        root.addView(toolbar);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(JianUi.SURFACE);
        page.setPaddingRelative(dp(16), dp(12), dp(16), dp(16));
        title = new TextView(material);
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
        title.setText("正在读取文档…");
        title.setTextColor(JianUi.TEXT_PRIMARY);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        ToolUi.add(this, page, title, 0);
        status = ToolUi.subtitle(this, "仅提取文字，不还原原始排版。读取时可以返回取消。");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, page, status, 4);
        copy = new MaterialButton(material, null, com.google.android.material.R.attr.materialButtonTonalStyle);
        copy.setText("复制文字"); copy.setOnClickListener(v -> act(false));
        edit = new MaterialButton(material); edit.setText("编辑副本"); edit.setOnClickListener(v -> act(true));
        ToolUi.row(this, page, copy, edit);
        content = ToolUi.text(this, "", 15);
        content.setTextColor(JianUi.TEXT_PRIMARY);
        content.setLineSpacing(dp(4), 1);
        content.setTextIsSelectable(true);
        content.setTypeface(Typeface.MONOSPACE);
        content.setAutoLinkMask(0);
        content.setLinksClickable(false);
        ToolUi.add(this, page, content, 12);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout navigation = new LinearLayout(this);
        navigation.setGravity(Gravity.CENTER_VERTICAL);
        navigation.setBackgroundColor(JianUi.SURFACE_GROUP);
        navigation.setPaddingRelative(dp(8), dp(4), dp(8), dp(4));
        previous = iconAction("previous", "上一部分", () -> { if (preview != null && position > 0) { position--; display(); } });
        next = iconAction("next", "下一部分", () -> { if (preview != null && position + 1 < preview.sections.size()) { position++; display(); } });
        selector = new MaterialButton(material, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        selector.setText("选择内容部分");
        selector.setAllCaps(false);
        selector.setSingleLine();
        selector.setEllipsize(TextUtils.TruncateAt.END);
        selector.setMinHeight(dp(48));
        selector.setInsetTop(0);
        selector.setInsetBottom(0);
        selector.setPaddingRelative(dp(12), 0, dp(12), 0);
        selector.setIconResource(AppIcons.resource("chevron_down"));
        selector.setIconSize(dp(18));
        selector.setIconGravity(MaterialButton.ICON_GRAVITY_END);
        selector.setOnClickListener(v -> selectSection());
        navigation.addView(previous, actionSize());
        navigation.addView(selector, new LinearLayout.LayoutParams(0, -2, 1));
        navigation.addView(next, actionSize());
        root.addView(navigation);
        setContentView(root);
        controls();
    }

    private int dp(int value) { return ToolUi.dp(this, value); }

    private LinearLayout.LayoutParams actionSize() { return new LinearLayout.LayoutParams(dp(48), dp(48)); }

    private MaterialButton iconAction(String key, String description, Runnable action) {
        return MaterialUi.iconAction(material, AppIcons.resource(key), description, action);
    }

    private void read(Uri source, String givenName, String givenMime) {
        File cached = null;
        try {
            String name = givenName == null ? "办公文档" : givenName, mime = givenMime;
            String resolved = getContentResolver().getType(source);
            if (resolved != null && !resolved.equals("application/octet-stream")) mime = resolved;
            try (Cursor cursor = getContentResolver().query(source, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null, signal)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (n >= 0 && !cursor.isNull(n)) name = cursor.getString(n);
                    if (s >= 0 && !cursor.isNull(s) && cursor.getLong(s) > OfficePreview.MAX_FILE_BYTES) throw new IOException("文档超过 128 MiB，已停止预览。");
                }
            } catch (IllegalArgumentException ignored) { /* Provider may omit metadata columns. */ }
            checkCancelled();
            File directory = new File(getCacheDir(), "office-preview");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建预览缓存。");
            cached = File.createTempFile("office-", ".cache", directory);
            try (InputStream input = getContentResolver().openInputStream(source); FileOutputStream out = new FileOutputStream(cached)) {
                if (input == null) throw new IOException("来源应用未提供文档内容。");
                activeInput = input;
                long length = 0; int count; byte[] buffer = new byte[32768];
                while ((count = input.read(buffer)) != -1) {
                    checkCancelled();
                    if ((length += count) > OfficePreview.MAX_FILE_BYTES) throw new IOException("文档实际大小超过 128 MiB，已停止预览。");
                    out.write(buffer, 0, count);
                }
            } finally { activeInput = null; }
            checkCancelled();
            OfficePreview.Document result = OfficePreview.open(cached, name, mime);
            String displayName = safeName(name);
            runOnUiThread(() -> {
                if (destroyed) return;
                preview = result; title.setText(displayName); status.setText(result.notice);
                position = Math.max(0, Math.min(position, result.sections.size() - 1)); display(); setResult(RESULT_OK);
            });
        } catch (Exception | OutOfMemoryError error) {
            String code = error instanceof OfficePreview.PreviewException ? ((OfficePreview.PreviewException) error).code
                    : error instanceof SecurityException ? "PERMISSION_DENIED" : error instanceof OutOfMemoryError ? "LIMIT_EXCEEDED" : "OFFICE_PREVIEW_FAILED";
            String message = error instanceof OfficePreview.PreviewException ? error.getMessage()
                    : error instanceof SecurityException ? "读取权限已失效，请重新选择文档。"
                    : error instanceof OutOfMemoryError ? "内存不足，已停止预览。请尝试较小文档。"
                    : "无法读取此文档。文件可能已移动、损坏、加密或超过 128 MiB。请重新选择或转为 PDF。";
            runOnUiThread(() -> { if (!destroyed) failed(code, message); });
        } finally {
            if (cached != null && cached.exists()) cached.delete();
        }
    }

    private void checkCancelled() throws IOException {
        if (destroyed || Thread.currentThread().isInterrupted()) throw new IOException("预览已取消。");
    }
    private static String safeName(String name) {
        String cleaned = name == null ? "办公文档" : name.replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]", " ");
        return cleaned.length() > 180 ? cleaned.substring(0, 180) : cleaned;
    }
    private void display() {
        OfficePreview.Section section = preview.sections.get(position);
        String index = (position + 1) + "/" + preview.sections.size();
        selector.setText(index + " · " + section.label);
        selector.setContentDescription("选择内容部分，当前 " + section.label + "，" + index);
        content.setText(section.text); scroll.scrollTo(0, 0); controls();
    }
    private void selectSection() {
        if (preview == null) return;
        String[] labels = new String[preview.sections.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = preview.sections.get(i).label;
        new MaterialAlertDialogBuilder(material).setTitle("选择内容部分").setSingleChoiceItems(labels, position, (dialog, which) -> {
            position = which; display(); dialog.dismiss();
        }).setNegativeButton("取消", null).show();
    }
    private void act(boolean editing) {
        if (preview != null) PreviewTextActions.office(this, material, worker, preview, position, title.getText().toString(), editing);
    }
    private void controls() {
        selector.setEnabled(preview != null); previous.setEnabled(preview != null && position > 0);
        next.setEnabled(preview != null && position + 1 < preview.sections.size());
        boolean available = preview != null && PreviewTextActions.available(preview);
        copy.setEnabled(available); edit.setEnabled(available);
    }
    private void failed(String code, String message) {
        title.setText("无法预览办公文档"); status.setText(message); controls();
        setResult(RESULT_CANCELED, new Intent().putExtra(ViewerEntry.EXTRA_ERROR_CODE, code).putExtra(ViewerEntry.EXTRA_ERROR_MESSAGE, message));
    }
    @Override protected void onSaveInstanceState(Bundle state) { super.onSaveInstanceState(state); state.putInt("officePosition", position); }
    @Override protected void onDestroy() {
        destroyed = true; signal.cancel(); worker.shutdownNow();
        InputStream input = activeInput;
        if (input != null) try { input.close(); } catch (IOException ignored) { }
        preview = null;
        super.onDestroy();
    }
}

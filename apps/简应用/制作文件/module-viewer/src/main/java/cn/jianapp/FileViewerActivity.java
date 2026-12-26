package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.jianapp.viewer.core.ViewerFormat;
import cn.jianapp.viewer.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Read-only viewer. File choosing/management remains with Android's document provider. */
public final class FileViewerActivity extends Activity {
    private static final int CHOOSE = 830, EXTENSION = 832, FALLBACK = 833;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "file-viewer"));
    private ViewerSession session;
    private Future<?> pending;
    private ViewerSession.State displayed;
    private Uri source;
    private String mime;
    private boolean persistPickerRead;
    private String pendingOfficeName, pendingOfficeMime;
    private long pendingOfficeSize = -1;
    private int generation;
    private boolean dead, busy, suspended, fallbackPending;
    private TextView title, metadata, status, text, previous, next, restart, choose, edit, copy, section, external, convert;
    private String failedName = "文件", failedMime;
    private ImageView image;
    private ScrollView scroll;
    private LinearLayout navigation;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        buildUi();
        source = saved == null ? getIntent().getData() : restoredSource(saved);
        mime = saved == null ? getIntent().getType() : saved.getString("mime");
        persistPickerRead = saved == null ? getIntent().getBooleanExtra(ViewerEntry.EXTRA_PERSIST_PICKER_READ, false)
                : saved.getBoolean("persistPickerRead");
        fallbackPending = saved != null && saved.getBoolean("fallbackPending");
        if (saved != null) {
            pendingOfficeName = saved.getString("pendingOfficeName");
            pendingOfficeMime = saved.getString("pendingOfficeMime");
            pendingOfficeSize = saved.getLong("pendingOfficeSize", -1);
        }
        if (pendingOfficeName != null) {
            title.setText(pendingOfficeName);
            setStatus("已交给办公文档组件预览。", ViewerButtons.Tone.NEUTRAL);
        } else if (source != null) open(source, mime);
        else setStatus("请选择要查看的文件。", ViewerButtons.Tone.NEUTRAL);
    }

    @SuppressWarnings("deprecation")
    private static Uri restoredSource(Bundle state) {
        return Build.VERSION.SDK_INT >= 33 ? state.getParcelable("source", Uri.class) : state.getParcelable("source");
    }

    private void buildUi() {
        ToolUi.window(this);
        LinearLayout root = new LinearLayout(this); root.setOrientation(1); root.setBackgroundColor(ToolUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); return insets;
        });
        ViewerButtons.header(this, root, "文件查看器");
        LinearLayout info = new LinearLayout(this); info.setOrientation(1); info.setPadding(ToolUi.dp(this, 16), 0, ToolUi.dp(this, 16), ToolUi.dp(this, 8));
        title = ToolUi.text(this, "打开文件", 18); title.setTypeface(null, Typeface.BOLD); title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        ToolUi.add(this, info, title, 0);
        metadata = ToolUi.subtitle(this, "只读"); metadata.setMaxLines(2); ToolUi.add(this, info, metadata, 4);
        choose = ViewerButtons.action(this, "选择文件", true, R.drawable.viewer_m3_folder_open, this::choose);
        restart = ViewerButtons.action(this, "从头读取", false, R.drawable.viewer_m3_restart_alt,
                () -> { if (source != null) open(source, mime); });
        restart.setVisibility(View.GONE);
        ToolUi.row(this, info, choose, restart);
        edit = ViewerButtons.action(this, "编辑副本", false, R.drawable.viewer_m3_edit_document, this::editText);
        edit.setVisibility(View.GONE);
        copy = ViewerButtons.action(this, "复制文字", false, this::copyText);
        copy.setVisibility(View.GONE);
        ToolUi.row(this, info, copy, edit);
        root.addView(info, new LinearLayout.LayoutParams(-1, -2));

        scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        scroll.setPadding(ToolUi.dp(this, 16), 0, ToolUi.dp(this, 16), ToolUi.dp(this, 8));
        LinearLayout content = ToolUi.card(this);
        section = ViewerButtons.action(this, "内容目录", false, R.drawable.viewer_m3_list_alt, this::sections);
        section.setVisibility(View.GONE);
        ToolUi.add(this, content, section, 0);
        status = ToolUi.status(this, ""); ToolUi.add(this, content, status, 0);
        external = ViewerButtons.action(this, "用其他应用打开", false, () -> {
            if (!busy && !fallbackPending) ViewerFallback.systemOpen(this, source, failedName, failedMime, FALLBACK, this::fallbackStarted);
        });
        external.setVisibility(View.GONE); ToolUi.add(this, content, external, 8);
        convert = ViewerButtons.action(this, "Word 转 PDF", false, cn.jianapp.common.R.drawable.ic_m3_picture_as_pdf, this::convertWord);
        convert.setVisibility(View.GONE); ToolUi.add(this, content, convert, 8);
        text = ToolUi.text(this, "", 14); text.setTypeface(Typeface.MONOSPACE); text.setTextIsSelectable(true);
        // Plain TextView: no Linkify, WebView, XML/HTML parsing or executable content.
        text.setAutoLinkMask(0); text.setLinksClickable(false); ToolUi.add(this, content, text, 12);
        image = new ImageView(this); image.setAdjustViewBounds(true); image.setScaleType(ImageView.ScaleType.FIT_CENTER); image.setVisibility(View.GONE);
        image.setContentDescription("当前文件预览"); ToolUi.add(this, content, image, 0);
        scroll.addView(content); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        navigation = new LinearLayout(this); navigation.setOrientation(1);
        navigation.setBackgroundColor(ToolUi.SURFACE);
        navigation.setPadding(ToolUi.dp(this, 16), 0, ToolUi.dp(this, 16), ToolUi.dp(this, 12));
        previous = ViewerButtons.action(this, "上一页", false, R.drawable.viewer_m3_chevron_left, () -> step(false));
        MaterialButton nextPage = ViewerButtons.action(this, "下一页", false, R.drawable.viewer_m3_chevron_right, () -> step(true));
        nextPage.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_END);
        next = nextPage;
        ToolUi.row(this, navigation, previous, next); root.addView(navigation);
        setContentView(root); controls(false);
    }

    private void choose() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try { startActivityForResult(intent, CHOOSE); }
        catch (ActivityNotFoundException | SecurityException e) { setStatus("系统没有可用的文件选择器，请从文件管理器使用“其他应用打开”。", ViewerButtons.Tone.ERROR); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == FALLBACK) { fallbackPending = false; controls(busy); return; }
        if (request == CHOOSE && result == RESULT_OK && data != null && data.getData() != null) {
            persistPickerRead = ViewerRecents.persistablePickerResult(data);
            open(data.getData(), data.getType());
        }
        if (request == EXTENSION) {
            if (result == RESULT_OK && pendingOfficeName != null)
                recordPreview(pendingOfficeName, pendingOfficeMime, pendingOfficeSize);
            pendingOfficeName = null;
            pendingOfficeMime = null;
            pendingOfficeSize = -1;
            setStatus(result == RESULT_OK ? "已返回办公文档预览。" : "办公预览已关闭；如未能打开，请检查格式支持与文件权限。", ViewerButtons.Tone.NEUTRAL);
            controls(false);
        }
    }

    private void recordPreview(String name, String type, long size) {
        if (source == null || getIntent().hasExtra(ViewerEntry.EXTRA_TASK_ID)) return;
        ViewerRecents.Entry recent = new ViewerRecents.Entry(source, name, type, size, System.currentTimeMillis());
        boolean canPersist = persistPickerRead;
        persistPickerRead = false;
        worker.execute(() -> ViewerRecents.record(getApplicationContext(), recent, canPersist));
    }

    private void open(Uri uri, String type) {
        int token = ++generation;
        ViewerSession old = session;
        if (pending != null) pending.cancel(true);
        if (old != null) { old.cancel(); worker.execute(old::close); }
        clearDisplay();
        source = uri; mime = type;
        session = new ViewerSession(this, uri, type);
        ViewerSession current = session;
        title.setText("正在打开文件…"); metadata.setText("只读"); setStatus("正在读取…", ViewerButtons.Tone.NEUTRAL); controls(true);
        pending = worker.submit(() -> load(current, token, null));
    }

    private void step(boolean forward) {
        if (busy || session == null || displayed == null || !(forward ? displayed.next : displayed.previous)) return;
        controls(true); setStatus("正在读取下一部分…", ViewerButtons.Tone.NEUTRAL);
        ViewerSession current = session; int token = generation;
        pending = worker.submit(() -> load(current, token, forward));
    }

    private void load(ViewerSession current, int token, Boolean forward) {
        load(current, token, forward, -1);
    }

    private void load(ViewerSession current, int token, Boolean forward, int targetSection) {
        try {
            ViewerSession.State state = targetSection >= 0 ? current.jump(targetSection) : forward == null ? current.first() : current.step(forward);
            runOnUiThread(() -> {
                if (dead || token != generation) { state.dispose(); return; }
                clearDisplay(); displayed = state;
                title.setText(state.name);
                setStatus(state.note, ViewerButtons.Tone.NEUTRAL);
                text.setText(state.text); text.setVisibility(state.text == null ? View.GONE : View.VISIBLE);
                image.setVisibility(state.bitmap == null ? View.GONE : View.VISIBLE); image.setImageBitmap(state.bitmap);
                image.setContentDescription(state.name + "，" + state.note);
                restart.setVisibility(state.restart ? View.VISIBLE : View.GONE);
                ViewerFormat format = ViewerFormat.detect(state.name, state.mime);
                boolean markdown = format == ViewerFormat.MARKDOWN;
                boolean page = !TextUtils.isEmpty(state.pageText);
                boolean office = state.office != null && PreviewTextActions.available(state.office);
                boolean canEdit = state.restart || page || office;
                edit.setText(markdown ? "编辑 Markdown" : page ? "编辑本页" : "编辑副本");
                copy.setText(office ? "复制文字" : "复制本页");
                edit.setVisibility(canEdit ? View.VISIBLE : View.GONE);
                copy.setVisibility(canEdit ? View.VISIBLE : View.GONE);
                metadata.setText((canEdit ? "原件只读 · " : "只读 · ") + state.metadata);
                section.setVisibility(state.sections == null ? View.GONE : View.VISIBLE);
                convert.setVisibility(format == ViewerFormat.OFFICE && ViewerFallback.isDocx(state.name)
                        ? View.VISIBLE : View.GONE);
                scroll.scrollTo(0, 0); controls(false);
                if (forward == null && targetSection < 0) recordPreview(state.name, state.mime, current.displaySize());
                setResult(RESULT_OK);
            });
        } catch (ViewerSession.ExtensionRequired extension) {
            current.close();
            runOnUiThread(() -> {
                if (dead || token != generation) return;
                try {
                    Intent target = ViewerExtensions.officeIntent(this, source, extension.mime, extension.name);
                    if (target == null) throw new IllegalStateException();
                    target.removeExtra(ViewerEntry.EXTRA_TASK_ID);
                    controls(false);
                    title.setText(extension.name);
                    setStatus("已交给办公文档组件预览。", ViewerButtons.Tone.NEUTRAL);
                    startActivityForResult(target, EXTENSION);
                    pendingOfficeName = extension.name;
                    pendingOfficeMime = extension.mime;
                    pendingOfficeSize = current.displaySize();
                } catch (RuntimeException error) {
                    setStatus("办公文档组件暂不可用，请检查组件是否已接入。原文件保持不变。", ViewerButtons.Tone.ERROR); controls(false);
                }
            });
        } catch (Exception | OutOfMemoryError e) {
            current.close();
            String code = ViewerSession.errorCode(e), message = ViewerSession.errorMessage(e);
            String name = current.displayName(), type = current.mimeType();
            runOnUiThread(() -> {
                if (dead || token != generation) return;
                if (forward == null && targetSection < 0 && (e instanceof java.io.FileNotFoundException
                        || "PERMISSION_DENIED".equals(code))) {
                    Uri unavailable = source;
                    worker.execute(() -> ViewerRecents.remove(getApplicationContext(), unavailable));
                }
                clearDisplay(); title.setText("无法查看此文件"); metadata.setText("可重新选择文件后再试"); setStatus(message, ViewerButtons.Tone.ERROR);
                controls(false); restart.setVisibility(View.GONE);
                if (!"INVALID_INPUT".equals(code) && !"PERMISSION_DENIED".equals(code) && !"CANCELLED".equals(code)) {
                    failedName = name; failedMime = type;
                    external.setVisibility(View.VISIBLE);
                    convert.setVisibility(ViewerFallback.isWord(name, type) ? View.VISIBLE : View.GONE);
                }
                setResult(RESULT_CANCELED, new Intent().putExtra(ViewerEntry.EXTRA_ERROR_CODE, code).putExtra(ViewerEntry.EXTRA_ERROR_MESSAGE, message));
            });
        }
    }

    private void sections() {
        if (busy || displayed == null || displayed.sections == null) return;
        new MaterialAlertDialogBuilder(this).setTitle("内容目录")
                .setSingleChoiceItems(displayed.sections, displayed.sectionIndex, (dialog, which) -> {
                    dialog.dismiss(); controls(true);
                    ViewerSession current = session; int token = generation;
                    pending = worker.submit(() -> load(current, token, null, which));
                }).setNegativeButton("取消", null).show();
    }

    private void copyText() {
        if (displayed == null || busy) return;
        if (displayed.office != null) {
            PreviewTextActions.office(this, this, worker, displayed.office, displayed.sectionIndex, displayed.name, false);
        } else {
            String value = displayed.pageText != null ? displayed.pageText : displayed.text;
            if (!TextUtils.isEmpty(value)) PreviewTextActions.copy(this, value);
        }
    }

    private void editText() {
        if (displayed == null || source == null || busy) return;
        if (displayed.office != null) {
            PreviewTextActions.office(this, this, worker, displayed.office, displayed.sectionIndex, displayed.name, true);
        } else if (!TextUtils.isEmpty(displayed.pageText)) {
            PreviewTextActions.edit(this, this, worker, displayed.name, "第" + (displayed.sectionIndex + 1) + "页", displayed.pageText);
        } else if (ViewerFormat.detect(displayed.name, displayed.mime) == ViewerFormat.MARKDOWN) ViewerDocuments.markdown(this, source, displayed.name);
        else startActivity(TextEditorActivity.edit(this, source, displayed.mime, displayed.name));
    }

    private void convertWord() {
        if (busy || fallbackPending) return;
        String name = displayed == null ? failedName : displayed.name;
        String type = displayed == null ? failedMime : displayed.mime;
        ViewerFallback.convertWord(this, source, ViewerFallback.type(name, type), FALLBACK, this::fallbackStarted);
    }

    private void fallbackStarted() {
        fallbackPending = true;
        controls(busy);
    }

    private void setStatus(CharSequence message, ViewerButtons.Tone tone) {
        ViewerButtons.status(status, message, tone);
    }

    private void controls(boolean loading) {
        busy = loading;
        edit.setEnabled(!loading && displayed != null);
        copy.setEnabled(!loading && displayed != null);
        section.setEnabled(!loading && displayed != null);
        convert.setEnabled(!loading && !fallbackPending);
        external.setEnabled(!loading && !fallbackPending);
        choose.setEnabled(!loading); restart.setEnabled(!loading);
        navigation.setVisibility(displayed != null && (displayed.previous || displayed.next) ? View.VISIBLE : View.GONE);
        previous.setEnabled(!loading && displayed != null && displayed.previous);
        next.setEnabled(!loading && displayed != null && displayed.next);
    }

    private void clearDisplay() {
        image.setImageDrawable(null); text.setText("");
        edit.setVisibility(View.GONE); copy.setVisibility(View.GONE);
        section.setVisibility(View.GONE);
        external.setVisibility(View.GONE); convert.setVisibility(View.GONE);
        if (displayed != null) { displayed.dispose(); displayed = null; }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("persistPickerRead", persistPickerRead);
        state.putString("pendingOfficeName", pendingOfficeName);
        state.putString("pendingOfficeMime", pendingOfficeMime);
        state.putLong("pendingOfficeSize", pendingOfficeSize);
        super.onSaveInstanceState(state); state.putParcelable("source", source); state.putString("mime", mime); state.putBoolean("fallbackPending", fallbackPending);
    }

    @Override public void onBackPressed() {
        if (fallbackPending && getIntent().hasExtra(ViewerEntry.EXTRA_TASK_ID)) {
            ToolUi.error(this, "此暂存文件仍已交给其他界面读取。请先结束该界面并返回，再退出查看器。"); return;
        }
        super.onBackPressed();
    }

    @Override protected void onStop() {
        super.onStop();
        if (busy && session != null && !isFinishing()) {
            suspended = true; generation++;
            if (pending != null) pending.cancel(true);
            ViewerSession current = session; session = null;
            current.cancel(); worker.execute(current::close);
            clearDisplay(); controls(false);
            setStatus("读取暂停，返回后从头打开。", ViewerButtons.Tone.WARNING);
        }
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (suspended && source != null) { suspended = false; open(source, mime); }
    }

    @Override protected void onDestroy() {
        dead = true; generation++;
        if (pending != null) pending.cancel(true);
        clearDisplay();
        if (session != null) { ViewerSession current = session; current.cancel(); worker.execute(current::close); session = null; }
        if (isFinishing() && !isChangingConfigurations()) {
            String taskId = getIntent().getStringExtra(ViewerEntry.EXTRA_TASK_ID);
            if (taskId != null) {
                // Remove before the host lifecycle fallback; this queued release occurs only
                // after the active reader and its descriptors have stopped on this worker.
                getIntent().removeExtra(ViewerEntry.EXTRA_TASK_ID);
                // If the whole task is forcibly finished before a child result, retain the
                // source rather than deleting a file another consumer may still be reading.
                if (!fallbackPending) worker.execute(() -> ModuleRuntime.releaseTaskInput(taskId));
            }
        }
        worker.shutdown();
        super.onDestroy();
    }
}

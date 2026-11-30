package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.View;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.textview.MaterialTextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.TaskState;
import cn.jianui.JianUi;

/**
 * Explicit user entry for the converter. Durable conversion work belongs to
 * {@link VideoConversions}; this screen only creates, observes and cancels jobs.
 */
public final class VideoConvertActivity extends Activity {
    private static final int PICK_MEDIA = 7401;
    private static final int MAX_VISIBLE_TASKS = 20;
    private static final String STATE_URI = "selected-uri";
    private static final String STATE_MIME = "selected-mime";
    private static final String STATE_NAME = "selected-name";
    private static final String STATE_FORMAT = "selected-format";
    private static final String STATE_AUDIO_ONLY = "audio-only";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshLoop = new Runnable() {
        @Override public void run() {
            if (isFinishing() || isDestroyed()) return;
            refreshTasks();
            mainHandler.postDelayed(this, 1000L);
        }
    };
    private final LinkedHashMap<String, TaskRow> taskRows = new LinkedHashMap<>();

    private Uri selectedUri;
    private String selectedMime = "application/octet-stream";
    private String selectedName = "";
    private String selectedFormat = "mp4";
    private String lastUserMessage = "";
    private boolean converterReady;
    private boolean entryAvailable;

    private TextView selectedFile;
    private RadioButton mp4Button;
    private RadioButton webmButton;
    private RadioButton mkvButton;
    private RadioButton mp3Button;
    private CheckBox audioOnly;
    private TextView engineStatus;
    private TextView formStatus;
    private TextView submissionStatus;
    private TextView startButton;
    private MaterialButton localM3u8Button;
    private TextView queueStatus;
    private TextView taskActionError;
    private LinearLayout tasksContainer;
    private View emptyTasks;

    @Override protected void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        restoreSelection(state);
        buildUi();
        if (state != null) applyRestoredSelection(state);
    }

    @Override protected void onResume() {
        super.onResume();
        localM3u8Button.setVisibility(ModuleDataStore.installed(this, "video") ? View.VISIBLE : View.GONE);
        refreshTasks();
        mainHandler.removeCallbacks(refreshLoop);
        mainHandler.postDelayed(refreshLoop, 1000L);
    }

    @Override protected void onPause() {
        mainHandler.removeCallbacks(refreshLoop);
        super.onPause();
    }

    @Override protected void onDestroy() {
        mainHandler.removeCallbacks(refreshLoop);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (selectedUri != null) state.putString(STATE_URI, selectedUri.toString());
        state.putString(STATE_MIME, selectedMime);
        state.putString(STATE_NAME, selectedName);
        state.putString(STATE_FORMAT, selectedFormat);
        state.putBoolean(STATE_AUDIO_ONLY, audioOnly != null && audioOnly.isChecked());
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_MEDIA || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equalsIgnoreCase(uri.getScheme())) {
            updateStatus(formStatus, "请选择系统文件选择器提供的本地内容。");
            return;
        }
        String mime = data.getType();
        if (TextUtils.isEmpty(mime)) {
            try {
                mime = getContentResolver().getType(uri);
            } catch (RuntimeException ignored) {
                mime = null;
            }
        }
        mime = normalizeMime(mime);
        if (!allowedMime(mime)) {
            updateStatus(formStatus, "所选文件的类型无法交给转换器。");
            return;
        }
        selectedUri = uri;
        selectedMime = mime;
        selectedName = queryDisplayName(uri);
        showSelectedFile();
        updateStatus(formStatus, null);
        updateStatus(submissionStatus, null);
        rememberCurrentUserMessage();
        updateStartState();
    }

    private void buildUi() {
        LinearLayout page = ToolUi.page(this, "视频转换");
        localM3u8Button = materialButton("本地 M3U8 合并",
                androidx.appcompat.R.attr.borderlessButtonStyle, "list",
                () -> ModuleRegistry.open(this, "video", null, null));
        ToolUi.add(this, page, localM3u8Button, 0);

        LinearLayout form = ToolUi.card(this);

        LinearLayout source = new LinearLayout(this);
        source.setGravity(Gravity.CENTER_VERTICAL);
        source.setPadding(ToolUi.dp(this, 8), ToolUi.dp(this, 8), ToolUi.dp(this, 8), ToolUi.dp(this, 8));
        source.setBackground(ToolUi.shape(this, JianV3.VIDEO_FILL, 24, 0));
        MaterialButton pickButton = materialButton("选择文件",
                androidx.appcompat.R.attr.borderlessButtonStyle, "folder", this::pickMedia);
        source.addView(pickButton, new LinearLayout.LayoutParams(0, -2, 1));
        source.addView(JianV3.cube(this, JianV3.VIDEO_INK, false),
                new LinearLayout.LayoutParams(ToolUi.dp(this, 56), ToolUi.dp(this, 56)));
        ToolUi.add(this, form, source, 0);

        selectedFile = statusText("最大 512 MiB", ToolUi.MUTED);
        selectedFile.setMaxLines(3);
        selectedFile.setEllipsize(TextUtils.TruncateAt.END);
        ToolUi.add(this, form, selectedFile, 12);
        formStatus = statusText(null, JianUi.ERROR);
        ToolUi.add(this, form, formStatus, 8);

        ToolUi.add(this, form, ToolUi.text(this, "输出格式", 16), 16);
        RadioGroup formats = new RadioGroup(this);
        formats.setOrientation(RadioGroup.VERTICAL);
        mp4Button = formatButton("MP4", "mp4");
        webmButton = formatButton("WebM", "webm");
        mkvButton = formatButton("MKV", "mkv");
        mp3Button = formatButton("MP3", "mp3");
        formats.addView(mp4Button);
        formats.addView(webmButton);
        formats.addView(mkvButton);
        formats.addView(mp3Button);
        formats.setOnCheckedChangeListener((group, checkedId) -> {
            View checked = group.findViewById(checkedId);
            Object value = checked == null ? null : checked.getTag();
            if (value != null) selectedFormat = value.toString();
            syncAudioChoice();
        });
        ToolUi.add(this, form, formats, 4);

        audioOnly = checkBox("仅音频");
        audioOnly.setOnCheckedChangeListener((button, checked) -> updateStartState());
        ToolUi.add(this, form, audioOnly, 8);

        engineStatus = statusText("正在检查视频转换组件…", ToolUi.WARNING);
        ToolUi.add(this, form, engineStatus, 12);

        startButton = materialButton("开始转换",
                com.google.android.material.R.attr.materialButtonStyle, "refresh", this::startConversion);
        startButton.setEnabled(false);
        ToolUi.add(this, form, startButton, 16);

        submissionStatus = statusText(null, JianUi.TEXT_PRIMARY);
        ToolUi.add(this, form, submissionStatus, 12);
        ToolUi.add(this, page, form, 12);

        ToolUi.section(this, page, "任务", null);
        queueStatus = statusText("正在读取转换任务…", JianUi.TEXT_SECONDARY);
        ToolUi.add(this, page, queueStatus, 8);
        taskActionError = statusText(null, JianUi.ERROR);
        ToolUi.add(this, page, taskActionError, 8);
        tasksContainer = new LinearLayout(this);
        tasksContainer.setOrientation(LinearLayout.VERTICAL);
        ToolUi.add(this, page, tasksContainer, 12);

        emptyTasks = ToolUi.subtitle(this, "暂无转换任务");
        tasksContainer.addView(emptyTasks,
                new LinearLayout.LayoutParams(-1, -2));

        selectFormat(selectedFormat);
        syncAudioChoice();
    }

    private MaterialButton materialButton(String label, int style, String icon, Runnable action) {
        MaterialButton button = new MaterialButton(this, null, style);
        button.setText(label);
        if (icon != null) button.setIconResource(AppIcons.resource(icon));
        button.setMinimumHeight(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        button.setMinimumWidth(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        boolean primary = style == com.google.android.material.R.attr.materialButtonStyle;
        if (primary || style == com.google.android.material.R.attr.materialButtonTonalStyle) {
            button.setBackgroundTintList(new ColorStateList(
                    new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                    new int[]{ToolUi.DISABLED_BG, primary ? JianV3.VIDEO_INK : JianV3.VIDEO_FILL}));
        }
        int foreground = primary ? ToolUi.SURFACE : JianV3.VIDEO_INK;
        button.setTextColor(ToolUi.stateColors(foreground, foreground));
        button.setIconTint(ToolUi.stateColors(foreground, foreground));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private MaterialTextView statusText(CharSequence message, int color) {
        MaterialTextView status = new MaterialTextView(this);
        status.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        status.setTextColor(color);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateStatus(status, message);
        return status;
    }

    private static void updateStatus(TextView status, CharSequence message) {
        if (!TextUtils.equals(status.getText(), message)) status.setText(message);
        status.setVisibility(TextUtils.isEmpty(message) ? View.GONE : View.VISIBLE);
    }

    private RadioButton formatButton(String label, String format) {
        MaterialRadioButton button = new MaterialRadioButton(this);
        button.setText(label);
        button.setTextColor(JianUi.stateColors(JianUi.TEXT_PRIMARY, JianUi.TEXT_PRIMARY));
        button.setTextSize(15);
        button.setTag(format);
        button.setMinHeight(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        button.setMinWidth(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        button.setPadding(ToolUi.dp(this, 8), ToolUi.dp(this, 8),
                ToolUi.dp(this, 8), ToolUi.dp(this, 8));
        button.setUseMaterialThemeColors(true);
        return button;
    }

    private CheckBox checkBox(String text) {
        MaterialCheckBox box = new MaterialCheckBox(this);
        box.setText(text);
        box.setTextColor(JianUi.stateColors(JianUi.TEXT_PRIMARY, JianUi.TEXT_PRIMARY));
        box.setTextSize(14);
        box.setUseMaterialThemeColors(true);
        box.setMinHeight(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        box.setMinWidth(ToolUi.dp(this, JianUi.TOUCH_TARGET));
        box.setPadding(ToolUi.dp(this, 8), ToolUi.dp(this, 8),
                ToolUi.dp(this, 8), ToolUi.dp(this, 8));
        return box;
    }

    private void pickMedia() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "video/*",
                        "audio/*",
                        "application/octet-stream",
                        "application/vnd.apple.mpegurl",
                        "application/x-mpegurl"
                })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, PICK_MEDIA);
        } catch (ActivityNotFoundException | SecurityException error) {
            updateStatus(formStatus, "未找到可用的系统文件选择器。");
        }
    }

    private void startConversion() {
        if (selectedUri == null) {
            updateStatus(formStatus, "请先选择本地媒体文件。");
            return;
        }
        if (!converterReady || !entryAvailable) {
            updateAvailability(converterReady, entryAvailable);
            return;
        }
        String mime = normalizeMime(selectedMime);
        if (!allowedMime(mime)) {
            updateStatus(formStatus, "所选文件的类型无法交给转换器。");
            return;
        }
        boolean forceAudio = "mp3".equals(selectedFormat);
        boolean onlyAudio = forceAudio || audioOnly.isChecked();
        Request request = Request.start(
                UUID.randomUUID().toString(),
                Protocol.VIDEO_CONVERT,
                selectedUri.toString(),
                mime,
                Map.of(
                        "outputFormat", selectedFormat,
                        "audioOnly", Boolean.toString(onlyAudio)));
        try {
            VideoConversions conversions = VideoConversions.get(this);
            lastUserMessage = "";
            conversions.startFromUser(this, request);
            showUserMessage(conversions);
            if (TextUtils.isEmpty(conversions.userMessage())) {
                updateStatus(submissionStatus, "正在提交转换任务…");
            }
            refreshSoon();
        } catch (IllegalStateException error) {
            updateStatus(submissionStatus, "转换组件暂时不可用，请稍后重试。");
        } catch (RuntimeException error) {
            updateStatus(submissionStatus, "无法提交转换任务，请重新选择文件后重试。");
        }
    }

    private void refreshTasks() {
        VideoConversions conversions;
        boolean ready;
        boolean available;
        List<VideoConversions.Item> all;
        try {
            conversions = VideoConversions.get(this);
            showUserMessage(conversions);
            ready = conversions.isReady();
            available = conversions.userEntryAvailable();
            all = ready ? conversions.list() : new ArrayList<>();
        } catch (RuntimeException error) {
            updateAvailability(false, false);
            updateStatus(queueStatus, "暂时无法读取转换任务，稍后会自动刷新。");
            return;
        }
        updateAvailability(ready, available);
        if (!ready) {
            updateStatus(queueStatus, "转换组件正在准备，请稍后重试。");
            return;
        }
        renderTasks(all);
    }

    private void showUserMessage(VideoConversions conversions) {
        String message = conversions.userMessage();
        if (TextUtils.isEmpty(message) || message.equals(lastUserMessage)) return;
        lastUserMessage = message;
        updateStatus(submissionStatus, message);
    }

    private void rememberCurrentUserMessage() {
        try {
            lastUserMessage = VideoConversions.get(this).userMessage();
        } catch (RuntimeException ignored) {
            lastUserMessage = "";
        }
    }

    private void updateAvailability(boolean ready, boolean available) {
        converterReady = ready;
        entryAvailable = available;
        if (!ready) {
            updateStatus(engineStatus, "转换组件正在准备，请稍后重试。");
        } else if (!available) {
            updateStatus(engineStatus, "宿主转换入口尚未接入，请稍后重试。");
        } else {
            updateStatus(engineStatus, null);
        }
        updateStartState();
    }

    private void updateStartState() {
        if (startButton == null) return;
        startButton.setEnabled(selectedUri != null && converterReady && entryAvailable);
    }

    private void renderTasks(List<VideoConversions.Item> source) {
        if (source == null) {
            updateStatus(queueStatus, "转换任务记录暂时不可用。");
            return;
        }
        List<VideoConversions.Item> visible = new ArrayList<>();
        Set<String> keep = new HashSet<>();
        for (VideoConversions.Item item : source) {
            if (item == null || TextUtils.isEmpty(item.id)
                    || visible.size() >= MAX_VISIBLE_TASKS) continue;
            visible.add(item);
            keep.add(item.id);
        }

        List<String> stale = new ArrayList<>();
        for (String id : taskRows.keySet()) if (!keep.contains(id)) stale.add(id);
        for (String id : stale) {
            TaskRow row = taskRows.remove(id);
            if (row != null) tasksContainer.removeView(row.card);
        }

        // Add in reverse so a latest-first source list is shown latest-first without
        // rebuilding existing rows and losing focus on their actions.
        for (int i = visible.size() - 1; i >= 0; i--) {
            VideoConversions.Item item = visible.get(i);
            TaskRow row = taskRows.get(item.id);
            if (row == null) {
                row = new TaskRow(item.id);
                taskRows.put(item.id, row);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.bottomMargin = ToolUi.dp(this, 12);
                tasksContainer.addView(row.card, 0, params);
            }
            row.render(item);
        }

        emptyTasks.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        int active = 0;
        int completed = 0;
        for (VideoConversions.Item item : visible) {
            if (item.state == TaskState.ACCEPTED || item.state == TaskState.RUNNING
                    || item.state == TaskState.PAUSED) active++;
            if (item.state == TaskState.COMPLETED) completed++;
        }
        updateStatus(queueStatus, visible.isEmpty() ? null : String.format(Locale.CHINA,
                "最近 %d 项 · 处理中 %d · 已完成 %d", visible.size(), active, completed));
    }

    private void cancelTask(VideoConversions.Item item) {
        showDangerDialog(new MaterialAlertDialogBuilder(this)
                .setTitle("取消转换")
                .setMessage("将停止“" + displayName(item) + "”并清理未完成的临时文件。")
                .setNegativeButton("继续转换", null)
                .setPositiveButton("取消任务", (dialog, which) -> {
                    updateStatus(taskActionError, null);
                    try {
                        VideoConversions.get(this).cancel(item.id);
                        refreshSoon();
                    } catch (RuntimeException error) {
                        updateStatus(taskActionError, "暂时无法取消任务，请稍后重试。");
                    }
                }));
    }

    private void confirmDeleteResult(VideoConversions.Item item) {
        showDangerDialog(new MaterialAlertDialogBuilder(this)
                .setTitle("删除转换结果")
                .setMessage("删除此任务生成的文件后，已分享的链接将无法再打开；原始输入文件不受影响。")
                .setNegativeButton("保留", null)
                .setPositiveButton("删除结果", (dialog, which) -> {
                    updateStatus(taskActionError, null);
                    try {
                        VideoConversions.get(this).deleteResult(item.id);
                        refreshSoon();
                    } catch (RuntimeException error) {
                        updateStatus(taskActionError, "暂时无法删除转换结果，请稍后重试。");
                    }
                }));
    }

    private void showDangerDialog(MaterialAlertDialogBuilder builder) {
        androidx.appcompat.app.AlertDialog dialog = builder.show();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(JianUi.ERROR);
    }

    private void openResult(VideoConversions.Item item) {
        updateStatus(taskActionError, null);
        if (item.uri == null) {
            updateStatus(taskActionError, "转换结果暂时不可用。");
            return;
        }
        String mime = normalizeMime(item.mime);
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(item.uri, mime);
        intent.setClipData(ClipData.newUri(getContentResolver(), "转换结果", item.uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            updateStatus(taskActionError, "没有可打开此格式的应用，或结果授权已失效。");
        }
    }

    private void shareResult(VideoConversions.Item item) {
        updateStatus(taskActionError, null);
        if (item.uri == null) {
            updateStatus(taskActionError, "转换结果暂时不可用。");
            return;
        }
        String mime = normalizeMime(item.mime);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(mime)
                .putExtra(Intent.EXTRA_STREAM, item.uri);
        send.setClipData(ClipData.newUri(getContentResolver(), "转换结果", item.uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent chooser = Intent.createChooser(send, "分享转换结果")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(chooser);
        } catch (ActivityNotFoundException | SecurityException error) {
            updateStatus(taskActionError, "暂时无法分享转换结果。");
        }
    }

    private void refreshSoon() {
        mainHandler.removeCallbacks(refreshLoop);
        mainHandler.postDelayed(refreshLoop, 250L);
    }

    private void restoreSelection(Bundle state) {
        if (state == null) return;
        String rawUri = state.getString(STATE_URI);
        if (!TextUtils.isEmpty(rawUri)) {
            Uri uri = Uri.parse(rawUri);
            if ("content".equalsIgnoreCase(uri.getScheme())) selectedUri = uri;
        }
        selectedMime = normalizeMime(state.getString(STATE_MIME));
        selectedName = safeName(state.getString(STATE_NAME));
        selectedFormat = allowedFormat(state.getString(STATE_FORMAT))
                ? state.getString(STATE_FORMAT) : "mp4";
    }

    private void applyRestoredSelection(Bundle state) {
        showSelectedFile();
        selectFormat(selectedFormat);
        audioOnly.setChecked(state.getBoolean(STATE_AUDIO_ONLY, false));
        syncAudioChoice();
        updateStartState();
    }

    private void showSelectedFile() {
        if (selectedFile == null) return;
        selectedFile.setTextColor(selectedUri == null ? ToolUi.MUTED : ToolUi.BLUE);
        selectedFile.setText(selectedUri == null
                ? "最大 512 MiB"
                : displayName());
    }

    private void selectFormat(String format) {
        selectedFormat = allowedFormat(format) ? format : "mp4";
        if ("webm".equals(selectedFormat)) webmButton.setChecked(true);
        else if ("mkv".equals(selectedFormat)) mkvButton.setChecked(true);
        else if ("mp3".equals(selectedFormat)) mp3Button.setChecked(true);
        else mp4Button.setChecked(true);
    }

    private void syncAudioChoice() {
        if (audioOnly == null) return;
        boolean audioFormat = "mp3".equals(selectedFormat);
        if (audioFormat) audioOnly.setChecked(true);
        audioOnly.setEnabled(!audioFormat);
        updateStartState();
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) return safeName(cursor.getString(index));
            }
        } catch (RuntimeException ignored) {
            // A provider may not expose metadata. The conversion manager still
            // performs the authoritative URI permission and size checks.
        }
        return "所选媒体";
    }

    private String displayName() {
        return TextUtils.isEmpty(selectedName) ? "所选媒体" : safeName(selectedName);
    }

    private static String displayName(VideoConversions.Item item) {
        return TextUtils.isEmpty(item.fileName) ? "转换任务" : safeName(item.fileName);
    }

    private static String normalizeMime(String mime) {
        if (TextUtils.isEmpty(mime)) return "application/octet-stream";
        String value = mime.trim().toLowerCase(Locale.ROOT);
        if (value.length() > 160 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            return "application/octet-stream";
        }
        return value;
    }

    private static boolean allowedMime(String mime) {
        String value = normalizeMime(mime);
        return value.startsWith("video/")
                || value.startsWith("audio/")
                || "application/octet-stream".equals(value)
                || "application/vnd.apple.mpegurl".equals(value)
                || "application/x-mpegurl".equals(value);
    }

    private static boolean allowedFormat(String format) {
        return "mp4".equals(format) || "webm".equals(format)
                || "mkv".equals(format) || "mp3".equals(format);
    }

    private static String safeName(String raw) {
        if (raw == null) return "";
        String value = raw.replace('\r', ' ').replace('\n', ' ')
                .replace('/', ' ').replace('\\', ' ').trim();
        if (value.length() > 120) value = value.substring(0, 120);
        return value;
    }

    private static String stateLabel(TaskState state) {
        if (state == null) return "状态未知";
        switch (state) {
            case ACCEPTED: return "已接收";
            case RUNNING: return "正在处理";
            case PAUSED: return "已暂停";
            case COMPLETED: return "已完成";
            case FAILED: return "未完成";
            case CANCELLED: return "已取消";
            default: return "状态未知";
        }
    }

    private static boolean active(TaskState state) {
        return state == TaskState.ACCEPTED || state == TaskState.RUNNING
                || state == TaskState.PAUSED;
    }

    private final class TaskRow {
        final LinearLayout card;
        final TextView title;
        final TextView state;
        final TextView detail;
        final LinearProgressIndicator progress;
        final TextView cancel;
        final TextView open;
        final TextView share;
        final MaterialButton deleteButton;

        TaskRow(String id) {
            card = ToolUi.card(VideoConvertActivity.this);
            title = ToolUi.text(VideoConvertActivity.this, "转换任务", 16);
            title.setTypeface(null, Typeface.BOLD);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            ToolUi.add(VideoConvertActivity.this, card, title, 0);

            state = ToolUi.subtitle(VideoConvertActivity.this, "已接收");
            state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            ToolUi.add(VideoConvertActivity.this, card, state, 8);

            progress = new LinearProgressIndicator(VideoConvertActivity.this);
            progress.setMax(100);
            progress.setIndicatorColor(JianV3.VIDEO_INK);
            progress.setTrackColor(JianV3.VIDEO_FILL);
            ToolUi.add(VideoConvertActivity.this, card, progress, 12);

            detail = ToolUi.subtitle(VideoConvertActivity.this, "");
            ToolUi.add(VideoConvertActivity.this, card, detail, 8);

            cancel = materialButton("取消转换", com.google.android.material.R.attr.materialButtonTonalStyle, "close",
                    () -> {
                        VideoConversions.Item current = findItem(id);
                        if (current != null) cancelTask(current);
                    });
            open = materialButton("打开", com.google.android.material.R.attr.materialButtonStyle, null,
                    () -> {
                        VideoConversions.Item current = findItem(id);
                        if (current != null) openResult(current);
                    });
            share = materialButton("分享", com.google.android.material.R.attr.materialButtonTonalStyle, "share",
                    () -> {
                        VideoConversions.Item current = findItem(id);
                        if (current != null) shareResult(current);
                    });
            deleteButton = materialButton("删除结果", androidx.appcompat.R.attr.borderlessButtonStyle, "trash",
                    () -> {
                        VideoConversions.Item current = findItem(id);
                        if (current != null) confirmDeleteResult(current);
                    });
            deleteButton.setTextColor(JianUi.stateColors(JianUi.ERROR, JianUi.ERROR));
            deleteButton.setIconTint(JianUi.stateColors(JianUi.ERROR, JianUi.ERROR));
            ToolUi.add(VideoConvertActivity.this, card, cancel, 12);
            ToolUi.row(VideoConvertActivity.this, card, open, share);
            ToolUi.add(VideoConvertActivity.this, card, deleteButton, 8);
        }

        void render(VideoConversions.Item item) {
            String format = allowedFormat(item.format)
                    ? item.format.toUpperCase(Locale.ROOT) : "媒体";
            title.setText(format + " · " + displayName(item));
            String label = stateLabel(item.state);
            updateStatus(state, label);
            state.setTextColor(item.state == TaskState.FAILED ? ToolUi.ERROR
                    : item.state == TaskState.COMPLETED ? ToolUi.SUCCESS
                    : item.state == TaskState.ACCEPTED || item.state == TaskState.PAUSED ? ToolUi.WARNING
                    : ToolUi.MUTED);

            boolean running = active(item.state);
            boolean unknown = item.progress < 0 && running;
            int percent = item.state == TaskState.COMPLETED ? 100 : Math.min(100, item.progress);
            boolean hasProgress = unknown || percent >= 0;
            progress.setVisibility(hasProgress ? View.VISIBLE : View.GONE);
            if (hasProgress) {
                progress.setIndicatorColor(item.state == TaskState.COMPLETED ? ToolUi.SUCCESS : JianV3.VIDEO_INK);
                progress.setIndeterminate(unknown);
                if (!unknown) progress.setProgressCompat(percent, false);
                progress.setContentDescription(displayName(item) + "，"
                        + (unknown ? "进度未知" : percent + "%"));
            }

            String message;
            if ((item.state == TaskState.COMPLETED && "转换完成".equals(item.message))
                    || (item.state == TaskState.CANCELLED && "转换已取消".equals(item.message))) {
                message = null;
            } else {
                message = item.message;
            }
            updateStatus(detail, message);

            cancel.setVisibility(running ? View.VISIBLE : View.GONE);
            boolean hasOutput = item.uri != null;
            open.setVisibility(hasOutput ? View.VISIBLE : View.GONE);
            share.setVisibility(hasOutput ? View.VISIBLE : View.GONE);
            deleteButton.setVisibility(hasOutput ? View.VISIBLE : View.GONE);
        }
    }

    private VideoConversions.Item findItem(String id) {
        try {
            for (VideoConversions.Item item : VideoConversions.get(this).list()) {
                if (item != null && id.equals(item.id)) return item;
            }
        } catch (RuntimeException ignored) {
            // The caller reports a fixed message without exposing an exception.
        }
        return null;
    }
}

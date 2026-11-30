// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.jianapp.archive.ArchiveEntry;
import cn.jianapp.archive.ArchiveTasks;
import cn.jianapp.archive.core.ArchiveEngine;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** In-host archive workbench. Password widgets are deliberately excluded from view saved state. */
public final class ArchiveActivity extends Activity implements ArchiveTasks.Listener {
    private static final int PICK_FILES = 841, PICK_ARCHIVE = 842, PICK_FOLDER = 843,
            EXTRACT_TREE = 845, CREATE_PARENT = 847;
    private ArchiveTasks tasks;
    private final ArrayList<Uri> sources = new ArrayList<>();
    private final ArrayList<View> configuration = new ArrayList<>();
    private Uri sourceTree;
    private String mode = "create", selectedTask;
    private ArchiveEngine.Format format = ArchiveEngine.Format.ZIP;
    private LinearLayout history, form, sourceSummary;
    private TextView status, progressText;
    private ProgressBar progress;
    private EditText password, archiveName;
    private TextView nameLabel;
    private MaterialButton start, inspect, cancel, openOutput, showCatalog;
    private MaterialButton createMode, extractMode;
    private RadioGroup formats;
    private Pending pending;
    private boolean restoredPickerWithoutPassword, attached;
    private boolean submitting;
    private String renderedHistory = "";
    private String retainedName;

    private static final class Pending {
        final ArchiveTasks.Operation operation;
        final List<Uri> sources;
        final Uri tree;
        final String outputName;
        final ArchiveEngine.Format format;
        char[] password;
        Pending(ArchiveTasks.Operation operation, List<Uri> sources, Uri tree, String outputName, ArchiveEngine.Format format, char[] password) {
            this.operation = operation; this.sources = new ArrayList<>(sources); this.tree = tree;
            this.outputName = outputName; this.format = format; this.password = password;
        }
        void wipe() { if (password != null) { Arrays.fill(password, '\0'); password = null; } }
    }

    private static final class UiMemory {
        final Pending pending; final String name;
        UiMemory(Pending pending, String name) { this.pending = pending; this.name = name; }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        tasks = ArchiveTasks.get(this);
        if (saved != null) {
            mode = saved.getString("mode", "create"); selectedTask = saved.getString("task");
            format = saved.getBoolean("seven") ? ArchiveEngine.Format.SEVEN_Z : ArchiveEngine.Format.ZIP;
            readSelection(saved.getParcelableArrayList("sources"), saved.getParcelable("tree"));
            Object retained = getLastNonConfigurationInstance();
            if (retained instanceof UiMemory value) { pending = value.pending; retainedName = value.name; }
            restoredPickerWithoutPassword = pending == null && saved.getBoolean("picker");
        } else applyIntent(getIntent());
        build(); renderSelection(); changed();
        if (saved != null && saved.getBoolean("passwordEntered") && pending == null)
            status.setText("密码未保存，请按需重新输入。");
    }

    @SuppressWarnings("deprecation")
    private void applyIntent(Intent intent) {
        selectedTask = intent.getStringExtra(ArchiveEntry.TASK);
        String requested = intent.getStringExtra(ArchiveEntry.MODE);
        if ("extract".equals(requested) || "create".equals(requested)) mode = requested;
        try { readSelection(intent.getParcelableArrayListExtra(ArchiveEntry.SOURCES), intent.getParcelableExtra(ArchiveEntry.SOURCE_TREE)); }
        catch (RuntimeException ignored) { sources.clear(); sourceTree = null; }
    }

    private void readSelection(ArrayList<Uri> values, Uri tree) {
        sources.clear(); sourceTree = null;
        if (values != null && !values.isEmpty()) ArchiveEntry.requireSelection(values);
        if (values != null) for (Uri value : values) {
            if (sources.size() == ArchiveEntry.MAX_SELECTION) break;
            ArchiveEntry.requireContent(value); if (!sources.contains(value)) sources.add(value);
        }
        if (tree != null) { ArchiveEntry.requireContent(tree); sourceTree = tree; }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra(ArchiveEntry.TASK)) { selectedTask = intent.getStringExtra(ArchiveEntry.TASK); changed(); return; }
        if (tasks.active() || pending != null) { message("请先完成或取消当前任务。"); return; }
        setIntent(intent); applyIntent(intent); renderSelection(); changed();
    }

    private void build() {
        ToolUi.window(this);
        LinearLayout root = column(); root.setBackgroundColor(ToolUi.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
            view.setPadding(bars.left, bars.top, bars.right, bottom); return insets;
        });
        LinearLayout toolbar = row(); toolbar.setMinimumHeight(dp(56)); toolbar.setPadding(dp(8), 0, dp(8), 0);
        toolbar.addView(MaterialUi.iconAction(this, AppIcons.resource("back"), "返回", this::onBackPressed), square());
        TextView heading = ToolUi.text(this, "压缩与解压", 20); heading.setTypeface(null, Typeface.BOLD);
        heading.setSingleLine(true); heading.setEllipsize(TextUtils.TruncateAt.END);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        toolbar.addView(MaterialUi.iconAction(this, AppIcons.resource("info"), "格式与限制", this::capabilities), square());
        root.addView(toolbar);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        LinearLayout page = column(); page.setPadding(dp(16), dp(8), dp(16), dp(24)); scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout modeRow = row();
        createMode = button("压缩", false, AppIcons.resource("package"), () -> switchMode("create"));
        extractMode = button("解压", false, AppIcons.resource("folder"), () -> switchMode("extract"));
        for (MaterialButton choice : new MaterialButton[]{createMode, extractMode}) {
            choice.setStrokeWidth(dp(2));
            choice.setStrokeColor(new ColorStateList(new int[][]{{android.R.attr.state_selected}, {}},
                    new int[]{JianV3.FILES_INK, android.graphics.Color.TRANSPARENT}));
            configuration.add(choice);
        }
        modeRow.addView(createMode, equal(0)); modeRow.addView(extractMode, equal(8));
        ToolUi.add(this, page, modeRow, 0);

        form = column(); ToolUi.add(this, page, form, 12);
        sourceSummary = column(); ToolUi.add(this, form, sourceSummary, 0);
        MaterialButton select = button("选择文件", false, AppIcons.resource("file"), this::pickFiles);
        MaterialButton folder = button("选择文件夹", false, AppIcons.resource("folder"), this::pickFolder);
        configuration.add(select); configuration.add(folder);
        ToolUi.add(this, form, select, 8); ToolUi.add(this, form, folder, 6);
        folder.setTag("folder");
        formats = new RadioGroup(this); formats.setOrientation(RadioGroup.HORIZONTAL); formats.setGravity(Gravity.CENTER_VERTICAL);
        RadioButton zip = radio("ZIP", 1), seven = radio("7z", 2);
        formats.addView(zip, equal(0)); formats.addView(seven, equal(8));
        formats.check(format == ArchiveEngine.Format.ZIP ? 1 : 2);
        formats.setOnCheckedChangeListener((group, id) -> format = id == 2 ? ArchiveEngine.Format.SEVEN_Z : ArchiveEngine.Format.ZIP);
        ToolUi.add(this, form, formats, 12); configuration.add(zip); configuration.add(seven);
        nameLabel = ToolUi.text(this, "名称", 14); ToolUi.add(this, form, nameLabel, 8);
        archiveName = ToolUi.input(this, "归档名称"); archiveName.setSingleLine(true);
        archiveName.setSaveEnabled(false); archiveName.setFreezesText(false);
        archiveName.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        archiveName.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        archiveName.setText(retainedName == null ? "归档" : retainedName);
        archiveName.setContentDescription("归档名称");
        ToolUi.add(this, form, archiveName, 4); configuration.add(archiveName);
        TextView passwordLabel = ToolUi.text(this, "密码（可选）", 14);
        ToolUi.add(this, form, passwordLabel, 12);
        password = ToolUi.input(this, "密码"); password.setContentDescription("归档密码，仅本次使用");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSingleLine(true); password.setSaveEnabled(false); password.setFreezesText(false);
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        password.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        password.setFilters(new InputFilter[]{new InputFilter.LengthFilter(256)});
        ToolUi.add(this, form, password, 4); configuration.add(password);
        start = button("选择保存位置", true, AppIcons.resource("save"), this::chooseDestination);
        inspect = button("查看目录", false, AppIcons.resource("list"), this::inspect);
        ToolUi.add(this, form, start, 12); ToolUi.add(this, form, inspect, 6);
        configuration.add(start); configuration.add(inspect);

        status = ToolUi.status(this, "请选择来源。"); status.setMaxLines(Integer.MAX_VALUE); status.setEllipsize(null);
        status.setTextIsSelectable(true); ToolUi.add(this, page, status, 16);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); progress.setMax(100);
        ToolUi.add(this, page, progress, 8);
        progressText = ToolUi.subtitle(this, ""); ToolUi.add(this, page, progressText, 4);
        cancel = button("取消任务", false, AppIcons.resource("close"), () -> { if (selectedTask != null) tasks.cancel(selectedTask); });
        ToolUi.add(this, page, cancel, 8);
        openOutput = button("查看输出位置", false, AppIcons.resource("folder"), this::openOutput);
        showCatalog = button("归档目录", false, AppIcons.resource("list"), this::catalog);
        ToolUi.add(this, page, openOutput, 6); ToolUi.add(this, page, showCatalog, 6);
        TextView taskHeading = ToolUi.text(this, "任务", 16); taskHeading.setTypeface(null, Typeface.BOLD);
        ToolUi.add(this, page, taskHeading, 20);
        history = column(); ToolUi.add(this, page, history, 4);
        setContentView(root);
    }

    private RadioButton radio(String label, int id) {
        RadioButton button = new RadioButton(this); button.setId(id); button.setText(label); button.setMinHeight(dp(48));
        return button;
    }

    private void switchMode(String value) {
        if (pending != null || tasks.active()) return;
        if (!mode.equals(value)) { mode = value; sources.clear(); sourceTree = null; password.getText().clear(); }
        selectedTask = null; renderSelection(); changed();
    }

    private void renderSelection() {
        createMode.setSelected("create".equals(mode)); extractMode.setSelected("extract".equals(mode));
        sourceSummary.removeAllViews();
        TextView selected = ToolUi.text(this, sources.isEmpty() ? "未选择来源" : "已选择 " + sources.size() + " 项", 15);
        ToolUi.add(this, sourceSummary, selected, 0);
        if (!sources.isEmpty()) {
            TextView details = ToolUi.button(this, "查看选择", () -> {
                String[] paths = new String[sources.size()];
                for (int i = 0; i < paths.length; i++) paths[i] = sources.get(i).getLastPathSegment();
                new MaterialAlertDialogBuilder(this).setTitle("已选来源").setItems(paths, null).setPositiveButton("返回", null).show();
            });
            ToolUi.add(this, sourceSummary, details, 4);
        }
        formats.setVisibility("create".equals(mode) ? View.VISIBLE : View.GONE);
        archiveName.setVisibility("create".equals(mode) ? View.VISIBLE : View.GONE);
        nameLabel.setVisibility("create".equals(mode) ? View.VISIBLE : View.GONE);
        form.findViewWithTag("folder").setVisibility("create".equals(mode) ? View.VISIBLE : View.GONE);
        inspect.setVisibility("extract".equals(mode) ? View.VISIBLE : View.GONE);
        start.setText("create".equals(mode) ? "压缩到…" : "解压到…");
    }

    private void pickFiles() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, "create".equals(mode));
        launchPicker(intent, "create".equals(mode) ? PICK_FILES : PICK_ARCHIVE);
    }

    private void pickFolder() {
        launchPicker(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK_FOLDER);
    }

    private void chooseDestination() {
        if (sources.isEmpty()) { message("请先选择来源。"); return; }
        if (!tasks.ready() || tasks.active() || submitting || tasks.hostSubmissionPending()) { message("请先完成当前任务。"); return; }
        if (pending != null) return;
        ArchiveTasks.Operation operation = "create".equals(mode) ? ArchiveTasks.Operation.CREATE : ArchiveTasks.Operation.EXTRACT;
        String name;
        try { name = operation == ArchiveTasks.Operation.CREATE ? ArchiveTasks.archiveName(archiveName.getText().toString(), format) : null; }
        catch (IllegalArgumentException error) { message(error.getMessage()); return; }
        pending = new Pending(operation, sources, sourceTree, name, format, takePassword());
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        launchPicker(intent, operation == ArchiveTasks.Operation.CREATE ? CREATE_PARENT : EXTRACT_TREE);
    }

    private void inspect() {
        if (sources.size() != 1) { message("请选择一个压缩包。"); return; }
        if (pending != null || tasks.active()) return;
        try {
            selectedTask = tasks.submit(ArchiveTasks.Operation.INSPECT, sources, sourceTree, null, null, format, takePassword());
            changed();
        } catch (RuntimeException error) { message(error.getMessage()); }
    }

    private char[] takePassword() {
        android.text.Editable value = password.getText();
        char[] chars = new char[value.length()]; value.getChars(0, value.length(), chars, 0); value.clear();
        return chars.length == 0 ? null : chars;
    }

    private void launchPicker(Intent intent, int request) {
        try { startActivityForResult(intent, request); }
        catch (ActivityNotFoundException | SecurityException error) {
            if (pending != null) { pending.wipe(); pending = null; }
            message("系统文件选择器不可用，请从文件管理器选择。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_FILES && request != PICK_ARCHIVE && request != PICK_FOLDER
                && request != EXTRACT_TREE && request != CREATE_PARENT) return;
        if (result != RESULT_OK || data == null || (data.getData() == null && data.getClipData() == null)) {
            if (pending != null) { pending.wipe(); pending = null; }
            restoredPickerWithoutPassword = false; changed();
            status.setText("已取消选择，未写入文件。"); return;
        }
        try {
            if (request == CREATE_PARENT || request == EXTRACT_TREE) {
                Uri target = data.getData(); ArchiveEntry.requireContent(target); persistGrant(target, data, true);
                if (!DocumentsContract.isTreeUri(target)) throw new IllegalArgumentException("请选择目标文件夹");
                if (pending == null || restoredPickerWithoutPassword) {
                    restoredPickerWithoutPassword = false;
                    if (pending != null) { pending.wipe(); pending = null; }
                    message("操作已中断，名称和密码未保存。请重新选择；尚未创建目标。"); return;
                }
                Pending input = pending; pending = null;
                try {
                    if (input.password == null) {
                        if (!tasks.hostEntryAvailable()) throw new IllegalStateException("归档任务中心尚未就绪，请稍后重试。");
                        submitThroughCenter(input, target);
                    } else {
                        selectedTask = tasks.submit(input.operation, input.sources, input.tree, target, input.outputName, input.format, input.password);
                    }
                }
                finally { input.wipe(); }
                changed(); return;
            }
            ArrayList<Uri> selected = new ArrayList<>();
            if (data.getClipData() != null) {
                ClipData clip = data.getClipData();
                if (clip.getItemCount() > ArchiveEntry.MAX_SELECTION) throw new IllegalArgumentException("一次最多选择 256 项");
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri(); ArchiveEntry.requireContent(uri);
                    if (!selected.contains(uri)) selected.add(uri);
                }
            } else { ArchiveEntry.requireContent(data.getData()); selected.add(data.getData()); }
            ArchiveEntry.requireSelection(selected);
            if (request != PICK_FILES && selected.size() != 1) throw new IllegalArgumentException("请选择一项");
            for (Uri uri : selected) persistGrant(uri, data, false);
            sources.clear(); sources.addAll(selected);
            sourceTree = request == PICK_FOLDER ? selected.get(0) : null;
            selectedTask = null; renderSelection(); changed(); status.setText("已选择来源。");
        } catch (RuntimeException error) {
            if (pending != null) { pending.wipe(); pending = null; }
            message(error instanceof SecurityException ? "文件授权不可用，请重新选择。" : error.getMessage());
        }
    }

    private void persistGrant(Uri uri, Intent returned, boolean write) {
        int flags = returned.getFlags();
        int access = flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION | (write ? Intent.FLAG_GRANT_WRITE_URI_PERMISSION : 0));
        if ((flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0 && access != 0) {
            try { getContentResolver().takePersistableUriPermission(uri, access); }
            catch (SecurityException ignored) { /* The existing temporary grant may still be used for this run. */ }
        }
    }

    private void submitThroughCenter(Pending input, Uri target) {
        ArrayList<String> refs = new ArrayList<>();
        for (Uri source : input.sources) refs.add(source.toString());
        boolean create = input.operation == ArchiveTasks.Operation.CREATE;
        cn.jianapp.contract.ResourceSet resources = new cn.jianapp.contract.ResourceSet(refs,
                create && input.tree != null ? input.tree.toString() : null, target.toString());
        java.util.Map<String, String> parameters = new java.util.LinkedHashMap<>();
        if (create) {
            parameters.put("format", input.format == ArchiveEngine.Format.SEVEN_Z ? "7z" : "zip");
            parameters.put("fileName", input.outputName);
        }
        cn.jianapp.contract.Request request = cn.jianapp.contract.Request.startResources(java.util.UUID.randomUUID().toString(),
                create ? cn.jianapp.archive.ArchiveCapabilityHandler.CREATE : cn.jianapp.archive.ArchiveCapabilityHandler.EXTRACT,
                resources, parameters);
        // Shared admission state survives Activity recreation before the backend row exists.
        tasks.beginHostSubmission();
        submitting = true;
        new Thread(() -> {
            cn.jianapp.contract.Response response;
            try { response = tasks.startFromHost(this, request); }
            catch (RuntimeException failure) { response = null; }
            finally { tasks.endHostSubmission(); }
            cn.jianapp.contract.Response finalResponse = response;
            runOnUiThread(() -> {
                submitting = false;
                if (isDestroyed() || isFinishing()) return;
                if (finalResponse != null && finalResponse.task != null) selectedTask = finalResponse.task.taskId;
                changed();
                if (finalResponse == null) message("任务提交结果未确认，请先查看任务记录和目标位置，勿重复操作。");
                else if (finalResponse.errorCode != cn.jianapp.contract.ErrorCode.OK) message(finalResponse.message);
                else if (finalResponse.task != null && finalResponse.task.state == cn.jianapp.contract.TaskState.FAILED)
                    message(finalResponse.task.message);
            });
        }, "archive-host-submit").start();
    }

    @Override public void changed() {
        if (isDestroyed() || status == null) return;
        List<ArchiveTasks.Snapshot> all = tasks.list();
        ArchiveTasks.Snapshot selected = selectedTask == null ? null : tasks.get(selectedTask);
        if (selected == null) for (ArchiveTasks.Snapshot task : all) if (task.active()) { selected = task; selectedTask = task.id; break; }
        boolean active = tasks.active();
        for (View view : configuration) view.setEnabled(tasks.ready() && !active && pending == null && !submitting && !tasks.hostSubmissionPending());
        cancel.setVisibility(selected != null && selected.active() ? View.VISIBLE : View.GONE);
        progress.setVisibility(selected != null && selected.active() ? View.VISIBLE : View.GONE);
        progressText.setVisibility(selected == null ? View.GONE : View.VISIBLE);
        openOutput.setVisibility(selected != null && !selected.active() && selected.output != null ? View.VISIBLE : View.GONE);
        showCatalog.setVisibility(selected != null && selected.catalog != null ? View.VISIBLE : View.GONE);
        if (selected != null) {
            String message = selected.message;
            if (!tasks.journalError().isEmpty()) message += "\n" + tasks.journalError();
            status.setText(message);
            int color = selected.state == ArchiveTasks.State.FAILED || selected.state == ArchiveTasks.State.INTERRUPTED ? ToolUi.ERROR
                    : selected.state == ArchiveTasks.State.SUCCEEDED ? ToolUi.SUCCESS : ToolUi.TEXT_SECONDARY;
            status.setTextColor(color);
            progress.setIndeterminate(selected.total <= 0);
            progress.setProgress(selected.total > 0 ? (int) Math.min(100, selected.bytes * 100.0 / selected.total) : 0);
            progressText.setText(Formatter.formatShortFileSize(this, Math.max(0, selected.bytes)) + " · " + selected.entries + " 项");
        } else {
            status.setText(tasks.journalError().isEmpty() ? sources.isEmpty() ? "请选择来源。" : "已选择来源。" : tasks.journalError());
            status.setTextColor(ToolUi.TEXT_SECONDARY);
        }
        StringBuilder key = new StringBuilder();
        for (ArchiveTasks.Snapshot task : all) key.append(task.id).append(task.state).append(task.id.equals(selectedTask));
        if (!key.toString().equals(renderedHistory)) {
            renderedHistory = key.toString(); history.removeAllViews();
            for (ArchiveTasks.Snapshot task : all) {
                String title = task.name + " · " + stateName(task.state);
                MaterialButton item = MaterialUi.groupRow(this, AppIcons.resource("package"), title, () -> { selectedTask = task.id; changed(); });
                item.setSelected(task.id.equals(selectedTask)); ToolUi.add(this, history, item, 0);
            }
        }
    }

    private void catalog() {
        ArchiveTasks.Snapshot task = selectedTask == null ? null : tasks.get(selectedTask);
        if (task == null || task.catalog == null) { message("请重新读取目录。"); return; }
        ArrayList<String> labels = new ArrayList<>();
        for (ArchiveEngine.Entry entry : task.catalog.entries) labels.add((entry.directory ? "▸ " : "") + entry.name
                + (entry.size >= 0 && !entry.directory ? "  " + Formatter.formatShortFileSize(this, entry.size) : ""));
        new MaterialAlertDialogBuilder(this).setTitle("归档目录 · " + labels.size() + " 项")
                .setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels), null)
                .setPositiveButton("返回", null).show();
    }

    private void openOutput() {
        ArchiveTasks.Snapshot task = selectedTask == null ? null : tasks.get(selectedTask);
        if (task == null || task.output == null) return;
        try {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(task.outputMime)) {
                Uri location = task.output;
                if (DocumentsContract.isTreeUri(location)) {
                    try { DocumentsContract.getDocumentId(location); }
                    catch (IllegalArgumentException ignored) { location = DocumentsContract.buildDocumentUriUsingTree(location, DocumentsContract.getTreeDocumentId(location)); }
                }
                Intent files = new Intent(Intent.ACTION_VIEW).setDataAndType(location, task.outputMime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                files.setClipData(ClipData.newRawUri("输出目录", location));
                startActivity(files);
            } else {
                mode = "extract"; sources.clear(); sources.add(task.output); sourceTree = null;
                selectedTask = null; renderSelection(); changed(); status.setText("可查看新归档目录或解压。");
            }
        } catch (RuntimeException error) {
            new MaterialAlertDialogBuilder(this).setTitle("输出位置").setMessage(task.output.toString())
                    .setPositiveButton("返回", null).show();
        }
    }

    private void capabilities() {
        new MaterialAlertDialogBuilder(this).setTitle("格式与限制").setMessage(ArchiveEngine.capabilities()
                + "\n\n来源累计最多 2 GiB，解压最多 4 GiB / 20000 项 / 32 层。处理使用本机临时空间；原文件保留。"
                + "\n\n密码仅本次使用，不保存。ZIP/7z 创建为内容加密，文件名仍可见。"
                + "\n\n填写名称后选择目标文件夹，应用创建唯一新归档。解压使用唯一新目录。"
                + "失败或取消会保留目标中的空文件或不完整内容，可从任务查看位置。"
                + "\n\n仅写入可核验身份和空内容的本地普通文件；部分云盘或流式提供方无法满足检查。"
                + "同一文件仍可能被其他应用同时改写，处理期间请勿修改目标。")
                .setPositiveButton("知道了", null).show();
    }

    private void message(String text) {
        String value = text == null ? "暂时无法操作，请重新选择。" : text;
        status.setText(value); new MaterialAlertDialogBuilder(this).setMessage(value).setPositiveButton("知道了", null).show();
    }
    private static String stateName(ArchiveTasks.State state) {
        return switch (state) { case QUEUED -> "等待"; case RUNNING -> "进行中"; case SUCCEEDED -> "完成";
            case FAILED -> "失败"; case CANCELLED -> "取消"; case INTERRUPTED -> "中断"; };
    }
    @Override protected void onStart() { super.onStart(); attached = true; tasks.attach(this); }
    @Override protected void onStop() { attached = false; tasks.detach(this); super.onStop(); }
    @Override public Object onRetainNonConfigurationInstance() { return new UiMemory(pending, archiveName.getText().toString()); }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("mode", mode); state.putString("task", selectedTask); state.putBoolean("seven", format == ArchiveEngine.Format.SEVEN_Z);
        state.putParcelableArrayList("sources", new ArrayList<>(sources)); state.putParcelable("tree", sourceTree);
        state.putBoolean("picker", pending != null || restoredPickerWithoutPassword); state.putBoolean("passwordEntered", password.length() > 0);
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy() {
        if (attached) tasks.detach(this);
        password.getText().clear();
        if (!isChangingConfigurations() && pending != null) pending.wipe();
        super.onDestroy();
    }
    private MaterialButton button(String text, boolean primary, int icon, Runnable action) {
        MaterialButton button = new MaterialButton(this, null, primary ? com.google.android.material.R.attr.materialButtonStyle
                : com.google.android.material.R.attr.materialButtonTonalStyle);
        button.setText(text); button.setIconResource(icon); button.setMinHeight(dp(48)); button.setSingleLine(false);
        if (!primary) {
            int[][] states = {{-android.R.attr.state_enabled}, {}};
            button.setBackgroundTintList(new ColorStateList(states, new int[]{ToolUi.DISABLED_BG, JianV3.FILES_FILL}));
            ColorStateList ink = new ColorStateList(states, new int[]{ToolUi.DISABLED_TEXT, JianV3.FILES_INK});
            button.setTextColor(ink); button.setIconTint(ink);
        }
        button.setOnClickListener(v -> action.run()); return button;
    }
    private LinearLayout column() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view; }
    private LinearLayout row() { LinearLayout view = new LinearLayout(this); view.setGravity(Gravity.CENTER_VERTICAL); view.setBaselineAligned(false); return view; }
    private LinearLayout.LayoutParams equal(int start) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1); p.setMarginStart(dp(start)); return p; }
    private LinearLayout.LayoutParams square() { return new LinearLayout.LayoutParams(dp(48), dp(48)); }
    private int dp(int value) { return ToolUi.dp(this, value); }
}

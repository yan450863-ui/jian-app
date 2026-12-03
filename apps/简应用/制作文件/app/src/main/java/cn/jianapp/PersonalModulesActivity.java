package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PersonalModulesActivity extends Activity {
    private static final String MODE = "mode", GUIDE = "guide", RUN = "run", ID = "id";
    private static final String GUIDE_ASSET = "personal-modules/guide-v1.md";
    private static final String SAMPLE_ASSET = "personal-modules/sample-discount.json";
    private static final int PICK_MODULE = 601, SAVE_GUIDE = 602, SAVE_SAMPLE = 603;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<EditText> inputs = new ArrayList<>();
    private PersonalModuleStore store;
    private LinearLayout rows;
    private TextView status, importButton, result, copyResult;
    private CancellationSignal pendingRead;
    private boolean busy;
    private byte[] pendingConfirmation;
    private PersonalModule runtime;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        store = new PersonalModuleStore(this);
        String mode = getIntent().getStringExtra(MODE);
        if (GUIDE.equals(mode)) showGuide();
        else if (RUN.equals(mode)) showRunner(getIntent().getStringExtra(ID), savedState);
        else {
            showList();
            if (savedState != null) {
                byte[] pending = savedState.getByteArray("confirmation");
                if (pending != null) confirm(pending);
                else if (savedState.getString("reading") != null) importUri(Uri.parse(savedState.getString("reading")));
            }
        }
    }

    private Uri readingUri;

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (pendingConfirmation != null) state.putByteArray("confirmation", pendingConfirmation);
        if (readingUri != null) state.putString("reading", readingUri.toString());
        if (runtime != null) {
            state.putStringArrayList("inputs", collect());
            if (copyResult.getVisibility() == View.VISIBLE) state.putString("result", result.getText().toString());
        }
    }

    @Override protected void onDestroy() {
        if (pendingRead != null) pendingRead.cancel();
        io.shutdownNow();
        super.onDestroy();
    }

    private void showList() {
        LinearLayout page = ToolUi.page(this, "我的模块");
        importButton = ToolUi.primary(this, "导入模块 JSON", this::pickModule);
        ToolUi.add(this, page, importButton, 0);
        ToolUi.add(this, page, ToolUi.button(this, "模块制作说明", () ->
                startActivity(new Intent(this, PersonalModulesActivity.class).putExtra(MODE, GUIDE))), 8);
        status = ToolUi.status(this, "");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        ToolUi.add(this, page, status, 12);
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        ToolUi.add(this, page, rows, 12);
        refresh();
    }

    private void refresh() {
        rows.removeAllViews();
        List<String> ids;
        try { ids = store.ids(); }
        catch (IOException failure) { notice(failure.getMessage(), true); return; }
        if (ids.isEmpty()) {
            ToolUi.add(this, rows, ToolUi.status(this, "暂无自制模块"), 0);
            return;
        }
        ToolUi.section(this, rows, "已导入", null);
        for (String id : ids) {
            try { addRow(id, store.get(id)); }
            catch (IOException failure) { addRow(id, null); }
        }
    }

    private void addRow(String id, PersonalModule module) {
        LinearLayout content = ToolUi.groupCard(this);
        String name = module == null ? id : module.name;
        TextView title = ToolUi.text(this, name, 16);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        ToolUi.add(this, content, title, 0);
        if (module != null && !module.description.isEmpty()) {
            ToolUi.add(this, content, ToolUi.subtitle(this, module.description), 4);
        }
        ToolUi.add(this, content, ToolUi.subtitle(this, module == null ? "文件无法读取，可移除后重新导入" :
                "v" + module.version + "  ·  " + id), 4);
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        if (module != null) {
            TextView open = ToolUi.button(this, "打开", () -> {
                if (!busy) startActivity(new Intent(this, PersonalModulesActivity.class)
                        .putExtra(MODE, RUN).putExtra(ID, id));
            });
            open.setContentDescription("打开 " + name);
            actions.addView(open, new LinearLayout.LayoutParams(0, -2, 1));
        }
        ImageButton remove = AppIcons.button(this, "trash", "移除 " + name, () -> remove(id, name));
        actions.addView(remove, new LinearLayout.LayoutParams(ToolUi.dp(this, 48), ToolUi.dp(this, 48)));
        ToolUi.add(this, content, actions, 8);
        ToolUi.add(this, rows, content, 8);
    }

    private void remove(String id, String name) {
        if (busy) return;
        new AlertDialog.Builder(this).setTitle("移除「" + name + "」？")
                .setMessage("你可以用原 JSON 再次导入。")
                .setNegativeButton("取消", null).setPositiveButton("移除", (dialog, which) -> {
                    try {
                        store.remove(id);
                        notice("已移除「" + name + "」。", false);
                        refresh();
                    } catch (IOException failure) { notice(failure.getMessage(), true); }
                }).show();
    }

    private void pickModule() {
        if (busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try { startActivityForResult(intent, PICK_MODULE); }
        catch (android.content.ActivityNotFoundException failure) { notice("找不到系统文件选择器。", true); }
    }

    @Override protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        if (code != RESULT_OK || data == null || data.getData() == null) return;
        if (request == PICK_MODULE && importButton != null) importUri(data.getData());
        if ((request == SAVE_GUIDE || request == SAVE_SAMPLE) && GUIDE.equals(getIntent().getStringExtra(MODE))) {
            writeAsset(data.getData(), request == SAVE_GUIDE ? GUIDE_ASSET : SAMPLE_ASSET);
        }
    }

    private void importUri(Uri uri) {
        if (busy) return;
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            notice("请通过系统文件选择器选择模块 JSON。", true);
            return;
        }
        setBusy(true);
        notice("正在读取模块…", false);
        readingUri = uri;
        CancellationSignal cancellation = new CancellationSignal();
        pendingRead = cancellation;
        io.execute(() -> {
            byte[] data = null;
            String error = "无法读取文件，请重新选择模块 JSON。";
            try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "r", cancellation)) {
                if (fd != null) {
                    // The AutoCloseInputStream owns a duplicate so the descriptor is closed only once.
                    try (InputStream stream = new ParcelFileDescriptor.AutoCloseInputStream(fd.dup())) {
                        data = PersonalModule.read(stream, PersonalModule.MAX_BYTES);
                    }
                }
            } catch (IOException failure) {
                if (failure.getMessage() != null && failure.getMessage().startsWith("文件过大")) error = failure.getMessage();
            } catch (RuntimeException inaccessible) { /* A provider may revoke access while opening the file. */ }
            byte[] loaded = data;
            String detail = error;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                readingUri = null;
                pendingRead = null;
                setBusy(false);
                if (loaded == null) notice(detail, true);
                else confirm(loaded);
            });
        });
    }

    private void confirm(byte[] data) {
        try {
            PersonalModule module = PersonalModule.parse(data);
            PersonalModule current = store.get(module.id);
            if (current != null && current.version >= module.version) {
                notice("已导入 v" + current.version + "。更新时请提高 JSON 的 version。", true);
                return;
            }
            boolean updating = current != null;
            String version = updating ? "v" + current.version + " → v" + module.version : "v" + module.version;
            String summary = module.name + "\n" + module.id + "  ·  " + version;
            if (!module.description.isEmpty()) summary += "\n\n" + module.description;
            status.setVisibility(View.GONE);
            pendingConfirmation = data;
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle(updating ? "更新自制模块" : "导入自制模块")
                    .setMessage(summary).setNegativeButton("取消", null)
                    .setPositiveButton(updating ? "更新" : "导入", (d, which) -> {
                        try {
                            store.save(module, data, updating ? current.version : null);
                            notice((updating ? "已更新「" : "已导入「") + module.name + "」。", false);
                            refresh();
                        } catch (IOException failure) { notice(failure.getMessage(), true); }
                    }).create();
            dialog.setOnDismissListener(d -> pendingConfirmation = null);
            dialog.show();
        } catch (IOException failure) { notice(failure.getMessage(), true); }
    }

    private void setBusy(boolean busy) {
        this.busy = busy;
        if (importButton != null) importButton.setEnabled(!busy);
    }

    private void notice(String message, boolean error) {
        status.setText(message);
        ToolUi.statusTone(this, status, error ? ToolUi.ERROR : ToolUi.TEXT_SECONDARY,
                error ? ToolUi.ERROR_CONTAINER : ToolUi.SURFACE_GROUP);
        status.setVisibility(View.VISIBLE);
    }

    private void showGuide() {
        LinearLayout page = ToolUi.page(this, "模块制作说明");
        status = ToolUi.status(this, "");
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        try {
            String guide = new String(readAsset(GUIDE_ASSET), StandardCharsets.UTF_8);
            ToolUi.add(this, page, ToolUi.primary(this, "复制给 AI", () -> copy("模块制作说明", guide, false)), 0);
            ToolUi.add(this, page, ToolUi.button(this, "导出制作说明", () ->
                    requestExport("text/plain", "简应用模块制作说明-v1.txt", SAVE_GUIDE)), 8);
            ToolUi.add(this, page, ToolUi.button(this, "导出示例 JSON", () ->
                    requestExport("application/json", "jian-discount.json", SAVE_SAMPLE)), 8);
            ToolUi.add(this, page, ToolUi.button(this, "试运行示例", () -> startActivity(new Intent(this,
                    PersonalModulesActivity.class).putExtra(MODE, RUN))), 8);
            ToolUi.add(this, page, status, 8);
            TextView body = ToolUi.text(this, guide, 15);
            body.setTextIsSelectable(true);
            ToolUi.add(this, page, body, 16);
        } catch (IOException failure) {
            ToolUi.add(this, page, status, 0);
            notice("无法读取内置制作说明。", true);
        }
    }

    private byte[] readAsset(String asset) throws IOException {
        try (InputStream stream = getAssets().open(asset)) { return PersonalModule.read(stream, PersonalModule.MAX_BYTES); }
    }

    private void requestExport(String mime, String title, int request) {
        if (busy) return;
        if (Build.VERSION.SDK_INT >= 29) {
            exportFile(request == SAVE_GUIDE ? GUIDE_ASSET : SAMPLE_ASSET, () -> saveToDownloads(mime, title));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, title);
        try { startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException failure) { notice("找不到系统文件保存窗口。", true); }
    }

    private void writeAsset(Uri uri, String asset) {
        if (busy || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) return;
        exportFile(asset, () -> uri);
    }

    private interface ExportTarget { Uri create() throws IOException; }

    private Uri saveToDownloads(String mime, String title) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, title);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/JianModules/");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法创建导出文件。");
        return uri;
    }

    private void exportFile(String asset, ExportTarget target) {
        setBusy(true);
        notice("正在保存…", false);
        boolean mediaStore = Build.VERSION.SDK_INT >= 29;
        io.execute(() -> {
            Uri uri = null;
            boolean saved = false;
            ContentResolver resolver = getContentResolver();
            try {
                byte[] bytes = readAsset(asset);
                uri = target.create();
                try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException("无法打开导出文件。");
                    out.write(bytes);
                }
                if (mediaStore) {
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    if (resolver.update(uri, ready, null, null) != 1) throw new IOException("无法完成文件导出。");
                }
                saved = true;
            } catch (IOException | RuntimeException failure) {
                if (mediaStore && uri != null) {
                    try { resolver.delete(uri, null, null); }
                    catch (RuntimeException ignored) { }
                }
            }
            boolean success = saved;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                setBusy(false);
                notice(success ? (mediaStore ? "已保存到 Download/JianModules。" : "已保存文件。")
                        : "保存失败，请检查可用空间后重试。", !success);
            });
        });
    }

    private void showRunner(String id, Bundle savedState) {
        try {
            runtime = id == null ? PersonalModule.parse(readAsset(SAMPLE_ASSET)) : store.get(id);
            if (runtime == null) throw new IOException();
        } catch (IOException failure) {
            LinearLayout page = ToolUi.page(this, "自制模块");
            ToolUi.add(this, page, ToolUi.status(this, "模块已移除或无法读取。"), 0);
            return;
        }
        LinearLayout page = ToolUi.page(this, runtime.name);
        page.setFocusableInTouchMode(true);
        if (!runtime.description.isEmpty()) ToolUi.add(this, page, ToolUi.subtitle(this, runtime.description), 0);
        status = ToolUi.status(this, "");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        for (PersonalModule.Field field : runtime.fields) {
            EditText input = ToolUi.input(this, "");
            input.setId(View.generateViewId());
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            input.setInputType(field.numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                    | InputType.TYPE_NUMBER_FLAG_SIGNED : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setSaveEnabled(false);
            input.setGravity(Gravity.START | (field.numeric ? Gravity.CENTER_VERTICAL : Gravity.TOP));
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(field.numeric ?
                    PersonalModule.MAX_NUMBER : PersonalModule.MAX_TEXT)});
            input.setMinLines(field.numeric ? 1 : 2);
            input.setMaxLines(field.numeric ? 1 : 5);
            TextView label = ToolUi.text(this, field.label, 15);
            label.setLabelFor(input.getId());
            ToolUi.add(this, page, label, 16);
            ToolUi.add(this, page, input, 4);
            inputs.add(input);
        }
        ToolUi.add(this, page, ToolUi.primary(this, "运行", this::run), 16);
        ToolUi.add(this, page, status, 8);
        result = ToolUi.status(this, "");
        result.setTextIsSelectable(true);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        result.setVisibility(View.GONE);
        ToolUi.add(this, page, result, 12);
        copyResult = ToolUi.button(this, "复制结果", () -> copy("模块结果", result.getText().toString(), true));
        copyResult.setVisibility(View.GONE);
        ToolUi.add(this, page, copyResult, 8);
        if (savedState != null) {
            ArrayList<String> values = savedState.getStringArrayList("inputs");
            if (values != null && values.size() == inputs.size()) {
                for (int i = 0; i < inputs.size(); i++) inputs.get(i).setText(values.get(i));
            }
            if (savedState.containsKey("result")) showResult(savedState.getString("result", ""));
        }
        page.requestFocus();
    }

    private ArrayList<String> collect() {
        ArrayList<String> values = new ArrayList<>();
        for (EditText input : inputs) values.add(input.getText().toString());
        return values;
    }

    private void run() {
        for (EditText input : inputs) input.setError(null);
        status.setVisibility(View.GONE);
        result.setVisibility(View.GONE);
        copyResult.setVisibility(View.GONE);
        try { showResult(runtime.run(collect())); }
        catch (PersonalModule.InputError invalid) {
            notice(invalid.getMessage(), true);
            for (int i = 0; i < runtime.fields.size(); i++) {
                if (runtime.fields.get(i).id.equals(invalid.fieldId)) {
                    inputs.get(i).setError(invalid.getMessage());
                    inputs.get(i).requestFocus();
                    break;
                }
            }
        }
    }

    private void showResult(String answer) {
        result.setText(answer);
        result.setVisibility(answer.isEmpty() ? View.GONE : View.VISIBLE);
        copyResult.setVisibility(answer.isEmpty() ? View.GONE : View.VISIBLE);
        if (answer.isEmpty()) notice("结果为空。", false);
    }

    private void copy(String label, String text, boolean sensitive) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) { notice("剪贴板不可用。", true); return; }
        ClipData data = ClipData.newPlainText(label, text);
        if (sensitive) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            data.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(data);
        notice("已复制。", false);
    }
}

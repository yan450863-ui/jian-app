package cn.jianapp;

import cn.jianui.JianUi;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A small, fully offline document utility. All document I/O happens off the UI thread. */
public final class MainActivity extends Activity {
    private static final int PICK_WORD = 21;
    private static final int SAVE_PDF = 22;
    private static final long MAX_INPUT_BYTES = 100L * 1024L * 1024L;
    private static final int WHITE = ToolUi.TEXT_PRIMARY;
    private static final int MUTED = ToolUi.TEXT_SECONDARY;
    private static final int BLUE = ToolUi.BRAND_STRONG;
    private static final int BG = ToolUi.BACKGROUND;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private ConverterClient converter;
    private File inputFile;
    private File resultFile;
    private File plannedOutput;
    private String originalName = "";
    private long originalSize;
    private String status = "准备就绪，选择一份 Word 文档";
    private boolean busy;
    private boolean converting;
    private boolean destroyed;
    private boolean error;
    private TextView fileNameView;
    private TextView fileMetaView;
    private TextView statusView;
    private TextView resultNameView;
    private TextView resultMetaView;
    private TextView selectionHint;
    private Button convertButton;
    private Button saveButton;
    private Button shareButton;
    private Button viewButton;
    private View selectCard;
    private View resultCard;
    private ProgressBar progress;
    private LinearLayout content;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        window.getDecorView().setSystemUiVisibility(0);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        converter = new ConverterClient(getApplicationContext());
        restoreState(savedInstanceState);
        buildUi();
        render();
        if (savedInstanceState == null) handleIncoming(getIntent());
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        // A scrollable, width-constrained layout adapts without detaching a running conversion.
        updateContentWidth();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncoming(intent);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("input", inputFile == null ? null : inputFile.getAbsolutePath());
        out.putString("result", resultFile == null ? null : resultFile.getAbsolutePath());
        out.putString("planned", plannedOutput == null ? null : plannedOutput.getAbsolutePath());
        out.putString("name", originalName);
        out.putLong("size", originalSize);
        out.putString("status", status);
        out.putBoolean("error", error);
        out.putBoolean("converting", converting);
    }

    private void restoreState(Bundle state) {
        if (state == null) return;
        inputFile = restoreFile(state.getString("input"), "documents");
        resultFile = restoreFile(state.getString("result"), "results");
        plannedOutput = restorePath(state.getString("planned"), "results");
        originalName = state.getString("name", "");
        originalSize = state.getLong("size", 0);
        error = state.getBoolean("error");
        status = state.getString("status", "准备就绪，选择一份 Word 文档");
        if (resultFile == null && plannedOutput != null && isCompletePdf(plannedOutput)) {
            resultFile = plannedOutput;
        }
        if (resultFile != null) {
            status = "转换完成，PDF 已保存在应用内";
            error = false;
        } else if (state.getBoolean("converting")) {
            status = "后台任务可能仍在运行，请留意完成通知；也可重新转换";
            error = false;
        } else if (inputFile == null) {
            originalName = "";
            status = "准备就绪，选择一份 Word 文档";
            error = false;
        } else {
            status = "文档已就绪，可以开始转换";
            error = false;
        }
    }

    private File restorePath(String path, String folder) {
        if (path == null) return null;
        try {
            File root = new File(getFilesDir(), folder).getCanonicalFile();
            File file = new File(path).getCanonicalFile();
            return root.equals(file.getParentFile()) ? file : null;
        } catch (IOException ignored) { return null; }
    }

    private File restoreFile(String path, String folder) {
        File file = restorePath(path, folder);
        return file != null && file.isFile() && file.length() > 0 ? file : null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (!busy && resultFile == null && plannedOutput != null && isCompletePdf(plannedOutput)) {
            resultFile = plannedOutput;
            status = "转换完成，PDF 已保存在应用内";
            error = false;
            render();
        }
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (converter != null) converter.close();
        io.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        content = ToolUi.page(this, "Word 转 PDF");
        ToolUi.add(this,content,ToolUi.button(this,"后台任务",this::showTaskHistory),0);
        LinearLayout panel = ToolUi.card(this);
        LinearLayout fileArea = new LinearLayout(this);
        fileArea.setOrientation(LinearLayout.VERTICAL);
        fileArea.setGravity(Gravity.CENTER_HORIZONTAL);
        fileArea.setPadding(dp(12), dp(20), dp(12), dp(20));
        fileArea.setBackground(ripple(round(JianV3.DOCUMENT_FILL, 14, 0)));
        fileArea.setFocusable(true);
        fileArea.setContentDescription("选择 Word 文档，支持 DOC 和 DOCX，最大 100 MB");
        fileArea.setOnClickListener(v -> selectDocument());
        selectCard = fileArea;
        fileArea.addView(AppIcons.image(this, "file", BLUE, 32), new LinearLayout.LayoutParams(dp(44), dp(44)));
        fileNameView = text("选择 Word 文件", 16, WHITE, true);
        fileNameView.setGravity(Gravity.CENTER); fileNameView.setMaxLines(3);
        add(fileArea, fileNameView, -1, -2, 12);
        fileMetaView = text("DOC / DOCX · ≤100 MB", 12, MUTED, false);
        fileMetaView.setGravity(Gravity.CENTER); add(fileArea, fileMetaView, -1, -2, 8);
        selectionHint = text("点击更换文档", 12, BLUE, false);
        selectionHint.setGravity(Gravity.CENTER); add(fileArea, selectionHint, -1, -2, 14);
        panel.addView(fileArea, new LinearLayout.LayoutParams(-1, -2));
        convertButton = button("转换为 PDF", true);
        convertButton.setOnClickListener(v -> startConversion());
        add(panel, convertButton, -1, -2, 16);
        LinearLayout statusRow = horizontal();
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(BLUE));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        progressParams.rightMargin = dp(10); statusRow.addView(progress, progressParams);
        statusView = ToolUi.status(this, status);
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(statusView, new LinearLayout.LayoutParams(0, -2, 1));
        add(panel, statusRow, -1, -2, 14); ToolUi.add(this, content, panel, 0);

        LinearLayout results = ToolUi.card(this);
        ToolUi.add(this, results, text("PDF 已生成", 18, ToolUi.SUCCESS, true), 0);
        resultNameView = text("", 15, WHITE, true); resultNameView.setMaxLines(3);
        ToolUi.add(this, results, resultNameView, 12);
        resultMetaView = ToolUi.subtitle(this, ""); ToolUi.add(this, results, resultMetaView, 6);
        saveButton = button("保存到设备", true); saveButton.setOnClickListener(v -> saveResult());
        ToolUi.add(this, results, saveButton, 18);
        viewButton = button("预览 PDF", false); viewButton.setOnClickListener(v -> openResult());
        shareButton = button("分享", false); shareButton.setOnClickListener(v -> shareResult());
        ToolUi.row(this, results, viewButton, shareButton);
        resultCard = results; ToolUi.add(this, content, results, 16);
    }

    private void updateContentWidth() {
        if (content != null) content.requestLayout();
    }

    private void showTaskHistory(){
        PdfTasks tasks=PdfTasks.get(this);java.util.List<PdfTasks.Item> items=tasks.list();
        if(items.isEmpty()){new AlertDialog.Builder(this).setTitle("PDF后台任务").setMessage("暂无任务。自动化转换在这里查看和管理。").setPositiveButton("知道了",null).show();return;}
        CharSequence[] labels=new CharSequence[items.size()];for(int i=0;i<items.size();i++)labels[i]=items.get(i).message+"\n"+items.get(i).id;
        new AlertDialog.Builder(this).setTitle("PDF后台任务").setItems(labels,(dialog,index)->{
            PdfTasks.Item item=items.get(index);AlertDialog.Builder detail=new AlertDialog.Builder(this).setTitle("Word转PDF").setMessage(item.message).setNegativeButton("返回",null);
            if(!item.state.terminal())detail.setPositiveButton("取消任务",(d,w)->{try{tasks.cancel(item.id);}catch(RuntimeException failure){Toast.makeText(this,"取消请求未保存，请检查空间后重试",Toast.LENGTH_LONG).show();}});
            else if(item.state==cn.jianapp.contract.TaskState.COMPLETED&&!item.deleted){
                detail.setPositiveButton("分享PDF",(d,w)->{Uri uri=tasks.uri(item.id);Intent share=new Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);share.setClipData(ClipData.newRawUri("PDF",uri));try{startActivity(Intent.createChooser(share,"分享PDF"));}catch(ActivityNotFoundException missing){Toast.makeText(this,"没有可接收PDF的应用",Toast.LENGTH_SHORT).show();}});
                detail.setNeutralButton("删除结果",(d,w)->new AlertDialog.Builder(this).setTitle("删除应用内PDF副本？").setMessage("不删除来源文档或已另存的文件。").setNegativeButton("返回",null).setPositiveButton("删除",(confirm,which)->tasks.deleteResult(item.id)).show());
            }detail.show();
        }).setNegativeButton("关闭",null).show();
    }

    private void render() {
        if (destroyed || statusView == null) return;
        boolean hasInput = inputFile != null && inputFile.isFile();
        fileNameView.setText(hasInput ? originalName : "选择 Word 文件");
        fileMetaView.setText(hasInput ? extension(originalName).toUpperCase(Locale.ROOT) + "  ·  " + readableSize(originalSize) : "DOC / DOCX · ≤100 MB");
        selectionHint.setVisibility(hasInput ? View.VISIBLE : View.GONE);
        selectCard.setEnabled(!busy);
        selectCard.setAlpha(busy ? 0.6f : 1f);
        convertButton.setEnabled(hasInput && !busy);

        convertButton.setText(converting ? "正在转换…" : "转换为 PDF");
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        statusView.setText(status);
        if (error) ToolUi.statusTone(this, statusView, ToolUi.ERROR, ToolUi.ERROR_CONTAINER);
        else if (busy) ToolUi.statusTone(this, statusView, ToolUi.WARNING, ToolUi.WARNING_CONTAINER);
        else ToolUi.statusTone(this, statusView, MUTED, ToolUi.SURFACE_GROUP);
        boolean hasResult = resultFile != null && resultFile.isFile() && resultFile.length() > 0;
        ToolUi.styleButton(this, convertButton, !hasResult);
        resultCard.setVisibility(hasResult ? View.VISIBLE : View.GONE);
        if (hasResult) {
            resultNameView.setText(pdfDisplayName());
            resultMetaView.setText(readableSize(resultFile.length()) + "  ·  已保存在应用内");
        }
        saveButton.setEnabled(!busy);
        shareButton.setEnabled(!busy);
        viewButton.setEnabled(!busy);
        ToolUi.styleButton(this, saveButton, true);
        ToolUi.styleButton(this, shareButton, false);
        ToolUi.styleButton(this, viewButton, false);
    }

    private void selectDocument() {
        if (busy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        // Some system file providers report legacy .doc files as octet-stream.
        // Select by extension after import so those files remain tappable.
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, PICK_WORD);
        } catch (ActivityNotFoundException e) {
            fail("未找到系统文件选择器，请安装或启用系统文件应用");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_WORD) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                try {
                    int flags = data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION;
                    if (flags != 0) getContentResolver().takePersistableUriPermission(uri, flags);
                } catch (SecurityException ignored) { /* A one-time grant is enough to copy. */ }
                importDocument(uri);
            }
        } else if (request == SAVE_PDF) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                exportResult(data.getData());
            } else if (resultFile != null) {
                status = "已取消保存，PDF 仍保留在应用内";
                error = false;
                render();
            }
        }
    }

    private void handleIncoming(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            try {
                Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream instanceof Uri) uri = (Uri) stream;
            } catch (RuntimeException ignored) { }
            if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
                uri = intent.getClipData().getItemAt(0).getUri();
            }
        }
        if (uri != null) {
            if (busy) toast("正在处理当前文档，请稍候再打开新文件");
            else importDocument(uri);
        }
    }

    private void importDocument(Uri uri) {
        if (busy) return;
        String scheme = uri.getScheme();
        if (!"content".equals(scheme) && !"file".equals(scheme)) {
            fail("请从设备文件中选择 Word 文档");
            return;
        }
        busy = true;
        error = false;
        status = "正在读取文档…";
        render();
        io.execute(() -> {
            File copied = null;
            try {
                String displayName = null;
                long declaredSize = -1;
                try (Cursor cursor = getContentResolver().query(uri,
                        new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                        if (nameIndex >= 0 && !cursor.isNull(nameIndex)) displayName = cursor.getString(nameIndex);
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) declaredSize = cursor.getLong(sizeIndex);
                    }
                }
                if (displayName == null && "file".equals(uri.getScheme())) displayName = uri.getLastPathSegment();
                if (displayName == null || displayName.trim().isEmpty()) throw new UserError("无法读取文件名，请从系统文件中重新选择");
                String ext = extension(displayName);
                if (!"doc".equals(ext) && !"docx".equals(ext)) throw new UserError("暂时只支持 .doc 和 .docx 格式");
                if (declaredSize > MAX_INPUT_BYTES) throw new UserError("文件超过 100 MB，请选择较小的 Word 文档");
                File directory = new File(getFilesDir(), "documents");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Unable to create document directory");
                copied = new File(directory, UUID.randomUUID().toString() + "_" + safeBase(displayName) + "." + ext);
                long actualSize;
                try (InputStream source = getContentResolver().openInputStream(uri);
                     OutputStream target = new FileOutputStream(copied)) {
                    if (source == null) throw new IOException("No document stream");
                    actualSize = copy(source, target, MAX_INPUT_BYTES);
                }
                if (actualSize == 0) throw new UserError("这是一份空文件，请重新选择");
                File finalCopied = copied;
                String finalName = displayName;
                long finalSize = actualSize;
                main.post(() -> {
                    if (destroyed) return;
                    inputFile = finalCopied;
                    originalName = finalName;
                    originalSize = finalSize;
                    resultFile = null;
                    plannedOutput = null;
                    busy = false;
                    error = false;
                    status = "文档已就绪，可以开始转换";
                    render();
                });
            } catch (Exception e) {
                if (copied != null) copied.delete();
                String message = e instanceof UserError ? e.getMessage() : "无法读取文档，请确认文件已下载到本机并重新选择";
                main.post(() -> {
                    if (destroyed) return;
                    busy = false;
                    fail(message);
                });
            }
        });
    }

    private void startConversion() {
        if (busy || inputFile == null) return;
        if (!inputFile.isFile() || inputFile.length() == 0) {
            inputFile = null;
            fail("文档已不可用，请重新选择");
            return;
        }
        File directory = new File(getFilesDir(), "results");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            fail("无法创建 PDF 保存目录，请检查设备可用空间");
            return;
        }
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        File output = new File(directory, safeBase(originalName) + "_" + timestamp + "_" + UUID.randomUUID().toString().substring(0, 6) + ".pdf");
        plannedOutput = output;
        resultFile = null;
        busy = true;
        converting = true;
        error = false;
        status = "正在准备离线转换引擎…";
        render();
        try {
            converter.convert(inputFile, output, new ConverterClient.Listener() {
                @Override public void onProgress(String message) {
                    if (destroyed) return;
                    status = message == null || message.trim().isEmpty() ? "正在转换，请稍候…" : message;
                    render();
                }

                @Override public void onSuccess(File output) {
                    if (destroyed) return;
                    busy = false;
                    converting = false;
                    if (output == null || !output.isFile() || output.length() == 0) {
                        fail("未能生成 PDF，请重新尝试");
                        return;
                    }
                    resultFile = output;
                    plannedOutput = output;
                    status = "转换完成，PDF 已保存在应用内";
                    error = false;
                    render();
                }

                @Override public void onError(String message) {
                    if (destroyed) return;
                    busy = false;
                    converting = false;
                    plannedOutput = null;
                    fail(message == null || message.trim().isEmpty() ? "转换未完成，请检查文档后重试" : message);
                }
            });
        } catch (RuntimeException e) {
            busy = false;
            converting = false;
            fail("转换引擎未能启动，请稍后重试");
        }
    }

    private void saveResult() {
        if (busy || !ensureResult()) return;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_TITLE, pdfDisplayName());
        try { startActivityForResult(intent, SAVE_PDF); }
        catch (ActivityNotFoundException e) { fail("未找到系统保存窗口，可使用分享功能导出 PDF"); }
    }

    private void exportResult(Uri targetUri) {
        if (busy || !ensureResult()) return;
        File source = resultFile;
        busy = true;
        error = false;
        status = "正在保存 PDF…";
        render();
        io.execute(() -> {
            try {
                try (InputStream input = new FileInputStream(source);
                     OutputStream output = getContentResolver().openOutputStream(targetUri, "wt")) {
                    if (output == null) throw new IOException("No output stream");
                    copy(input, output, Long.MAX_VALUE);
                }
                main.post(() -> {
                    if (destroyed) return;
                    busy = false;
                    error = false;
                    status = "PDF 已保存到所选位置";
                    render();
                    toast("保存成功");
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (destroyed) return;
                    busy = false;
                    fail("保存失败，请检查可用空间或选择其他位置");
                });
            }
        });
    }

    private void openResult() {
        if (busy || !ensureResult()) return;
        Uri uri = PdfProvider.uriFor(this, resultFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/pdf");
        intent.setClipData(ClipData.newRawUri("PDF", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(intent); }
        catch (ActivityNotFoundException e) {
            new AlertDialog.Builder(this)
                    .setTitle("PDF 已生成")
                    .setMessage("设备尚未安装 PDF 查看器。可以先将文件保存到设备，或分享至支持 PDF 的应用。")
                    .setPositiveButton("保存 PDF", (dialog, which) -> saveResult())
                    .setNegativeButton("关闭", null).show();
        }
    }

    private void shareResult() {
        if (busy || !ensureResult()) return;
        Uri uri = PdfProvider.uriFor(this, resultFile);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType("application/pdf");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri("PDF", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(Intent.createChooser(intent, "分享 PDF")); }
        catch (ActivityNotFoundException e) { fail("没有可接收 PDF 的应用，请先保存到设备"); }
    }

    private boolean ensureResult() {
        if (resultFile != null && resultFile.isFile() && resultFile.length() > 0) return true;
        resultFile = null;
        fail("PDF 已不可用，请重新转换");
        return false;
    }

    private String pdfDisplayName() { return safeBase(originalName) + ".pdf"; }

    private void fail(String message) {
        error = true;
        status = message;
        render();
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("简应用")
                .setMessage("少一点复杂，多一点简单。\n\nWord 转 PDF\n支持 DOC 和 DOCX，转换完全在设备上完成。文件无需上传，也无需登录。\n\n复杂表格、特殊字体或少数 Word 功能可能存在显示差异，建议在转换后预览。\n\n首版适用 ARM64 设备 · Android 8 及以上")
                .setPositiveButton("知道了", null)
                .setNeutralButton("开源许可", (dialog, which) -> showLicenses())
                .show();
    }

    private void showLicenses() {
        io.execute(() -> {
            String licenseText;
            try (InputStream input = getAssets().open("open_source_licenses.txt");
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                copy(input, output, 2L * 1024L * 1024L);
                licenseText = output.toString("UTF-8");
            } catch (Exception e) {
                licenseText = "无法读取许可文件，请查看随应用源代码提供的开源许可说明。";
            }
            String finalText = licenseText;
            main.post(() -> {
                if (destroyed) return;
                TextView body = text(finalText, 12, WHITE, false);
                body.setTextIsSelectable(true);
                body.setPadding(dp(24), dp(16), dp(24), dp(16));
                ScrollView scroll = new ScrollView(this);
                scroll.addView(body);
                new AlertDialog.Builder(this).setTitle("开源许可").setView(scroll)
                        .setPositiveButton("关闭", null).show();
            });
        });
    }

    private long copy(InputStream source, OutputStream target, long limit) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = source.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Interrupted");
            total += read;
            if (total > limit) throw new UserError("文件超过 100 MB，请选择较小的 Word 文档");
            target.write(buffer, 0, read);
        }
        target.flush();
        return total;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String safeBase(String name) {
        if (name == null) return "文档";
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        base = base.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        base = base.replaceAll("^[. ]+|[. ]+$", "");
        if (base.length() > 70) base = base.substring(0, 70);
        return base.isEmpty() ? "文档" : base;
    }

    private String readableSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private boolean isCompletePdf(File file) {
        if (file == null || !file.isFile() || file.length() < 10) return false;
        try (RandomAccessFile source = new RandomAccessFile(file, "r")) {
            byte[] header = new byte[5];
            source.readFully(header);
            if (!"%PDF-".equals(new String(header, "US-ASCII"))) return false;
            int count = (int) Math.min(1024, source.length());
            source.seek(source.length() - count);
            byte[] tail = new byte[count];
            source.readFully(tail);
            return new String(tail, "US-ASCII").contains("%%EOF");
        } catch (IOException ignored) { return false; }
    }

    private LinearLayout horizontal() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout glassPanel(int padding) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xcd1b263b, 0xc4101622});
        background.setCornerRadius(dp(26));
        background.setStroke(dp(1), 0x24b4ceff);
        panel.setBackground(background);
        return panel;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return view;
    }

    private Button button(String label, boolean primary) {
        Button button = new Button(this);
        button.setText(label); button.setAllCaps(false); button.setStateListAnimator(null);
        ToolUi.styleButton(this, button, primary);
        return button;
    }

    private GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private RippleDrawable ripple(android.graphics.drawable.Drawable background) {
        return new RippleDrawable(android.content.res.ColorStateList.valueOf(JianUi.PRESSED), background, null);
    }

    private void add(LinearLayout parent, View child, int width, int height, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class UserError extends IOException {
        UserError(String message) { super(message); }
    }

    private final class AtmosphereView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        AtmosphereView() { super(MainActivity.this); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = getWidth();
            float height = getHeight();
            paint.setShader(new RadialGradient(width * 0.95f, height * 0.10f, Math.max(width, dp(340)),
                    new int[] {0x603965b4, 0x15325791, 0x00080c14}, new float[] {0, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, paint);
            paint.setShader(new RadialGradient(width * -0.15f, height * 0.78f, Math.max(width * 0.85f, dp(280)),
                    new int[] {0x303660a1, 0x00080c14}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, width, height, paint);
            paint.setShader(null);
        }
    }

    private final class DocumentIcon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        DocumentIcon() { super(MainActivity.this); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = getWidth() / 50f;
            canvas.save();
            canvas.scale(scale, scale);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x234f8dff);
            canvas.drawRoundRect(new RectF(4, 2, 46, 54), 11, 11, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f);
            paint.setColor(0xff9abaff);
            canvas.drawRoundRect(new RectF(9, 4, 41, 48), 5, 5, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(19);
            paint.setColor(0xffd9e6ff);
            canvas.drawText("W", 25, 31, paint);
            paint.setStrokeWidth(1.5f);
            paint.setColor(0xff729ce4);
            canvas.drawLine(18, 39, 32, 39, paint);
            canvas.restore();
        }
    }
}


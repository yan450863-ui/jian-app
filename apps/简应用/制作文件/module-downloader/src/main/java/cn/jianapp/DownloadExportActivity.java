package cn.jianapp;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import cn.jianapp.downloader.Downloads;

/** Streams a completed download to a user-selected document URI. */
public final class DownloadExportActivity extends Activity {
    private static final int CREATE_DOCUMENT_REQUEST = 7421;
    private static final String STATE_AUTO_PICKER_LAUNCHED =
            "cn.jianapp.downloader.export.AUTO_PICKER_LAUNCHED";
    private static final String STATE_COPY_ACTIVE =
            "cn.jianapp.downloader.export.COPY_ACTIVE";
    private static final int COPY_BUFFER_SIZE = 128 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService copyWorker = Executors.newSingleThreadExecutor();
    private final Object copyLock = new Object();

    private String taskId;
    private File sourceFile;
    private String resultName = "download";
    private String resultMime = "application/octet-stream";
    private boolean available;
    private boolean autoPickerLaunched;
    private boolean pickerOpen;
    private boolean finishAfterCancel;
    private volatile boolean copyActive;
    private volatile boolean copyCancelled;
    private volatile InputStream activeInput;
    private volatile OutputStream activeOutput;
    private volatile Uri copyTarget;

    private TextView fileName;
    private TextView fileMeta;
    private TextView status;
    private TextView progressText;
    private TextView actionButton;
    private LinearProgressIndicator progress;
    private Context theme;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        taskId = getIntent() == null
                ? null : getIntent().getStringExtra("taskId");
        if (state != null) {
            autoPickerLaunched = state.getBoolean(STATE_AUTO_PICKER_LAUNCHED, false);
        }
        buildUi();
        loadSource();

        if (available && state != null && state.getBoolean(STATE_COPY_ACTIVE, false)) {
            DownloadUi.status(status, "上次另存已中断，请重新选择保存位置。", ToolUi.WARNING);
        }
        if (available && !autoPickerLaunched) {
            mainHandler.post(() -> launchPicker(true));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean(STATE_AUTO_PICKER_LAUNCHED, autoPickerLaunched);
        state.putBoolean(STATE_COPY_ACTIVE, copyActive);
        super.onSaveInstanceState(state);
    }

    private void buildUi() {
        LinearLayout page = ToolUi.page(this, "另存为");
        theme = DownloadUi.theme(this);
        LinearLayout fileCard = DownloadUi.container(this);
        fileName = DownloadUi.heading(this, "下载文件", 16);
        fileName.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        ToolUi.add(this, fileCard, fileName, 0);
        fileMeta = ToolUi.subtitle(this, "");
        fileMeta.setVisibility(View.GONE);
        ToolUi.add(this, fileCard, fileMeta, 4);
        ToolUi.add(this, page, fileCard, 0);

        status = ToolUi.subtitle(this, "");
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, page, status, 12);
        progress = DownloadUi.progress(theme, 1000, "复制进度");
        progress.setVisibility(View.GONE);
        ToolUi.add(this, page, progress, 8);
        progressText = ToolUi.subtitle(this, "");
        progressText.setTextColor(JianV3.DOWNLOAD_INK);
        progressText.setVisibility(View.GONE);
        ToolUi.add(this, page, progressText, 4);

        actionButton = DownloadUi.action(theme, "选择保存位置", "folder", true, () -> launchPicker(false));
        actionButton.setEnabled(false);
        ToolUi.add(this, page, actionButton, 16);
    }

    private void loadSource() {
        if (TextUtils.isEmpty(taskId)) {
            unavailable("文件不存在或已不可用。");
            return;
        }
        try {
            Downloads downloads = Downloads.get(this);
            var task = downloads.get(taskId);
            if (task == null || task.inSelectedFolder) { unavailable("文件已使用所选目录保存。"); return; }
            sourceFile = downloads.resultFile(taskId);
            String name = downloads.resultName(taskId);
            String mime = downloads.resultMime(taskId);
            resultName = safeDisplayName(name);
            resultMime = safeMime(mime);
            if (sourceFile == null || !sourceFile.isFile()) {
                unavailable("文件不存在或已不可用。");
                return;
            }
            available = true;
            fileName.setText(resultName);
            fileMeta.setText(resultMime + " · " + formatBytes(sourceFile.length()));
            fileMeta.setVisibility(View.VISIBLE);
            actionButton.setEnabled(true);
        } catch (Exception error) {
            unavailable("文件不存在或已不可用。");
        }
    }

    private void unavailable(String message) {
        available = false;
        DownloadUi.status(status, message + "请返回下载列表。", ToolUi.ERROR);
        actionButton.setVisibility(View.GONE);
    }

    private void launchPicker(boolean automatic) {
        if (!available || copyActive || pickerOpen) return;
        if (automatic) autoPickerLaunched = true;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(resultMime)
                .putExtra(Intent.EXTRA_TITLE, resultName);
        try {
            pickerOpen = true;
            DownloadUi.status(status, "", ToolUi.TEXT_SECONDARY);
            startActivityForResult(intent, CREATE_DOCUMENT_REQUEST);
        } catch (RuntimeException error) {
            pickerOpen = false;
            DownloadUi.status(status, "未找到系统保存窗口。", ToolUi.ERROR);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != CREATE_DOCUMENT_REQUEST) return;
        pickerOpen = false;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            startCopy(data.getData());
        } else {
            DownloadUi.status(status, "未选择保存位置。", ToolUi.TEXT_SECONDARY);
        }
    }

    private void startCopy(Uri target) {
        if (!available || sourceFile == null || target == null) return;
        final File source = sourceFile;
        final long total = source.length();
        final Context appContext = getApplicationContext();
        final ContentResolver resolver = appContext.getContentResolver();
        synchronized (copyLock) {
            copyTarget = target;
            copyCancelled = false;
            copyActive = true;
        }
        finishAfterCancel = false;
        setCopyingUi(total);
        copyWorker.execute(() -> copySource(appContext, resolver, source, target, total));
    }

    private void copySource(Context context, ContentResolver resolver,
                            File source, Uri target, long total) {
        boolean bodyCompleted = false;
        long copied = 0L;
        try (InputStream input = new BufferedInputStream(new FileInputStream(source));
             OutputStream output = resolver.openOutputStream(target, "wt")) {
            if (output == null) throw new FileNotFoundException();
            synchronized (copyLock) {
                activeInput = input;
                activeOutput = output;
                if (copyCancelled) throw new FileNotFoundException();
            }

            byte[] buffer = new byte[COPY_BUFFER_SIZE];
            long lastPost = 0L;
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (copyCancelled) throw new FileNotFoundException();
                output.write(buffer, 0, count);
                copied += count;
                long now = SystemClock.elapsedRealtime();
                if (now - lastPost >= 120L) {
                    postProgress(copied, total);
                    lastPost = now;
                }
            }
            output.flush();
            if (total >= 0L && copied != total) throw new FileNotFoundException();
            bodyCompleted = true;
        } catch (Exception ignored) {
            // Fixed user-facing errors avoid exposing provider paths or framework messages.
            bodyCompleted = false;
        } finally {
            closeCopyStreams();
        }
        final boolean completed = bodyCompleted;

        final boolean wasCancelled;
        synchronized (copyLock) {
            wasCancelled = copyCancelled;
            copyActive = false;
            activeInput = null;
            activeOutput = null;
            copyTarget = null;
        }
        boolean cleaned = true;
        if (!completed || wasCancelled) {
            cleaned = deleteTarget(context, resolver, target);
        }
        final boolean success = completed;
        final boolean cleanupSucceeded = cleaned;
        mainHandler.post(() -> finishCopyUi(success, cleanupSucceeded, wasCancelled));
    }

    private void postProgress(long copied, long total) {
        mainHandler.post(() -> {
            if (isFinishing() || isDestroyed() || !copyActive || copyCancelled) return;
            if (total > 0L) {
                int permille = (int) Math.min(1000L,
                        Math.round(copied * 1000.0 / total));
                progress.setIndeterminate(false);
                progress.setProgressCompat(permille, false);
                progressText.setText(String.format(Locale.CHINA, "%s / %s · %d%%",
                        formatBytes(copied), formatBytes(total), permille / 10));
            } else {
                progressText.setText("已复制 " + formatBytes(copied));
            }
        });
    }

    private void setCopyingUi(long total) {
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(total <= 0L);
        if (total > 0L) progress.setProgressCompat(0, false);
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(total > 0L
                ? "0 B / " + formatBytes(total) + " · 0%" : "等待数据…");
        DownloadUi.status(status, "正在保存…", JianV3.DOWNLOAD_INK);
        actionButton.setVisibility(View.GONE);
    }

    private void finishCopyUi(boolean success, boolean cleanupSucceeded, boolean cancelled) {
        if (isFinishing() || isDestroyed()) return;
        if (cancelled) {
            if (finishAfterCancel) {
                if (cleanupSucceeded) {
                    finish();
                } else {
                    finishAfterCancel = false;
                    setNotCopyingUi("已取消，但未能删除不完整文件，请在文件管理器中手动删除。", ToolUi.ERROR);
                }
                return;
            }
            setNotCopyingUi("已取消另存。", ToolUi.TEXT_SECONDARY);
            return;
        }
        if (success) {
            progress.setVisibility(View.GONE);
            progressText.setVisibility(View.GONE);
            DownloadUi.status(status, "文件已保存。", ToolUi.SUCCESS);
            actionButton.setText("再次另存");
            actionButton.setEnabled(available);
            actionButton.setVisibility(View.VISIBLE);
            return;
        }
        String message = cleanupSucceeded
                ? "保存失败，请检查目标位置与剩余空间。"
                : "保存失败，未能删除不完整文件，请在文件管理器中手动删除。";
        setNotCopyingUi(message, ToolUi.ERROR);
    }

    private void setNotCopyingUi(String message, int color) {
        progress.setVisibility(View.GONE);
        progressText.setVisibility(View.GONE);
        DownloadUi.status(status, message, color);
        actionButton.setText("重新选择位置");
        actionButton.setEnabled(available);
        actionButton.setVisibility(View.VISIBLE);
    }

    private void cancelCopyAndFinish() {
        if (!copyActive) {
            finish();
            return;
        }
        finishAfterCancel = true;
        copyCancelled = true;
        closeCopyStreams();
        DownloadUi.status(status, "正在取消并清理不完整文件…", ToolUi.WARNING);
        progressText.setVisibility(View.GONE);
        progress.setIndeterminate(true);
    }

    private void closeCopyStreams() {
        OutputStream output = activeOutput;
        activeOutput = null;
        if (output != null) {
            try {
                output.close();
            } catch (Exception ignored) {
            }
        }
        InputStream input = activeInput;
        activeInput = null;
        if (input != null) {
            try {
                input.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override public void onBackPressed() {
        if (!copyActive) {
            super.onBackPressed();
            return;
        }
        DownloadUi.danger(DownloadUi.dialog(theme)
                .setTitle("正在另存文件")
                .setMessage("退出会取消复制，并删除目标位置中的不完整文件。")
                .setPositiveButton("继续保存", null)
                .setNegativeButton("取消并退出", (dialog, which) -> cancelCopyAndFinish())
                .show(), DialogInterface.BUTTON_NEGATIVE);
    }

    @Override protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        Uri target;
        boolean shouldClean;
        synchronized (copyLock) {
            shouldClean = copyActive;
            if (shouldClean) copyCancelled = true;
            target = copyTarget;
        }
        closeCopyStreams();
        copyWorker.shutdownNow();
        if (shouldClean && target != null) {
            final Context appContext = getApplicationContext();
            final ContentResolver resolver = appContext.getContentResolver();
            final Uri cleanupTarget = target;
            Thread cleanup = new Thread(() ->
                            deleteTarget(appContext, resolver, cleanupTarget),
                    "download-export-cleanup");
            cleanup.setDaemon(true);
            cleanup.start();
        }
        super.onDestroy();
    }

    private static boolean deleteTarget(Context context, ContentResolver resolver, Uri target) {
        if (resolver == null || target == null) return true;
        boolean deleted = false;
        try {
            if (DocumentsContract.isDocumentUri(context, target)) {
                deleted = DocumentsContract.deleteDocument(resolver, target);
            }
        } catch (Exception ignored) {
        }
        if (!deleted) {
            try {
                deleted = resolver.delete(target, null, null) > 0;
            } catch (Exception ignored) {
            }
        }
        if (deleted) return true;
        try (ParcelFileDescriptor ignored = resolver.openFileDescriptor(target, "r")) {
            return false;
        } catch (FileNotFoundException error) {
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    private static String safeDisplayName(String name) {
        if (TextUtils.isEmpty(name)) return "download";
        String value = name.replaceAll("[\\p{Cntrl}]", "_").trim();
        if (value.isEmpty() || ".".equals(value) || "..".equals(value)) {
            return "download";
        }
        return value.length() > 160 ? value.substring(0, 160) : value;
    }

    private static String safeMime(String mime) {
        if (mime == null || !mime.matches(
                "[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")) {
            return "application/octet-stream";
        }
        return mime;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 0L) return "未知";
        if (bytes < 1024L) return bytes + " B";
        double kib = bytes / 1024.0;
        if (kib < 1024.0) return String.format(Locale.CHINA, "%.1f KiB", kib);
        double mib = kib / 1024.0;
        if (mib < 1024.0) return String.format(Locale.CHINA, "%.1f MiB", mib);
        return String.format(Locale.CHINA, "%.2f GiB", mib / 1024.0);
    }
}

package com.simpleplayer.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import com.google.android.material.button.MaterialButton;
import cn.jianapp.JianV3;
import cn.jianui.JianUi;

/** Explicit JSON export/import for the restored player. */
public final class PlayerBackupActivity extends Activity {
    private static final int REQUEST_EXPORT = 81;
    private static final int REQUEST_IMPORT = 82;
    private static final int TEXT = JianV3.TEXT;
    private static final int SECONDARY = JianV3.MUTED;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Button exportButton;
    private Button importButton;
    private Button undoButton;
    private TextView status;
    private boolean busy;

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        if (!cn.jianapp.ModuleDataStore.installed(this, "player")) {
            finish();
            return;
        }
        setTitle("播放器数据备份");
        buildUi();
        recoverBeforeUse();
    }

    private void buildUi() {
        LinearLayout page=PlayerChrome.page(this,"播放器数据备份",this::onBackPressed);

        TextView introduction = text(
                "备份包含播放设置、音乐库、最近播放和已选择的歌词缓存。",
                14, SECONDARY);
        introduction.setLineSpacing(dp(4), 1f);
        add(page, introduction, 12);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        exportButton = actionButton("导出 JSON 备份", this::chooseExport);
        importButton = secondaryButton("从 JSON 导入", this::chooseImport);
        undoButton = secondaryButton("撤销上次导入", this::confirmUndo);
        actions.addView(exportButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        actions.addView(importButton, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, dp(10)));
        actions.addView(undoButton, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0, dp(10)));
        add(page, actions, 20);

        LinearLayout statusCard = card();
        status = text("正在检查未完成事务…", 14, TEXT);
        status.setLineSpacing(dp(3), 1f);
        statusCard.addView(status, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 0));
        add(page, statusCard, 18);

        LinearLayout importCard = card();
        TextView importTitle = text("导入规则", 16, JianV3.VIDEO_INK);
        importTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        importCard.addView(importTitle);
        TextView importRules = text(
                "• 默认保留现有播放设置。\n"
                        + "• 音乐库按 URI 合并，同 URI 条目保留当前数据。\n"
                        + "• 现有最近播放和同名歌词缓存优先保留。\n"
                        + "• 导入前写入快照；失败或进程中断时回滚。\n"
                        + "• 回滚不会覆盖导入后产生的后续修改。",
                14, SECONDARY);
        importRules.setLineSpacing(dp(4), 1f);
        importCard.addView(importRules, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, dp(10)));
        add(page, importCard, 16);

        LinearLayout uriCard = card();
        TextView uriTitle = text("本地文件与旧版数据", 16, JianV3.VIDEO_INK);
        uriTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        uriCard.addView(uriTitle);
        TextView uriNotice = text(
                "JSON 不包含 Android 的 content URI 或目录授权。"
                        + "导入后需要重新选择或重新授权本地媒体。\n\n"
                        + "歌词缓存只在原 URI 哈希相同时可复用，不保证换设备后恢复。\n\n"
                        + "简播放旧版没有数据导出功能。"
                        + "本页不能自动读取旧应用的资料；如已有兼容 JSON，可选择导入。",
                14, SECONDARY);
        uriNotice.setLineSpacing(dp(4), 1f);
        uriCard.addView(uriNotice, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, dp(10)));
        add(page, uriCard, 16);

    }

    private void recoverBeforeUse() {
        setBusy(true, "正在检查未完成事务…");
        PlayerBackupStore.runBackground(() -> {
            try {
                PlayerBackupStore.RecoveryResult result =
                        PlayerBackupStore.recoverPendingNow(this);
                main.post(() -> {
                    if (isDestroyed()) {
                        return;
                    }
                    String message = !result.recovered
                            ? "未发现未完成事务，可以导出或导入。"
                            : result.conflicts == 0
                                    ? "已恢复上次未完成的数据导入。"
                                    : "已恢复上次未完成的数据导入，保留了 "
                                            + result.conflicts + " 项后续修改。";
                    setBusy(false, message, result.recovered ? JianUi.SUCCESS : SECONDARY);
                    updateUndoButton();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (!isDestroyed()) {
                        setBusy(false, "检测到未完成事务，但恢复失败。"
                                + "现有数据未被清空，请重新打开播放器重试。", JianUi.ERROR);
                        updateUndoButton();
                    }
                });
            }
        });
    }

    private void chooseExport() {
        if (busy) {
            return;
        }
        String stamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss", Locale.CHINA).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "简播放备份_" + stamp + ".json");
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        } catch (ActivityNotFoundException error) {
            showMessage("无法导出", "系统没有提供保存文件窗口。");
        }
    }

    private void chooseImport() {
        if (busy) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json");
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        } catch (ActivityNotFoundException error) {
            showMessage("无法导入", "系统没有提供文件选择窗口。");
        }
    }

    private void confirmUndo() {
        if (busy) {
            return;
        }
        if (!PlayerBackupStore.hasUndoSnapshot(this)) {
            showMessage("没有可撤销记录", "当前没有可撤销的上次导入。");
            updateUndoButton();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("撤销上次导入")
                .setMessage("将按三方差异撤销最近一次成功导入。"
                        + "导入后产生的修改和新增数据会保留。\n\n"
                        + "撤销后，这份快照不能再次使用。是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认撤销", (ignored, which) -> performUndo())
                .show();
    }

    private void performUndo() {
        setBusy(true, "正在撤销上次导入…");
        PlayerBackupStore.runBackground(() -> {
            PlayerBackupStore.UndoResult result =
                    PlayerBackupStore.undoLastImport(this);
            main.post(() -> {
                if (isDestroyed()) {
                    return;
                }
                updateUndoButton();
                if (result.success) {
                    setBusy(false, "撤销完成。", JianUi.SUCCESS);
                    showMessage("撤销完成", result.message);
                } else {
                    setBusy(false, "撤销未完成。", JianUi.ERROR);
                    showMessage("撤销未完成", result.message);
                }
            });
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (request == REQUEST_EXPORT) {
            exportTo(uri);
        } else if (request == REQUEST_IMPORT) {
            readForPreview(uri);
        }
    }

    private void exportTo(Uri destination) {
        setBusy(true, "正在生成并写入备份…");
        PlayerBackupStore.runBackground(() -> {
            try {
                PlayerBackupStore.exportTo(this, destination);
                main.post(() -> {
                    if (!isDestroyed()) {
                        setBusy(false, "备份已导出。", JianUi.SUCCESS);
                        showMessage("导出完成",
                                "JSON 备份已写入所选位置。\n\n"
                                        + "备份不包含系统 URI 授权；"
                                        + "换机、重装或导入后仍可能需要重新选择本地文件。");
                    }
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (!isDestroyed()) {
                        setBusy(false, "导出未完成，现有数据未修改。", JianUi.ERROR);
                        showMessage("导出失败", messageOf(error, "无法生成完整备份。"));
                    }
                });
            }
        });
    }

    private void readForPreview(Uri source) {
        setBusy(true, "正在有界读取并校验备份…");
        PlayerBackupStore.runBackground(() -> {
            try {
                PlayerBackupStore.BackupData data =
                        PlayerBackupStore.readBackup(this, source);
                PlayerBackupStore.Preview preview = PlayerBackupStore.preview(data);
                main.post(() -> {
                    if (!isDestroyed()) {
                        setBusy(false, "备份校验通过，等待确认。", JianUi.WARNING);
                        showPreview(preview);
                    }
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (!isDestroyed()) {
                        setBusy(false, "备份校验失败，没有修改现有数据。", JianUi.ERROR);
                        showMessage("无法导入", messageOf(error, "JSON 备份格式无效。"));
                    }
                });
            }
        });
    }

    private void showPreview(PlayerBackupStore.Preview preview) {
        PlayerBackupStore.BackupData data = preview.data;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), 0);

        TextView summary = text(
                "设置：" + (data.video.length() + data.music.length()) + " 项\n"
                        + "音乐库：" + data.library.size() + " 首\n"
                        + "最近播放：" + (data.recent.uri.isEmpty() ? "无" : "1 项") + "\n"
                        + "歌词缓存：" + data.lyrics.size() + " 条\n"
                        + "需要重新授权的本地 URI：" + preview.localUriCount + " 个\n\n"
                        + "音乐库只新增当前不存在的 URI；同 URI 条目保留现有内容。\n\n"
                        + "每次成功导入只保留最近一次撤销快照。继续导入会替换上一份"
                        + "可撤销记录；存在未处理事务时本次导入会被拒绝。",
                14, TEXT);
        summary.setLineSpacing(dp(4), 1f);
        content.addView(summary);

        CheckBox replace = new CheckBox(this);
        replace.setText("替换现有播放设置（默认保留）");
        replace.setTextColor(TEXT);
        replace.setTextSize(14);
        replace.setChecked(false);
        replace.setMinHeight(dp(48));
        replace.setButtonTintList(PlayerChrome.checkedColors(JianV3.OUTLINE,JianV3.VIDEO_INK,JianUi.DISABLED_TEXT));
        content.addView(replace, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, dp(12)));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("确认导入")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("开始导入", (ignored, which) ->
                        performImport(data, replace.isChecked()))
                .create();
        dialog.show();
    }

    private void performImport(
            PlayerBackupStore.BackupData data, boolean replaceSettings) {
        setBusy(true, "正在写入快照并导入数据…");
        PlayerBackupStore.runBackground(() -> {
            PlayerBackupStore.ImportResult result =
                    PlayerBackupStore.importBackup(this, data, replaceSettings);
            main.post(() -> {
                if (isDestroyed()) {
                    return;
                }
                if (result.success) {
                    StringBuilder message = new StringBuilder(result.message)
                            .append("\n\n")
                            .append("音乐库新增：").append(result.libraryAdded).append(" 首\n")
                            .append("歌词缓存新增：").append(result.lyricsAdded).append(" 条\n")
                            .append(result.settingsReplaced
                                    ? "播放设置：已替换\n" : "播放设置：保持现状\n")
                            .append(result.recentImported
                                    ? "最近播放：已导入\n" : "最近播放：保持现状");
                    if (result.reauthUriCount > 0) {
                        message.append("\n\n有 ").append(result.reauthUriCount)
                                .append(" 个本地 URI 需要重新选择或授权。"
                                        + "系统授权不会随 JSON 迁移。");
                    }
                    setBusy(false, "导入完成。", JianUi.SUCCESS);
                    updateUndoButton();
                    showMessage("导入完成", message.toString());
                } else {
                    setBusy(false, "导入未完成，现有数据未被清空。", JianUi.ERROR);
                    updateUndoButton();
                    showMessage("导入未完成", result.message);
                }
            });
        });
    }

    private void updateUndoButton() {
        if (undoButton == null) {
            return;
        }
        boolean available = !busy && PlayerBackupStore.hasUndoSnapshot(this);
        undoButton.setEnabled(available);
    }

    private void setBusy(boolean value, String message) {
        setBusy(value, message, value ? JianUi.WARNING : SECONDARY);
    }

    private void setBusy(boolean value, String message, int tone) {
        busy = value;
        if (exportButton != null) {
            exportButton.setEnabled(!value);
        }
        if (importButton != null) {
            importButton.setEnabled(!value);
        }
        if (undoButton != null) {
            undoButton.setEnabled(!value && PlayerBackupStore.hasUndoSnapshot(this));
        }
        if (status != null) {
            status.setTextColor(tone);
            status.setText(message);
        }
    }

    private void showMessage(String title, String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (busy) {
            showMessage("操作进行中", "请等待当前文件操作完成。");
            return;
        }
        super.onBackPressed();
    }

    private Button actionButton(String label, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(label);
        button.setTextSize(16);
        button.setAllCaps(false);
        button.setPadding(dp(16),dp(12),dp(16),dp(12));
        button.setMinHeight(dp(JianUi.TOUCH_TARGET));
        button.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        PlayerChrome.styleButton(button,true);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Button secondaryButton(String label, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(label);
        button.setTextSize(15);
        button.setAllCaps(false);
        button.setPadding(dp(16),dp(12),dp(16),dp(12));
        button.setMinHeight(dp(JianUi.TOUCH_TARGET));
        button.setMinimumHeight(dp(JianUi.TOUCH_TARGET));
        PlayerChrome.styleButton(button,false);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private LinearLayout card() {
        return PlayerChrome.card(this);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.START);
        return view;
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        parent.addView(child, spaced(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                0, dp(topMargin)));
    }

    private LinearLayout.LayoutParams spaced(
            int width, int height, int leftMargin, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.leftMargin = leftMargin;
        params.topMargin = topMargin;
        return params;
    }

    private static String messageOf(Exception error, String fallback) {
        String message = error.getMessage();
        return message == null || message.trim().isEmpty() ? fallback : message;
    }
}

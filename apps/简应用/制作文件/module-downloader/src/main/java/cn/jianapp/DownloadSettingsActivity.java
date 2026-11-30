package cn.jianapp;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import cn.jianapp.downloader.DownloadDestination;

import com.google.android.material.button.MaterialButton;

import cn.jianui.JianUi;

/** Uses Android's notification preferences; download storage stays owned by the downloader. */
public final class DownloadSettingsActivity extends Activity {
    private static final String RESULTS_CHANNEL = "jian.download.results";
    private static final int PICK_DIRECTORY = 7422;
    private NotificationManager notifications;
    private MaterialButton notificationRow;
    private TextView directoryLabel, resetDirectory;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        notifications = getSystemService(NotificationManager.class);
        if (notifications.getNotificationChannel(RESULTS_CHANNEL) == null) {
            notifications.createNotificationChannel(new NotificationChannel(RESULTS_CHANNEL,
                    "下载结果", NotificationManager.IMPORTANCE_DEFAULT));
        }
        LinearLayout page = ToolUi.page(this, "下载设置");
        Context theme = DownloadUi.theme(this);

        LinearLayout notification = new LinearLayout(this);
        notification.setOrientation(LinearLayout.VERTICAL);
        notification.setBackground(ToolUi.shape(this, JianV3.DOWNLOAD_FILL, JianUi.GROUP_RADIUS, 0));
        notification.setClipToOutline(true);
        notificationRow = MaterialUi.groupRow(theme, AppIcons.resource("settings"),
                "下载结果通知", this::openNotificationSettings);
        notificationRow.setIconTint(DownloadUi.accentForeground());
        notificationRow.setBackgroundTintList(android.content.res.ColorStateList.valueOf(JianV3.DOWNLOAD_FILL));
        notificationRow.setTextColor(ToolUi.TEXT_PRIMARY);
        notificationRow.setAllCaps(false);
        notificationRow.setSingleLine(false);
        ToolUi.add(this, notification, notificationRow, 0);
        ToolUi.add(this, page, notification, 0);

        LinearLayout storage = DownloadUi.container(this);
        ToolUi.add(this, storage, DownloadUi.heading(this, "默认下载文件夹", 16), 0);
        directoryLabel = ToolUi.text(this, "", 14);
        ToolUi.add(this, storage, directoryLabel, 4);
        ToolUi.add(this, storage, DownloadUi.action(theme, "选择文件夹", "folder", true, this::pickDirectory), 8);
        resetDirectory = DownloadUi.action(theme, "恢复应用内下载", null, false, () -> {
            DownloadDestination.reset(this);
            showDirectory();
        });
        ToolUi.add(this, storage, resetDirectory, 8);
        ToolUi.add(this, page, storage, 12);
    }

    @Override protected void onResume() {
        super.onResume();
        NotificationChannel channel = notifications.getNotificationChannel(RESULTS_CHANNEL);
        String state = !notifications.areNotificationsEnabled() ? "应用通知已关闭"
                : channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE ? "已开启" : "已关闭";
        notificationRow.setText("下载结果通知\n" + state);
        showDirectory();
    }

    private void showDirectory() {
        Uri tree = DownloadDestination.current(this);
        directoryLabel.setText(tree == null ? "应用内下载" : DownloadDestination.label(this, tree)
                + (DownloadDestination.canWrite(this, tree) ? " · 新任务直接写入" : " · 需要重新授权"));
        resetDirectory.setVisibility(tree == null ? View.GONE : View.VISIBLE);
    }

    private void pickDirectory() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        Uri tree = DownloadDestination.current(this);
        if (tree != null) picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, tree);
        try { startActivityForResult(picker, PICK_DIRECTORY); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "系统没有可用的文件夹选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_DIRECTORY || result != RESULT_OK || data == null) return;
        try { DownloadDestination.select(this, data.getData(), data.getFlags()); }
        catch (Exception failure) { Toast.makeText(this, "无法写入该文件夹，请另选一个目录", Toast.LENGTH_LONG).show(); }
        showDirectory();
    }

    private void openNotificationSettings() {
        Intent settings = new Intent(notifications.areNotificationsEnabled()
                ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS : Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, RESULTS_CHANNEL);
        try {
            startActivity(settings);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, "请在系统设置中管理下载通知", Toast.LENGTH_SHORT).show();
        }
    }
}

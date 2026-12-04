package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.StatFs;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import cn.jianapp.common.R;
import cn.jianapp.downloader.Downloads;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

/** Host settings and links to the owning component's actual controls. */
public final class JianSettingsActivity extends Activity {

    @Override protected void onCreate(Bundle state) {
        setTheme(R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        ToolUi.window(this);
        LinearLayout root = column();
        root.setBackgroundColor(ToolUi.BG);
        if (Build.VERSION.SDK_INT >= 35) root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        MaterialToolbar toolbar = new MaterialToolbar(this);
        toolbar.setTitle("设置");
        toolbar.setNavigationIcon(R.drawable.ic_ui_back);
        toolbar.setNavigationContentDescription("返回首页");
        toolbar.setNavigationOnClickListener(view -> finish());
        toolbar.setMinimumHeight(dp(48));
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = column();
        page.setPadding(dp(16), dp(4), dp(16), dp(20));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));

        LinearLayout app = section(page, "应用管理", JianV3.DOCUMENT_INK);
        row(app, R.drawable.ic_ui_modules, "模块管理", null, JianV3.VIDEO_FILL, JianV3.VIDEO_INK,
                () -> startActivity(new Intent(this, ModuleManagerActivity.class)));
        row(app, R.drawable.ic_ui_lock, "权限管理", null, JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK, this::systemDetails);
        row(app, R.drawable.ic_ui_link, "ADB 无线授权", null, JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK,
                () -> startActivity(new Intent(this, WirelessAdbActivity.class)));
        row(app, R.drawable.ic_m3_folder, "文件管理权限等级", null, JianV3.FILES_FILL, JianV3.FILES_INK,
                () -> StorageLevels.choose(this));

        LinearLayout data = section(page, "数据与联动", JianV3.FILES_INK);
        row(data, R.drawable.ic_m3_archive, "缓存与存储", null, JianV3.FILES_FILL, JianV3.FILES_INK, this::storage);
        row(data, R.drawable.ic_ui_link, "应用联动", null, JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK, this::handoff);
        row(data, R.drawable.ic_ui_lock, "AI 与自动化", null, JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK,
                () -> startActivity(new Intent(this, cn.jianapp.ecosystem.AutomationSettingsActivity.class)));

        LinearLayout modules = section(page, "模块设置", JianV3.VIDEO_INK);
        row(modules, R.drawable.ic_m3_download, "下载器", null, JianV3.DOWNLOAD_FILL, JianV3.DOWNLOAD_INK, this::downloadSettings);
        if (ModuleDataStore.installed(this, "player")) {
            row(modules, R.drawable.ic_m3_play_circle, "播放器", null, JianV3.VIDEO_FILL, JianV3.VIDEO_INK,
                    () -> {
                        if (ModuleRuntime.needsRestart("player")) ModuleRuntime.requestRestart(this);
                        else startActivity(new Intent(this, com.simpleplayer.app.PlayerSettingsActivity.class));
                    });
        }

        LinearLayout about = group(page, 16);
        row(about, R.drawable.ic_ui_refresh, "应用更新", null, JianV3.DOWNLOAD_FILL, JianV3.DOWNLOAD_INK,
                () -> startActivity(new Intent(this, AppUpdateActivity.class)));
        row(about, R.drawable.ic_ui_info, "关于简应用", "版本 " + version(), JianV3.DOCUMENT_FILL, JianV3.DOCUMENT_INK, this::about);
        setContentView(root);
    }

    private void downloadSettings() {
        Downloads.openSettings(this);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == StorageLevels.REQUEST_PUBLIC) StorageLevels.publicResult(this);
    }

    private void systemDetails() {
        openSystem(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }

    private void openSystem(Intent intent) {
        try { startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException e) { ToolUi.error(this, "此设备没有提供对应的系统设置入口。"); }
    }

    private void storage() {
        String available;
        try { available = Formatter.formatFileSize(this, new StatFs(getFilesDir().getAbsolutePath()).getAvailableBytes()); }
        catch (IllegalArgumentException e) { available = "暂不可查"; }
        new MaterialAlertDialogBuilder(this).setTitle("缓存与存储")
                .setMessage("设备可用空间：" + available + "\n下载位置由下载器管理。")
                .setPositiveButton("下载器设置", (dialog, choice) -> downloadSettings())
                .setNeutralButton("系统存储设置", (dialog, choice) -> systemDetails())
                .show();
    }

    private void handoff() {
        String state;
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo("cn.jianbrowser.smartcookielab", PackageManager.MATCH_DISABLED_COMPONENTS);
            state = info.applicationInfo.enabled ? "已安装 · " + info.versionName : "已停用";
        } catch (PackageManager.NameNotFoundException e) { state = "未安装"; }
        boolean receiving = false;
        try {
            var target = getPackageManager().getActivityInfo(new android.content.ComponentName(this, DownloadShareActivity.class), 0);
            receiving = target.exported && target.enabled && target.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException ignored) { }
        new MaterialAlertDialogBuilder(this).setTitle("应用联动")
                .setMessage("简浏览器：" + state + "\n\n下载接收入口：" + (receiving ? "已启用" : "不可用"))
                .setPositiveButton("打开系统应用设置", (dialog, choice) -> systemDetails())
                .show();
    }

    private void about() {
        new MaterialAlertDialogBuilder(this).setTitle("关于简应用")
                .setMessage("版本 " + version())
                .setPositiveButton("开源组件与许可", (dialog, choice) -> startActivity(
                        new Intent(this, HelpActivity.class).putExtra("licenses", true)))
                .setNeutralButton("使用帮助", (dialog, choice) -> HelpActivity.open(this))
                .show();
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "暂不可查"; }
    }

    private LinearLayout section(LinearLayout page, String title, int color) {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        View marker = new View(this);
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        marker.setBackground(ToolUi.shape(this, color, 2, 0));
        heading.addView(marker, new LinearLayout.LayoutParams(dp(4), dp(15)));
        TextView text = label(title, 14, ToolUi.TEXT, true);
        if (Build.VERSION.SDK_INT >= 28) text.setAccessibilityHeading(true);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-2, -2);
        gap.setMarginStart(dp(8));
        heading.addView(text, gap);
        ToolUi.add(this, page, heading, page.getChildCount() == 0 ? 4 : 14);
        return group(page, 6);
    }

    private LinearLayout group(LinearLayout page, int gap) {
        LinearLayout group = column();
        group.setBackground(ToolUi.shape(this, ToolUi.SURFACE, 20, 0));
        group.setClipToOutline(true);
        ToolUi.add(this, page, group, gap);
        return group;
    }

    private void row(LinearLayout group, int icon, String title, String detail, int fill, int ink, Runnable open) {
        if (group.getChildCount() > 0) {
            View line = new View(this);
            line.setBackgroundColor(ToolUi.LINE);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
            params.setMarginStart(dp(62));
            params.setMarginEnd(dp(12));
            group.addView(line, params);
        }
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(56));
        row.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        row.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf((ink & 0xffffff) | 0x24000000),
                null, new android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)));
        row.setFocusable(true);
        row.setOnClickListener(view -> open.run());
        row.setContentDescription(detail == null ? title : title + "，" + detail);
        row.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        ImageView picture = icon(icon, ink);
        picture.setPadding(dp(8), dp(8), dp(8), dp(8));
        picture.setBackground(ToolUi.shape(this, fill, 13, 0));
        row.addView(picture, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout words = column();
        words.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        words.addView(label(title, 16, ToolUi.TEXT, true));
        if (detail != null) words.addView(label(detail, 13, ToolUi.MUTED, false));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(0, -2, 1);
        middle.setMarginStart(dp(10));
        row.addView(words, middle);
        row.addView(icon(R.drawable.ic_ui_chevron_right, ToolUi.MUTED), new LinearLayout.LayoutParams(dp(20), dp(20)));
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private ImageView icon(int resource, int color) {
        ImageView icon = new ImageView(this);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setImageResource(resource);
        icon.setImageTintList(ColorStateList.valueOf(color));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return icon;
    }

    private TextView label(String value, int size, int color, boolean strong) {
        MaterialTextView label = new MaterialTextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (strong) label.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        return label;
    }

    private int dp(int size) { return ToolUi.dp(this, size); }
}

package cn.jianapp;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import rikka.shizuku.Shizuku;

public final class WirelessAdbActivity extends Activity {
    private static final int REQUEST = 107;
    private static final String MANAGER = "moe.shizuku.privileged.api";
    private static final String GUIDE = "https://shizuku.rikka.app/guide/setup/#start-via-wireless-debugging";

    private TextView state, authorize, manager, developerOptions;
    private boolean requesting;
    private final Shizuku.OnBinderReceivedListener connected = () -> runOnUiThread(this::refresh);
    private final Shizuku.OnBinderDeadListener disconnected = () -> runOnUiThread(() -> {
        requesting = false;
        refresh();
    });
    private final Shizuku.OnRequestPermissionResultListener answered = (code, result) -> {
        if (code == REQUEST) runOnUiThread(() -> {
            requesting = false;
            refresh();
        });
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = ToolUi.page(this, "ADB 无线授权");
        state = ToolUi.status(this, "");
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ToolUi.add(this, page, state, 0);
        authorize = ToolUi.primary(this, "授权简应用", this::request);
        manager = ToolUi.button(this, "打开 Shizuku", this::openManager);
        developerOptions = ToolUi.button(this, "打开开发者选项", () -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
        ToolUi.add(this, page, authorize, 12);
        ToolUi.add(this, page, manager, 8);
        ToolUi.add(this, page, developerOptions, 8);
        ToolUi.add(this, page, ToolUi.button(this, "无线配对说明", () -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(GUIDE)))), 8);
        Shizuku.addBinderReceivedListenerSticky(connected);
        Shizuku.addBinderDeadListener(disconnected);
        Shizuku.addRequestPermissionResultListener(answered);
    }

    @Override protected void onResume() { super.onResume(); refresh(); }

    @Override protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(connected);
        Shizuku.removeBinderDeadListener(disconnected);
        Shizuku.removeRequestPermissionResultListener(answered);
        super.onDestroy();
    }

    private void refresh() {
        if (isFinishing() || isDestroyed()) return;
        authorize.setVisibility(View.GONE);
        developerOptions.setVisibility(Build.VERSION.SDK_INT >= 30 ? View.VISIBLE : View.GONE);
        manager.setText("打开 Shizuku");
        if (Build.VERSION.SDK_INT < 30) {
            state.setText("无线配对需要 Android 11 或以上。");
            return;
        }
        if (!Shizuku.pingBinder()) {
            state.setText("Shizuku 未连接。请在无线调试中配对，再启动 Shizuku。");
            return;
        }
        try {
            if (Shizuku.isPreV11()) { state.setText("请更新 Shizuku 后重试。"); return; }
            int uid = Shizuku.getUid();
            if (uid != 2000) { state.setText("当前服务未以 ADB 身份运行。"); return; }
            boolean granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                state.setText("ADB 服务已连接，简应用已获授权。");
                manager.setText("在 Shizuku 管理或撤销授权");
            } else if (Shizuku.shouldShowRequestPermissionRationale()) {
                state.setText("简应用未获授权。可在 Shizuku 的应用管理中修改。");
                manager.setText("在 Shizuku 管理授权");
            } else {
                state.setText(requesting ? "等待授权确认…" : "ADB 服务已连接，等待授权。");
                authorize.setVisibility(View.VISIBLE);
                authorize.setEnabled(!requesting);
            }
        } catch (IllegalStateException | SecurityException failure) {
            state.setText("无法读取授权状态，请重新打开 Shizuku。");
        }
    }

    private void request() {
        if (requesting || !Shizuku.pingBinder()) { refresh(); return; }
        try {
            if (Shizuku.isPreV11() || Shizuku.getUid() != 2000
                    || Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) { refresh(); return; }
            requesting = true;
            Shizuku.requestPermission(REQUEST);
            refresh();
        } catch (IllegalStateException | SecurityException failure) {
            requesting = false;
            refresh();
        }
    }

    private void openManager() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(MANAGER);
        open(launch != null ? launch : new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")));
    }

    private void open(Intent intent) {
        try { startActivity(intent); }
        catch (android.content.ActivityNotFoundException | SecurityException failure) {
            ToolUi.error(this, "找不到可用的系统入口。");
        }
    }
}

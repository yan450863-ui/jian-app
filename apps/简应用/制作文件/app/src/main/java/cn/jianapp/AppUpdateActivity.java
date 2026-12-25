package cn.jianapp;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AppUpdateActivity extends Activity {
    static final String CHECK_ON_OPEN = "cn.jianapp.UPDATE_CHECK";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private TextView state, notes, check, download, full, install;
    private AppUpdateFeed available;
    private AppUpdateFeed.Patch patch;
    private File ready;
    private boolean pendingPermission, busy;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout page = ToolUi.page(this, "应用更新");
        String version = "";
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = info.versionName;
        } catch (PackageManager.NameNotFoundException ignored) { }
        ToolUi.add(this, page, ToolUi.subtitle(this, "当前版本 " + version + " · 官网与 GitHub"), 0);
        state = ToolUi.status(this, "");
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        state.setVisibility(View.GONE);
        ToolUi.add(this, page, state, 12);
        notes = ToolUi.text(this, "", 15);
        notes.setVisibility(View.GONE);
        ToolUi.add(this, page, notes, 8);
        check = ToolUi.primary(this, "检查更新", this::check);
        download = ToolUi.primary(this, "下载更新", () -> download(patch));
        full = ToolUi.button(this, "下载完整安装包", () -> download(null));
        install = ToolUi.primary(this, "安装更新", this::install);
        ToolUi.add(this, page, check, 12);
        ToolUi.add(this, page, download, 12);
        ToolUi.add(this, page, full, 8);
        ToolUi.add(this, page, install, 12);
        TextView website = ToolUi.button(this, "简应用官网", () -> AppUpdatePrompt.openWebsite(this));
        TextView github = ToolUi.button(this, "GitHub 更新地址", () -> AppUpdatePrompt.openGitHub(this, available));
        if (getResources().getConfiguration().screenWidthDp < 400 || getResources().getConfiguration().fontScale > 1.1f) {
            ToolUi.add(this, page, website, 12);
            ToolUi.add(this, page, github, 8);
        } else ToolUi.row(this, page, website, github);
        if (saved != null) {
            pendingPermission = saved.getBoolean("permission");
            String path = saved.getString("apk");
            File candidate = path == null ? null : new File(path);
            if (AppUpdater.isReadyFile(this, candidate)) {
                ready = candidate;
                message("更新已校验，可以安装。", false);
            }
        }
        controls();
        if (saved == null && getIntent().getBooleanExtra(CHECK_ON_OPEN, false)) check();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("permission", pendingPermission);
        if (ready != null) out.putString("apk", ready.getAbsolutePath());
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingPermission) {
            pendingPermission = false;
            if (getPackageManager().canRequestPackageInstalls()) install();
            else message("尚未允许安装，可再次点击「安装更新」。", true);
        }
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    private void controls() {
        check.setEnabled(!busy);
        check.setVisibility(available == null && ready == null ? View.VISIBLE : View.GONE);
        download.setVisibility(available != null && ready == null ? View.VISIBLE : View.GONE);
        full.setVisibility(available != null && patch != null && ready == null ? View.VISIBLE : View.GONE);
        install.setVisibility(ready == null ? View.GONE : View.VISIBLE);
        download.setEnabled(!busy);
        full.setEnabled(!busy);
        if (available != null) {
            AppUpdateFeed.Asset asset = patch == null ? available.apk : patch.asset;
            download.setText((patch == null ? "下载更新" : "下载补丁") + " · " + Formatter.formatFileSize(this, asset.size));
            full.setText("下载完整安装包 · " + Formatter.formatFileSize(this, available.apk.size));
        }
    }

    private void message(String text, boolean error) {
        state.setText(text);
        ToolUi.statusTone(this, state, error ? ToolUi.ERROR : ToolUi.TEXT_SECONDARY,
                error ? ToolUi.ERROR_CONTAINER : ToolUi.SURFACE_GROUP);
        state.setVisibility(View.VISIBLE);
    }

    private void check() {
        if (busy) return;
        busy = true;
        controls();
        message("正在检查更新…", false);
        worker.execute(() -> {
            try {
                AppUpdateFeed latest = AppUpdater.check();
                boolean newer = latest.code > AppUpdater.installedCode(this);
                AppUpdateFeed.Patch matching = null;
                if (newer) {
                    try { matching = AppUpdater.matchingPatch(this, latest); }
                    catch (IOException ignored) { /* The full APK is still available. */ }
                }
                AppUpdateFeed.Patch selected = matching;
                done(() -> {
                    if (!newer) { message("当前已是最新版本。", false); return; }
                    available = latest;
                    patch = selected;
                    message("发现新版本 " + latest.version, false);
                    notes.setText(latest.notes);
                    notes.setVisibility(latest.notes.isEmpty() ? View.GONE : View.VISIBLE);
                });
            } catch (IOException | RuntimeException error) {
                done(() -> message("暂时无法检查更新，请稍后重试或前往官网、GitHub 查看。", true));
            }
        });
    }

    private void download(AppUpdateFeed.Patch selected) {
        if (busy || available == null) return;
        busy = true;
        controls();
        message(selected == null ? "正在下载并校验安装包…" : "正在下载并应用补丁…", false);
        AppUpdateFeed feed = available;
        worker.execute(() -> {
            try {
                File verified = AppUpdater.prepare(this, feed, selected);
                done(() -> {
                    ready = verified;
                    message("更新已校验，可以安装。", false);
                });
            } catch (IOException | RuntimeException error) {
                done(() -> {
                    if (selected != null) {
                        patch = null;
                        message("补丁未能应用，请下载完整安装包。", true);
                    } else {
                        message("下载或校验失败，请重试。", true);
                    }
                });
            }
        });
    }

    private void done(Runnable result) {
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing()) return;
            busy = false;
            result.run();
            controls();
        });
    }

    private void install() {
        if (!AppUpdater.isReadyFile(this, ready)) {
            ready = null;
            message("安装包已失效，请重新下载。", true);
            controls();
            return;
        }
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                pendingPermission = true;
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.fromParts("package", getPackageName(), null)));
            } else {
                startActivity(AppUpdater.installer(this, ready));
            }
        } catch (ActivityNotFoundException | IllegalArgumentException | SecurityException error) {
            pendingPermission = false;
            message("系统安装页面无法打开。", true);
        }
    }
}

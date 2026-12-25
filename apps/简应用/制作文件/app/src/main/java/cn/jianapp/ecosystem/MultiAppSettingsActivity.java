// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.Switch;
import cn.jianapp.MultiAppLinks;
import cn.jianapp.contract.Protocol;
import cn.jianui.JianUi;
import java.text.DateFormat;
import java.util.Date;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.ProviderInfo;
import android.content.ContentProviderClient;
import android.widget.TextView;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local admission control plus verified, side-effect-free peer status cards. */
public final class MultiAppSettingsActivity extends Activity {
    private static final String[] PACKAGES = {PublicDownloadProvider.DOT, "cn.jianapp.offline", "cn.jianbrowser.smartcookielab"};
    private static final String[] NAMES = {"SugarDot", "简应用", "简浏览器"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(PACKAGES.length);
    private final boolean[] busy = new boolean[PACKAGES.length];
    private final TextView[] details = new TextView[PACKAGES.length];
    private final TextView[] actions = new TextView[PACKAGES.length];
    private final TextView[] settings = new TextView[PACKAGES.length];
    private TextView check;
    private int generation, remaining;
    private boolean checking, refreshPending, resumed;
    private record Result(String message, boolean offerOpen, boolean offerSettings) {
        Result(String message, boolean offerOpen) { this(message, offerOpen, false); }
    }
    @Override protected void onCreate(Bundle state) { super.onCreate(state); build(); }
    @Override protected void onResume() { super.onResume(); resumed = true; inspect(); }
    @Override protected void onPause() { resumed = false; super.onPause(); }

    private void build() {
        LinearLayout page = JianUi.page(this, "多应用联通", this::finish);
        Switch toggle = new Switch(this);
        toggle.setText("开启多应用联通"); toggle.setTextSize(16);
        toggle.setTextColor(JianUi.TEXT); toggle.setMinimumHeight(JianUi.dp(this, 48));
        toggle.setChecked(MultiAppLinks.enabled(this));
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            try {
                MultiAppLinks.setEnabled(this, enabled);
                if (!enabled) {
                    for (int i = 0; i < details.length; i++) display(i, new Result("简应用已关闭联通", false));
                }
                inspect();
            }
            catch (RuntimeException failure) { build(); JianUi.error(this, "多应用联通", "设置未保存，请重试。"); }
        });
        JianUi.add(this, page, toggle, 8);
        JianUi.add(this, page, JianUi.text(this, "允许已连接的应用按已授予的权限协作", 14), 8);
        for (int i = 0; i < PACKAGES.length; i++) {
            int index = i;
            LinearLayout card = JianUi.card(this);
            JianUi.add(this, card, JianUi.title(this, NAMES[i]), 0);
            details[i] = JianUi.text(this, "正在检查…", 14);
            details[i].setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
            JianUi.add(this, card, details[i], 8);
            actions[i] = JianUi.button(this, "打开" + NAMES[i], () -> openPeer(PACKAGES[index]));
            actions[i].setVisibility(android.view.View.GONE);
            JianUi.add(this, card, actions[i], 8);
            settings[i] = JianUi.button(this, "应用设置", () -> openSettings(PACKAGES[index]));
            settings[i].setVisibility(android.view.View.GONE);
            JianUi.add(this, card, settings[i], 8);
            JianUi.add(this, page, card, 12);
        }
        check = JianUi.button(this, "检查连接", this::inspect);
        JianUi.add(this, page, check, 16);
        JianUi.add(this, page, JianUi.button(this, "管理授权", () -> startActivity(new Intent(this, AutomationSettingsActivity.class))), 8);
        JianUi.add(this, page, JianUi.text(this, "关闭后不再受理新操作，已受理任务和历史记录保留。", 13), 12);
    }

    // Only offer an OS-owned settings page. Never grant autostart or change a peer's switch.
    private Intent autoStartPage() {
        Intent intent = new Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter");
        try {
            ResolveInfo page = getPackageManager().resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY
                    | PackageManager.MATCH_SYSTEM_ONLY);
            if (page != null && page.activityInfo != null && page.activityInfo.exported
                    && page.activityInfo.enabled && "com.miui.securitycenter".equals(page.activityInfo.packageName))
                return intent.setClassName(page.activityInfo.packageName, page.activityInfo.name);
        } catch (RuntimeException unavailable) { /* Standard app details remain available. */ }
        return null;
    }

    private void openSettings(String name) {
        Intent autoStart = autoStartPage();
        if (autoStart != null) {
            try { startActivity(autoStart); return; }
            catch (RuntimeException unavailable) { /* OEM page can be restricted. */ }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", name, null)));
        } catch (RuntimeException unavailable) {
            JianUi.error(this, "多应用联通", "请在系统设置的应用管理中检查后台启动权限。");
        }
    }

    private void openPeer(String name) {
        PackageManager pm = getPackageManager();
        try {
            Intent launch = pm.getLaunchIntentForPackage(name);
            if (launch != null && launch.getComponent() != null && name.equals(launch.getComponent().getPackageName())
                    && pm.checkSignatures(getPackageName(), name) == PackageManager.SIGNATURE_MATCH) {
                startActivity(launch);
                return;
            }
        } catch (RuntimeException ignored) { }
        JianUi.error(this, "多应用联通", "无法打开该应用，请检查安装状态后重试。");
    }

    private void inspect() {
        if (!resumed || isDestroyed() || isFinishing()) return;
        if (checking) { refreshPending = true; return; }
        checking = true;
        check.setEnabled(false);
        check.setText("正在检查…");
        int request = ++generation;
        boolean enabled = MultiAppLinks.enabled(this);
        remaining = PACKAGES.length;
        for (int i = 0; i < PACKAGES.length; i++) {
            int index = i;
            if (busy[i]) {
                complete(request, index, enabled ? new Result("上次检查尚未返回，请打开应用后重试。",
                        !PACKAGES[i].equals(getPackageName())) : new Result("简应用已关闭联通", false));
                continue;
            }
            busy[i] = true;
            // Binder calls cannot always be interrupted. Keep each slow peer to one pending call.
            boolean[] timedOut = {false};
            Runnable timeout = () -> {
                timedOut[0] = true;
                complete(request, index, new Result("检查超时。请打开" + NAMES[index]
                    + "，再返回检查连接。", !PACKAGES[index].equals(getPackageName())));
            };
            main.postDelayed(timeout, 6000);
            workers.execute(() -> {
                Result result;
                try { result = status(PACKAGES[index], enabled); }
                catch (SecurityException denied) { result = new Result("系统拒绝访问应用信息，请检查系统权限。", false); }
                catch (RuntimeException failed) { result = new Result("暂时无法读取应用信息，请重试。", false); }
                Result answer = result;
                main.post(() -> {
                    busy[index] = false;
                    if (isDestroyed() || isFinishing()) return;
                    if (request == generation && !timedOut[0]) {
                        main.removeCallbacks(timeout);
                        complete(request, index, answer);
                    } else if (request != generation) {
                        // A completed older call must not replace a more recent check after returning from settings.
                        if (resumed && MultiAppLinks.enabled(this)) inspect();
                    } else if (resumed && !refreshPending && enabled == MultiAppLinks.enabled(this)) {
                        display(index, answer);
                    }
                });
            });
        }
    }

    private void complete(int request, int index, Result result) {
        if (request != generation || isFinishing() || isDestroyed()) return;
        if (!refreshPending) display(index, result);
        if (--remaining != 0) return;
        checking = false;
        check.setEnabled(true);
        check.setText("检查连接");
        if (refreshPending) { refreshPending = false; inspect(); }
    }

    private void display(int index, Result result) {
        boolean autoStart = result.offerSettings && autoStartPage() != null;
        String guidance = autoStart ? "\n若每次都要先打开，请在后台自启动中允许" + NAMES[index] + "。"
                : result.offerSettings ? "\n若仍无法连接，请检查该应用的后台启动限制。" : "";
        details[index].setText(result.message + guidance);
        actions[index].setVisibility(result.offerOpen ? android.view.View.VISIBLE : android.view.View.GONE);
        settings[index].setVisibility(result.offerSettings ? android.view.View.VISIBLE : android.view.View.GONE);
        if (result.offerSettings) {
            String label = autoStart ? "后台自启动设置" : "应用设置";
            settings[index].setText(label);
            settings[index].setContentDescription(NAMES[index] + "，" + label);
        }
    }

    private Result status(String name, boolean enabled) {
        PackageManager pm = getPackageManager();
        PackageInfo info;
        try { info = pm.getPackageInfo(name, PackageManager.MATCH_DISABLED_COMPONENTS); }
        catch (PackageManager.NameNotFoundException missing) { return new Result("未安装，请安装同签名版本。", false); }
        String version = info.versionName == null ? "未知" : info.versionName;
        String prefix = "版本 " + version + " · 签名";
        if (pm.checkSignatures(getPackageName(), name) != PackageManager.SIGNATURE_MATCH)
            return new Result(prefix + "不一致\n请先备份数据并核对安装来源。", false);
        prefix += "一致\n";
        if (info.applicationInfo == null || !info.applicationInfo.enabled)
            return new Result(prefix + "应用已停用，请在系统设置中启用。", false);
        if (!enabled) return new Result(prefix + "简应用已关闭联通", false);
        if (name.equals(getPackageName())) return new Result(prefix + "本机已开启", false);
        if ((info.applicationInfo.flags & ApplicationInfo.FLAG_SUSPENDED) != 0)
            return new Result(prefix + "应用已暂停，请先在系统中恢复使用。", false);
        if ((info.applicationInfo.flags & ApplicationInfo.FLAG_STOPPED) != 0)
            return new Result(prefix + "应用处于停止状态。打开一次，返回后自动检查。", true, true);
        String authority = name + ".multiapp";
        ProviderInfo provider = pm.resolveContentProvider(authority, 0);
        if (provider == null || !provider.exported || !provider.enabled || !name.equals(provider.packageName)
                || provider.applicationInfo == null || provider.applicationInfo.uid != info.applicationInfo.uid)
            return new Result(prefix + "状态接口不可用，请打开配套应用并检查版本。", true);
        Bundle response;
        try {
            response = queryStatus(authority);
            if (response == null) return new Result(prefix + "未收到回应，系统可能限制了后台启动。打开应用后返回即可复查。", true, true);
        } catch (SecurityException denied) {
            return new Result(prefix + "联通请求被拒绝，请检查系统的应用间启动限制。", true, true);
        } catch (android.os.RemoteException | RuntimeException unavailable) {
            return new Result(prefix + "暂时无法连接，打开应用后返回即可复查。", true, true);
        }
        if (!(response.get("schemaVersion") instanceof Integer schema) || schema != 1
                || !name.equals(response.getString("packageName")) || !(response.get("enabled") instanceof Boolean peerEnabled)
                || !(response.get("versionName") instanceof String reported) || reported.isEmpty()
                || response.containsKey("code") && !"OK".equals(response.getString("code")))
            return new Result(prefix + "状态接口返回异常，请检查配套版本。", true);
        if (!reported.equals(info.versionName))
            return new Result(prefix + "运行版本与安装版本不一致，请重新打开应用。", true);
        if (!peerEnabled) return new Result(prefix + "对方已关闭联通，请在对方的「多应用联通」中开启。", true);
        if (!PublicDownloadProvider.DOT.equals(name)) return new Result(prefix + "已连接", false);
        prefix += "已连接\n";
        if (pm.checkPermission(Protocol.PERMISSION, name) != PackageManager.PERMISSION_GRANTED)
            return new Result(prefix + "系统尚未授予配套下载权限，请核对双方安装版本。", true);
        try {
            AutomationCaller caller = AutomationCaller.forStatus(this, name);
            AutomationAccess access = new AutomationAccess(this);
            long expires = access.expiresAt(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT);
            if (expires == 0) return new Result(prefix + "下载待授权。请在 SugarDot 的「多应用联通」中点「授权下载」。", true);
            return new Result(prefix + "下载授权至 " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(expires))
                    + (access.fullAccess(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT) ? " · 完全访问" : " · 每次确认"), false);
        } catch (Exception unavailable) {
            return new Result(prefix + "下载授权暂时无法读取，请检查「管理授权」。", false);
        }
    }

    private Bundle queryStatus(String authority) throws android.os.RemoteException {
        Uri uri = Uri.parse("content://" + authority);
        for (int attempt = 0; attempt < 2; attempt++) {
            try (ContentProviderClient client = getContentResolver().acquireUnstableContentProviderClient(uri)) {
                // An installed provider can be denied cold start by the OS. Do not immediately wake it twice.
                if (client == null) return null;
                Bundle result = client.call("status", null, null);
                if (result != null) return result;
            } catch (android.os.DeadObjectException restarting) {
                if (attempt != 0) throw restarting;
            }
        }
        return null;
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        workers.shutdownNow();
        super.onDestroy();
    }
}

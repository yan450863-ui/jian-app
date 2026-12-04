// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.Switch;
import cn.jianapp.MultiAppLinks;
import cn.jianapp.contract.Protocol;
import cn.jianui.JianUi;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local admission control plus verified, side-effect-free peer status cards. */
public final class MultiAppSettingsActivity extends Activity {
    private static final String[] PACKAGES = {PublicDownloadProvider.DOT, "cn.jianapp.offline", "cn.jianbrowser.smartcookielab"};
    private static final String[] NAMES = {"SugarDot", "简应用", "简浏览器"};
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ThreadPoolExecutor probes = new java.util.concurrent.ThreadPoolExecutor(
            0, 2, 30, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>(),
            runnable -> new Thread(runnable, "multiapp-status"), new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private LinearLayout[] cards;
    private boolean checking;
    private int generation;

    @Override protected void onCreate(Bundle state) { super.onCreate(state); build(); }
    @Override protected void onResume() { super.onResume(); inspect(); }

    private void build() {
        LinearLayout page = JianUi.page(this, "多应用联通", this::finish);
        Switch toggle = new Switch(this);
        toggle.setText("开启多应用联通"); toggle.setTextSize(16);
        toggle.setTextColor(JianUi.TEXT); toggle.setMinimumHeight(JianUi.dp(this, 48));
        toggle.setChecked(MultiAppLinks.enabled(this));
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            try { MultiAppLinks.setEnabled(this, enabled); inspect(); }
            catch (RuntimeException failure) { build(); JianUi.error(this, "多应用联通", "设置未保存，请重试。"); }
        });
        JianUi.add(this, page, toggle, 8);
        JianUi.add(this, page, JianUi.text(this, "允许已连接的应用按已授予的权限协作", 14), 8);
        cards = new LinearLayout[PACKAGES.length];
        for (int i = 0; i < cards.length; i++) {
            cards[i] = JianUi.card(this);
            JianUi.add(this, cards[i], JianUi.text(this, NAMES[i] + "\n正在检查…", 15), 0);
            JianUi.add(this, page, cards[i], 12);
        }
        JianUi.add(this, page, JianUi.button(this, "检查连接", this::inspect), 16);
        JianUi.add(this, page, JianUi.button(this, "管理授权", () -> startActivity(new Intent(this, AutomationSettingsActivity.class))), 8);
        JianUi.add(this, page, JianUi.text(this, "关闭后不再受理新操作，已受理任务、只读查询和历史保留。此开关不授予能力权限；授权可单独撤销。", 13), 12);
    }

    private void inspect() {
        if (checking || cards == null || isDestroyed()) return;
        checking = true;
        int request = ++generation;
        boolean enabled = MultiAppLinks.enabled(this);
        worker.execute(() -> {
            String[] results = new String[PACKAGES.length];
            for (int i = 0; i < PACKAGES.length; i++) results[i] = status(PACKAGES[i], enabled);
            runOnUiThread(() -> {
                checking = false;
                if (isDestroyed() || isFinishing()) return;
                if (enabled != MultiAppLinks.enabled(this) || request != generation) { inspect(); return; }
                for (int i = 0; i < cards.length; i++) {
                    cards[i].removeAllViews();
                    JianUi.add(this, cards[i], JianUi.title(this, NAMES[i]), 0);
                    JianUi.add(this, cards[i], JianUi.text(this, results[i], 14), 8);
                }
            });
        });
    }

    private String status(String name, boolean enabled) {
        PackageInfo info;
        try { info = getPackageManager().getPackageInfo(name, PackageManager.MATCH_DISABLED_COMPONENTS); }
        catch (PackageManager.NameNotFoundException missing) { return "版本：未安装\n签名：未核对\n联通状态：未安装\n下一步：安装现行同签名版本。"; }
        String prefix = "版本：" + info.versionName;
        boolean matches = getPackageManager().checkSignatures(getPackageName(), name) == PackageManager.SIGNATURE_MATCH;
        prefix += "\n签名：" + (matches ? "一致" : "不一致");
        if (!matches) return prefix + "\n联通状态：签名不一致\n下一步：备份数据后按统一签名迁移说明处理；不要直接卸载。";
        if (info.applicationInfo == null || !info.applicationInfo.enabled)
            return prefix + "\n联通状态：连接失败\n原因：应用已停用。\n下一步：在系统应用设置中启用。";
        if (!enabled) return prefix + "\n联通状态：已关闭\n下一步：开启上方总开关。";
        if (name.equals(getPackageName())) return prefix + "\n联通状态：已就绪\n本端状态接口可用，具体能力仍按授权执行。";
        try {
            java.util.concurrent.Future<Bundle> probe = probes.submit(() -> {
                try (android.content.ContentProviderClient client = getContentResolver().acquireUnstableContentProviderClient(Uri.parse("content://" + name + ".multiapp"))) {
                    return client == null ? null : client.call("status", null, null);
                }
            });
            Bundle response;
            try { response = probe.get(3, java.util.concurrent.TimeUnit.SECONDS); }
            finally { probe.cancel(true); }
            if (response == null || !(response.get("schemaVersion") instanceof Integer) || response.getInt("schemaVersion") != 1 || !name.equals(response.getString("packageName"))
                    || !info.versionName.equals(response.getString("versionName")) || !response.containsKey("enabled")
                    || !(response.get("enabled") instanceof Boolean)
                    || response.containsKey("code") && !"OK".equals(response.getString("code")))
                return prefix + "\n联通状态：连接失败\n原因：状态响应无效。\n下一步：更新配套应用后重新检查。";
            if (!response.getBoolean("enabled")) return prefix + "\n联通状态：已关闭\n下一步：在该应用的多应用联通页面开启开关。";
            if (PublicDownloadProvider.DOT.equals(name)) {
                AutomationCaller caller = AutomationCaller.installed(this, name);
                AutomationAccess access = new AutomationAccess(this);
                long expires = access.expiresAt(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT);
                if (expires == 0) return prefix + "\n联通状态：待授权\n状态接口已连接；公开附件下载未授权或已到期。\n下一步：在 SugarDot 发起下载授权，确认后可在有效期内复用。";
                return prefix + "\n联通状态：已就绪\n公开附件下载有效至 " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(expires))
                        + (access.fullAccess(caller, Protocol.DOWNLOAD_PUBLIC_ATTACHMENT) ? "\n模式：完全访问（已授权范围内免逐次确认）" : "\n模式：每次动作确认")
                        + "\n下一步：可调用已授权能力，或通过管理授权撤销。";
            }
            return prefix + "\n联通状态：已就绪\n状态接口已连接，具体能力按各自授权执行。";
        } catch (Exception unavailable) { return prefix + "\n联通状态：连接失败\n原因：状态接口不可达或权限被拒绝。\n下一步：打开该应用确认设置，再检查连接。"; }
    }
    @Override protected void onDestroy() { worker.shutdownNow(); probes.shutdownNow(); super.onDestroy(); }
}

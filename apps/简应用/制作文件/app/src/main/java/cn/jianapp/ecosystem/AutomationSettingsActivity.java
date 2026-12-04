// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.LinearLayout;
import cn.jianapp.contract.AutomationGrant;
import cn.jianapp.contract.AutomationProtocol;
import cn.jianapp.contract.CapabilitySpec;
import cn.jianapp.contract.StandardCapabilities;
import cn.jianui.JianUi;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

/** User-visible consent inventory. No source URLs, file contents, credentials or auth tokens. */
public final class AutomationSettingsActivity extends Activity {
    @Override protected void onCreate(Bundle state) { super.onCreate(state); refresh(); }

    private void refresh() {
        LinearLayout page = JianUi.page(this, "AI 与自动化", this::finish);
        JianUi.add(this, page, JianUi.text(this, "管理外部应用对简应用工具的访问。普通模式每次确认具体动作；完全访问仅限明确授权的公开附件下载。授权最长24小时。", 15), 12);
        JianUi.add(this, page, JianUi.text(this, "撤销后资源编号失效；已运行任务、已打开文件不自动中断。系统文件授权可能同时供其他模块使用，不随自动化授权一并删除。", 14), 12);
        JianUi.add(this, page, JianUi.button(this, "撤销全部授权", () -> new AlertDialog.Builder(this)
                .setTitle("撤销全部授权？").setMessage("新请求与结果读取将被拒绝。已运行任务仍可在对应模块中查看和取消。")
                .setNegativeButton("返回", null).setPositiveButton("撤销", (dialog, which) -> change(() -> new AutomationAccess(this).clear())).show()), 16);
        try { AutomationAccess.WORKER.execute(() -> {
            try {
                List<AutomationGrant> grants = new AutomationAccess(this).list();
                List<String> history = new AutomationAccess(this).recentCalls();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (grants.isEmpty()) JianUi.add(this, page, JianUi.text(this, "暂无已授权的应用", 15), 20);
                    for (AutomationGrant grant : grants) {
                        CapabilitySpec specification = StandardCapabilities.find(grant.capabilityId);
                        String title = AutomationProtocol.CATALOG_SCOPE.equals(grant.capabilityId) ? "读取工具目录"
                                : specification == null ? grant.capabilityId : specification.title;
                        String expiry = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                .format(new Date(grant.expiresAt));
                        String state = grant.expiresAt <= System.currentTimeMillis() ? "已到期" : "有效至 " + expiry;
                        LinearLayout card = JianUi.card(this);
                        JianUi.add(this, card, JianUi.text(this, grant.packageName + "\n" + title + "\n" + state, 15), 0);
                        if (cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(grant.capabilityId)
                                && PublicDownloadProvider.DOT.equals(grant.packageName) && grant.expiresAt > System.currentTimeMillis()) {
                            try {
                                AutomationCaller caller = AutomationCaller.installed(this, grant.packageName);
                                AutomationAccess access = new AutomationAccess(this);
                                if (access.expiresAt(caller, grant.capabilityId) == grant.expiresAt && access.sameSignature(caller)) {
                                    boolean full = access.fullAccess(caller, grant.capabilityId);
                                    JianUi.add(this, card, JianUi.text(this, full ? "模式：完全访问" : "模式：每次动作确认", 14), 8);
                                    JianUi.add(this, card, JianUi.button(this, full ? "改为每次确认" : "改为完全访问", () -> new AlertDialog.Builder(this)
                                            .setTitle(full ? "恢复每次确认？" : "允许完全访问？")
                                            .setMessage(full ? "后续每个公开附件下载需要确认。授权到期时间不变。"
                                                    : "仅允许同签名 SugarDot 在当前授权期内直接提交公开附件下载，不再逐次确认。不会授权其他能力，不会延长授权。")
                                            .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, which) ->
                                                    change(() -> new AutomationAccess(this).setFullAccess(grant, !full))).show()), 8);
                                }
                            } catch (Exception stale) { JianUi.add(this, card, JianUi.text(this, "应用身份已改变，请撤销旧授权后重试。", 14), 8); }
                        }
                        JianUi.add(this, card, JianUi.button(this, "撤销授权", () -> change(() -> new AutomationAccess(this).revoke(grant))), 12);
                        JianUi.add(this, page, card, 16);
                    }
                    JianUi.section(this, page, "最近调用", "只记录调用状态，不记录输入内容和凭据。");
                    for (String item : history) JianUi.add(this, page, JianUi.text(this, item, 13), 12);
                });
            } catch (RuntimeException invalid) { showError("授权记录无法读取，可使用“撤销全部授权”重置。"); }
        }); } catch (RejectedExecutionException full) { showError("请求处理中，请稍后重新打开。"); }
    }

    private void change(Runnable change) {
        try { AutomationAccess.WORKER.execute(() -> {
            try { change.run(); runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) refresh(); }); }
            catch (RuntimeException failure) { showError("撤销未能保存，请重试。"); }
        }); } catch (RejectedExecutionException full) { showError("请求处理中，请稍后重试。"); }
    }
    private void showError(String message) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) JianUi.error(this, "AI 与自动化", message); });
    }
}

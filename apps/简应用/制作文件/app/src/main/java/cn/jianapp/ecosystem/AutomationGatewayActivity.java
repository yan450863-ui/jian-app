// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.AutomationCodec;
import cn.jianui.JianUi;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;

/** Result-only external automation with real caller identity and visible, revocable user consent. */
public final class AutomationGatewayActivity extends Activity {
    private AutomationCodec.Call call;
    private AutomationCaller caller;
    private volatile boolean dispatching;
    private volatile boolean delivered;
    private Request prepared;
    private boolean offerFullAccess;
    private volatile boolean selectedFullAccess;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 31) getWindow().setHideOverlayWindows(true);
        if (state != null) { finishError("INTERRUPTED", "界面已重建，请使用原请求编号查询或重试"); return; }
        try { call = AutomationCodec.decode(getIntent()); }
        catch (RuntimeException invalid) { finishError("INVALID_REQUEST", "自动化请求格式无效"); return; }
        busy("检查调用方…");
        submit(() -> {
            caller = AutomationCaller.verify(this);
            AutomationAccess access = new AutomationAccess(this);
            if (!AutomationProtocol.STATUS.equals(call.method) && !admissionOpen()) return;
            if (Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(call.capabilityId) && !access.sameSignature(caller)) {
                finishError("UNAUTHORIZED", "公开附件入口仅供同签名的生态应用使用"); return;
            }
            if (AutomationProtocol.LIST.equals(call.method)) {
                if (access.allows(caller, AutomationProtocol.CATALOG_SCOPE)) listTools();
                else consent("读取工具目录", "读取简应用当前模块及能力说明，不会读取文件内容。", () -> {
                    submit(() -> { fresh(); if (!admissionOpen()) return; access.grant(caller, AutomationProtocol.CATALOG_SCOPE); listTools(); });
                });
            } else if (AutomationProtocol.AUTHORIZE.equals(call.method)) {
                Capability capability = findCapability();
                if (capability == null || capability.specification == null) { finishError("MODULE_NOT_INSTALLED", "该能力尚未接入"); return; }
                boolean delegatedDownload = cn.jianapp.BuildConfig.ECOSYSTEM_INTEGRATION
                        && Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(call.capabilityId)
                        && PublicDownloadProvider.DOT.equals(caller.packageName);
                if (access.allows(caller, call.capabilityId)) { finishAuthorization(access); return; }
                offerFullAccess = delegatedDownload;
                consent(capability.specification.title, capability.specification.description
                        + (delegatedDownload ? "\n\n授权后，每次在 SugarDot 确认下载，简应用才会在后台下载该公开附件。"
                                : "\n\n授权后可查询或取消本应用发起的任务。每次执行仍须确认具体内容。"), () -> submit(() -> {
                    fresh(); if (!admissionOpen()) return;
                    access.grant(caller, call.capabilityId, selectedFullAccess && delegatedDownload);
                    finishAuthorization(access);
                }));
            } else if (!access.allows(caller, call.capabilityId)) {
                finishError("AUTHORIZATION_REQUIRED", "请先授权该能力");
            } else if (AutomationProtocol.BIND_RESOURCE.equals(call.method)) {
                Capability capability = findCapability();
                if (capability == null || capability.specification == null || capability.specification.resources == null
                        || !capability.specification.resources.automationReferences) { finishError("INVALID_REQUEST", "该能力不接受资源绑定"); return; }
                String uri = (String) call.arguments.get("uri"), role = (String) call.arguments.get("role");
                AutomationResources resources = new AutomationResources(this);
                resources.check(caller, uri, role);
                String name = resources.label(uri);
                confirmBinding(name, role, () -> submit(() -> {
                    fresh();
                    if (!admissionOpen()) return;
                    String reference = resources.bind(caller, call.capabilityId, uri, role);
                    Map<String, Object> body = AutomationCodec.envelope(call.requestId, "OK", "资源已绑定，仅供本次能力授权使用");
                    body.put("resource", Map.of("id", reference, "role", role, "name", name));
                    finishResult(body, null, true);
                }));
            } else if (AutomationProtocol.CALL.equals(call.method)) {
                Capability capability = findCapability();
                if (capability == null || capability.specification == null) { finishError("MODULE_NOT_INSTALLED", "该能力尚未接入"); return; }
                prepared = resolveRequest(capability);
                String scheme = prepared.input == null ? null : Uri.parse(prepared.input).getScheme();
                if (prepared.input != null && (scheme == null || !scheme.equals(scheme.toLowerCase(java.util.Locale.ROOT)))) {
                    finishError("INVALID_INPUT", "URI scheme 必须使用小写"); return;
                }
                if (!UriAccessPolicy.mayRead(this, caller.uriOwner(), prepared)) { finishError("URI_PERMISSION_DENIED", "调用方或简应用没有文件读取授权"); return; }
                if (!capability.available) { finishError("CAPABILITY_UNAVAILABLE", capability.unavailableReason); return; }
                String summary = capability.specification.description
                        + (prepared.input == null ? "" : "\n\n输入：" + visibleInput(prepared.input));
                if (prepared.resources != null) {
                    AutomationResources resources = new AutomationResources(this);
                    summary += "\n\n来源（" + prepared.resources.sources.size() + "项）：";
                    for (String uri : prepared.resources.sources) summary += "\n" + resources.label(uri);
                    if (prepared.resources.targetTree != null) summary += "\n目标目录：" + resources.label(prepared.resources.targetTree);
                    summary += "\n将新建输出，来源只读；失败或取消可能留下输出，原目录不自动清理。";
                }
                for (Map.Entry<String, String> entry : prepared.parameters.entrySet()) {
                    ParameterSpec parameter = capability.specification.parameters.get(entry.getKey());
                    summary += "\n" + entry.getKey() + "：" + (parameter.sensitive ? "已提供（敏感值不显示）" : display(entry.getValue(), 255));
                }
                if (access.fullAccess(caller, call.capabilityId)) dispatch();
                else confirmCall(capability.specification.title, summary);
            } else {
                prepared = Request.task(call.requestId, AutomationProtocol.STATUS.equals(call.method)
                        ? Protocol.STATUS : Protocol.CANCEL, call.capabilityId, call.taskId);
                dispatch();
            }
        });
    }

    private Capability findCapability() {
        Response result = CapabilityCenter.get(this).dispatchVerified(this, caller.taskOwner(), Request.get(call.requestId, call.capabilityId), true);
        return result.errorCode == ErrorCode.OK && !result.capabilities.isEmpty() ? result.capabilities.get(0) : null;
    }

    private boolean admissionOpen() {
        if (cn.jianapp.MultiAppLinks.enabled(this)) return true;
        finishError("LINK_DISABLED", "多应用联通已关闭，请在设置中开启"); return false;
    }

    private void finishAuthorization(AutomationAccess access) {
        Map<String, Object> result = AutomationCodec.envelope(call.requestId, "OK", "授权在有效期内复用，可在管理授权中撤销");
        result.put("expiresAt", access.expiresAt(caller, call.capabilityId));
        result.put("requiresConfirmation", !access.fullAccess(caller, call.capabilityId));
        finishResult(result, null, true);
    }

    private void listTools() throws Exception {
        fresh();
        Map<String, Object> response = AutomationCodec.envelope(call.requestId, "OK", "");
        List<Map<String, Object>> tools = new ArrayList<>(CapabilityCenter.get(this).describeToolsFromHostUi(this));
        if (!new AutomationAccess(this).sameSignature(caller)) {
            tools.removeIf(tool -> CapabilityTools.name(Protocol.DOWNLOAD_PUBLIC_ATTACHMENT).equals(tool.get("name")));
        }
        response.put("tools", tools);
        finishResult(response, null, true);
    }

    private void dispatch() throws Exception {
        fresh();
        if (isFinishing() || isDestroyed()) return;
        if (!Protocol.STATUS.equals(prepared.method) && !admissionOpen()) return;
        if (!new AutomationAccess(this).allows(caller, call.capabilityId)) { finishError("AUTHORIZATION_REQUIRED", "授权已到期或撤销"); return; }
        if (prepared.resources != null) prepared = resolveRequest(findCapability()); // Recheck all references at admission.
        if (Protocol.START.equals(prepared.method) && !UriAccessPolicy.mayRead(this, caller.uriOwner(), prepared)) {
            finishError("URI_PERMISSION_DENIED", "文件读取授权已失效"); return;
        }
        dispatching = true;
        Response result = prepared.resources == null ? CapabilityCenter.get(this).dispatchVerified(this, caller.taskOwner(), prepared, true)
                : CapabilityCenter.get(this).dispatchAutomationResources(this, caller, prepared);
        Runnable deliver = () -> {
            try {
                Response latest = CapabilityCenter.get(this).latest(result);
                Map<String, Object> body = AutomationCodec.response(latest);
                String output = latest.task == null ? null : latest.task.result.get("uri");
                if (output != null) {
                    output = AutomationOutputProvider.uri(latest.task.capabilityId, latest.task.taskId);
                    @SuppressWarnings("unchecked") Map<String, Object> task = (Map<String, Object>) body.get("task");
                    Map<String, String> files = new LinkedHashMap<>(latest.task.result);
                    files.put("uri", output); task.put("result", files);
                }
                finishResult(body, output, true);
            } catch (RuntimeException invalid) { finishError("INTERNAL_ERROR", "无法确认任务响应，请按原编号查询"); }
        };
        if (!CapabilityCenter.get(this).afterPreparation(this, result, () -> submit(deliver::run))) deliver.run();
    }

    private void fresh() throws Exception {
        if (!caller.same(AutomationCaller.verify(this))) throw new SecurityException();
    }
    private Request resolveRequest(Capability capability) {
        if (capability != null && capability.specification != null && capability.specification.resources != null) {
            AutomationResources resources = new AutomationResources(this);
            return ResourceTools.startRequest(capability, call.requestId, call.arguments,
                    (reference, role) -> resources.resolve(caller, call.capabilityId, reference, role));
        }
        return CapabilityTools.startRequest(capability, call.requestId, call.arguments);
    }
    private void confirmBinding(String name, String role, Runnable approved) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            LinearLayout page = page("绑定任务资源");
            addText(page, caller.label + "\n" + caller.packageName, 16);
            addText(page, (ResourceTools.TARGET.equals(role) ? "允许在此目录新建输出：" : "允许读取来源：") + name, 15);
            addText(page, "只供 " + call.capabilityId + " 使用。撤销或授权到期后编号失效，已运行任务仍由对应模块管理。", 14);
            addText(page, "简应用将保存系统文件授权以完成后台任务；自动化授权撤销后，其他模块已有的文件授权仍保留。", 14);
            addAction(page, "绑定此资源", () -> { busy("保存资源授权…"); approved.run(); });
            addAction(page, "取消", () -> finishError("DENIED", "用户取消资源绑定"));
        });
    }

    private void consent(String title, String detail, Runnable approved) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            LinearLayout page = page(title);
            addText(page, caller.label + "\n" + caller.packageName, 16);
            addText(page, detail, 15);
            addText(page, "有效期24小时，可在“设置 → AI 与自动化”撤销。", 14);
            if (offerFullAccess) {
                android.widget.CheckBox full = new android.widget.CheckBox(this);
                full.setText("完全访问：授权期内免逐次确认公开附件下载"); full.setTextColor(JianUi.TEXT);
                full.setMinHeight(JianUi.dp(this, 48)); full.setMinimumHeight(JianUi.dp(this, 48));
                full.setOnCheckedChangeListener((button, checked) -> selectedFullAccess = checked);
                JianUi.add(this, page, full, 12);
                addText(page, "仅允许同签名 SugarDot 使用这项能力；不授予文件、登录凭据或其他工具权限。默认仍每次确认。", 13);
            }
            addAction(page, "允许24小时", () -> { busy("保存授权…"); approved.run(); });
            addAction(page, "拒绝", () -> finishError("DENIED", "用户未授权"));
        });
    }

    private void confirmCall(String title, String detail) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            LinearLayout page = page(title);
            addText(page, caller.label + "\n" + caller.packageName, 16);
            addText(page, detail, 15);
            addAction(page, "执行本次操作", () -> {
                if (dispatching) return;
                dispatching = true; busy("正在提交任务…"); submit(this::dispatch);
            });
            addAction(page, "取消", () -> finishError("DENIED", "用户取消本次操作"));
        });
    }

    private LinearLayout page(String title) {
        LinearLayout page = JianUi.page(this, title, () -> onBackPressed());
        page.setFilterTouchesWhenObscured(true);
        return page;
    }
    private void addText(LinearLayout page, String value, int size) {
        TextView text = JianUi.text(this, value, size); text.setTextIsSelectable(true);
        JianUi.add(this, page, text, 12);
    }
    private void addAction(LinearLayout page, String label, Runnable action) {
        View button = JianUi.button(this, label, action); button.setFilterTouchesWhenObscured(true);
        JianUi.add(this, page, button, 16);
    }
    private void busy(String text) { addText(page("AI 与自动化"), text, 15); }

    private void submit(Work work) {
        try { AutomationAccess.WORKER.execute(() -> {
            if (delivered || isFinishing() || isDestroyed()) return;
            try { work.run(); }
            catch (SecurityException denied) { finishError("UNAUTHORIZED", "调用方身份无效或已变化"); }
            catch (IllegalArgumentException invalid) { finishError("INVALID_REQUEST", "参数不符合能力接口"); }
            catch (Exception failure) { finishError("INTERNAL_ERROR", "自动化入口暂不可用，请稍后重试"); }
        }); } catch (RejectedExecutionException full) { finishError("BUSY", "请求过多，请稍后重试"); }
    }

    private void finishError(String code, String message) {
        finishResult(AutomationCodec.envelope(call == null ? null : call.requestId, code, message), null, false);
    }

    private void finishResult(Map<String, Object> response, String uri, boolean checkIdentity) {
        runOnUiThread(() -> {
            if (delivered || isFinishing() || isDestroyed()) return;
            Map<String, Object> body = response;
            String grantUri = uri;
            if (checkIdentity) {
                try {
                    fresh();
                    String scope = AutomationProtocol.LIST.equals(call.method) ? AutomationProtocol.CATALOG_SCOPE : call.capabilityId;
                    if (!new AutomationAccess(this).allows(caller, scope)) throw new SecurityException();
                } catch (SecurityException | android.content.pm.PackageManager.NameNotFoundException failure) {
                    body = AutomationCodec.envelope(call.requestId, "UNAUTHORIZED", "响应授权已失效");
                    grantUri = null;
                } catch (Exception failure) {
                    body = AutomationCodec.envelope(call.requestId, "INTERNAL_ERROR", "无法确认响应授权状态");
                    grantUri = null;
                }
            }
            Intent result;
            try {
                result = AutomationCodec.result(body, grantUri);
            } catch (RuntimeException failure) {
                body = AutomationCodec.envelope(call == null ? null : call.requestId, "INTERNAL_ERROR", "无法封装自动化响应");
                result = AutomationCodec.result(body, null);
            }
            setResult(RESULT_OK, result);
            if (caller != null && call != null) {
                String code = String.valueOf(body.get("code"));
                String taskId = body.get("task") instanceof Map<?, ?> task && task.get("taskId") instanceof String id ? id : null;
                try { AutomationAccess.WORKER.execute(() -> new AutomationAccess(this).audit(caller,
                        call.capabilityId, call.method, code, taskId)); }
                catch (RejectedExecutionException full) { /* Response is already available to the caller. */ }
            }
            delivered = true; finish();
        });
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        int obscured = android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED;
        if (Build.VERSION.SDK_INT >= 29) obscured |= android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED;
        return (event.getFlags() & obscured) != 0 || super.dispatchTouchEvent(event);
    }
    @Override public void onBackPressed() {
        if (dispatching) return; // Do not release the caller's temporary grant during input staging.
        finishError("DENIED", "用户关闭了请求");
    }
    private static String visibleInput(String value) {
        Uri uri = Uri.parse(value);
        if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
            return display(uri.getScheme() + "://" + uri.getAuthority() + (uri.getPath() == null ? "" : uri.getPath()), 2048)
                    + (uri.getQuery() == null ? "" : "（含查询参数）");
        }
        return display(value, 2048);
    }
    private static String display(String value, int max) {
        String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]", "");
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }
    private interface Work { void run() throws Exception; }
}

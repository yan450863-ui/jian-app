package cn.jianapp.ecosystem;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import cn.jianapp.contract.CallerIdentity;
import cn.jianapp.contract.ErrorCode;
import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.Response;
import cn.jianapp.contract.TaskSnapshot;
import cn.jianapp.contract.TaskState;
import cn.jianapp.contract.android.IntentCodec;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Explicit, signature-protected, result-only Activity.
 *
 * The initial content staging response is delivered only when preparation finishes.
 * A small delayed UI is shown while the untrusted source provider is copied.
 */
public final class CapabilityGatewayActivity extends Activity {
    private static final ExecutorService REQUESTS = Executors.newFixedThreadPool(4);
    private static final int PAPER = cn.jianapp.JianV3.BACKGROUND;
    private static final int INK = cn.jianapp.JianV3.TEXT;
    private static final int MUTED_INK = cn.jianapp.JianV3.MUTED;

    private Handler uiHandler;
    private volatile CallerIdentity verifiedCaller;
    private volatile Request initialRequest;
    private volatile Response initialResponse;
    private volatile String taskId;
    private volatile String capabilityId;
    private volatile boolean waiting;
    private volatile boolean delivered;
    private volatile boolean cancelInFlight;
    private volatile boolean cancelAccepted;
    private volatile boolean handoffRejected;
    private boolean processing = true;
    private boolean pendingBack;

    private TextView stateText;
    private Button cancelButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiHandler = new Handler(Looper.getMainLooper());
        getWindow().getDecorView().setBackgroundColor(PAPER);
        // Keep this Activity alive until URI staging finishes; Android owns the incoming grant.
        REQUESTS.execute(this::processRequest);
    }

    private void processRequest() {
        Request request = null;
        CallerIdentity caller = null;
        Response response;
        try {
            caller = CallerVerifier.verify(this);
            request = IntentCodec.decodeRequest(getIntent());
            int version = Protocol.negotiate(request.protocolMin, request.protocolMax);
            if (version != 0 && Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(request.capabilityId)) {
                response = Response.error(version, request.requestId, ErrorCode.CAPABILITY_UNAVAILABLE, "请使用用户授权入口下载公开附件");
            } else if (version != 0 && Protocol.START.equals(request.method)
                    && !UriAccessPolicy.mayRead(this, caller, request)) {
                response = Response.error(version, request.requestId,
                        ErrorCode.URI_PERMISSION_DENIED, "调用方或宿主没有文件读取授权");
            } else {
                response = CapabilityCenter.get(this).dispatchVerified(this, caller, request);
                if (Protocol.LIST.equals(request.method)) {
                    java.util.List<cn.jianapp.contract.Capability> visible = new java.util.ArrayList<>(response.capabilities);
                    visible.removeIf(capability -> Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(capability.id));
                    response = new Response(response.protocolVersion, response.requestId, response.errorCode, response.message, visible, response.task);
                }
            }
        } catch (SecurityException | android.content.pm.PackageManager.NameNotFoundException denied) {
            response = Response.error(0, null, ErrorCode.UNAUTHORIZED, "调用未获授权");
        } catch (IntentCodec.ProtocolException invalid) {
            response = Response.error(0, null, invalid.errorCode, "请求格式无效");
        } catch (RuntimeException failure) {
            response = Response.error(request == null ? 0 : Protocol.negotiate(request.protocolMin, request.protocolMax),
                    request == null ? null : request.requestId, ErrorCode.INTERNAL_ERROR, "能力中心暂不可用");
        }

        final Request completedRequest = request;
        final Response completedResponse = response;
        final CallerIdentity completedCaller = caller;
        if (request != null && Protocol.START.equals(request.method)) {
            CapabilityCenter center = CapabilityCenter.get(this);
            if (center.afterPreparation(this, response, () -> {
                Response latest = center.latest(completedResponse);
                runOnUiThread(() -> deliver(completedRequest, latest));
            })) {
                runOnUiThread(() -> beginWaiting(completedCaller, completedRequest, completedResponse));
                return;
            }
        }
        runOnUiThread(() -> deliver(completedRequest, completedResponse));
    }

    private void beginWaiting(CallerIdentity caller, Request request, Response response) {
        if (delivered || isFinishing() || isDestroyed()) return;
        if (response == null || response.task == null || caller == null) {
            deliver(request, response);
            return;
        }
        verifiedCaller = caller;
        initialRequest = request;
        initialResponse = response;
        taskId = response.task.taskId;
        capabilityId = response.task.capabilityId;
        waiting = true;
        processing = false;
        uiHandler.postDelayed(this::showWaitingUi, 250);
        if (pendingBack) requestCancel();
    }

    private void showWaitingUi() {
        if (!waiting || delivered || isFinishing() || isDestroyed()) return;

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(28), dp(44), dp(28), dp(36));
        column.setBackgroundColor(PAPER);

        TextView title = new TextView(this);
        title.setText("正在准备文件");
        title.setTextSize(22);
        title.setTextColor(INK);
        title.setGravity(Gravity.CENTER);
        column.addView(title, matchWrap());

        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        progress.getIndeterminateDrawable().setColorFilter(INK, PorterDuff.Mode.SRC_IN);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                dp(42), dp(42));
        progressParams.topMargin = dp(28);
        progressParams.bottomMargin = dp(20);
        column.addView(progress, progressParams);

        stateText = new TextView(this);
        stateText.setText(waitingText());
        stateText.setTextSize(15);
        stateText.setTextColor(MUTED_INK);
        stateText.setGravity(Gravity.CENTER);
        column.addView(stateText, matchWrap());

        cancelButton = new Button(this);
        cancelButton.setText("取消");
        cancelButton.setOnClickListener(v -> requestCancel());
        cancelButton.setEnabled(!cancelAccepted && !handoffRejected && !cancelInFlight);
        column.addView(cancelButton, matchWrap());

        setContentView(column);
    }

    private void requestCancel() {
        if (!waiting || cancelInFlight || cancelAccepted || handoffRejected) return;
        if (verifiedCaller == null || initialRequest == null
                || taskId == null || capabilityId == null) return;
        cancelInFlight = true;
        if (cancelButton != null) cancelButton.setEnabled(false);

        REQUESTS.execute(() -> {
            try {
                CallerIdentity caller = CallerVerifier.verify(this);
                if (!verifiedCaller.equals(caller)) {
                    postCancelState("调用方身份已变化，等待最终结果", false);
                    return;
                }
                Request cancelRequest = Request.task("gateway-cancel-" + UUID.randomUUID(),
                        Protocol.CANCEL, capabilityId, taskId);
                Response response = CapabilityCenter.get(this)
                        .dispatchVerified(this, caller, cancelRequest);
                runOnUiThread(() -> handleCancelResponse(response));
            } catch (Exception failure) {
                postCancelState("暂时无法确认取消，请稍候", true);
            }
        });
    }

    private void handleCancelResponse(Response response) {
        if (isFinishing() || isDestroyed() || delivered) return;
        cancelInFlight = false;
        TaskSnapshot task = response == null ? null : response.task;
        if (task != null && (task.state == TaskState.CANCELLED || task.state == TaskState.FAILED)) {
            cancelAccepted = true;
            if (cancelButton != null) cancelButton.setEnabled(false);
            if (stateText != null) stateText.setText("正在结束读取…");
            return;
        }
        if (response != null && response.errorCode == ErrorCode.CANCEL_NOT_SUPPORTED) {
            handoffRejected = true;
            if (cancelButton != null) cancelButton.setEnabled(false);
            if (stateText != null) stateText.setText("文件已交接，正在启动任务，请稍候");
            return;
        }
        if (cancelButton != null) cancelButton.setEnabled(true);
        if (stateText != null) {
            stateText.setText(response == null
                    ? "取消状态未返回，请稍候重试"
                    : "取消未确认：" + response.errorCode);
        }
    }

    private void postCancelState(String text, boolean retry) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || delivered) return;
            cancelInFlight = false;
            if (cancelButton != null) cancelButton.setEnabled(retry);
            if (stateText != null) stateText.setText(text);
        });
    }

    private String waitingText() {
        if (cancelAccepted) return "正在结束读取…";
        if (handoffRejected) return "文件已交接，正在启动任务，请稍候";
        if (cancelInFlight) return "正在取消，请稍候";
        return "正在安全读取文件，请稍候";
    }

    private void deliver(Request request, Response response) {
        if (isFinishing() || isDestroyed()) return;
        delivered = true;
        processing = false;
        waiting = false;
        if (uiHandler != null) uiHandler.removeCallbacksAndMessages(null);
        try {
            Intent result = IntentCodec.encodeResponse(response);
            // Result grants are owned by the caller Activity lifecycle.
            setResult(RESULT_OK, result);
        } catch (RuntimeException invalidBackendOutput) {
            setResult(RESULT_OK, IntentCodec.encodeResponse(Response.error(1,
                    request == null ? null : request.requestId, ErrorCode.INTERNAL_ERROR,
                    "模块响应无效")));
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        if (processing && !delivered) {
            pendingBack = true;
            return;
        }
        if (waiting) {
            requestCancel();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        waiting = false;
        if (uiHandler != null) uiHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

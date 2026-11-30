package cn.jianapp.contract.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Process;

import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.Response;

/**
 * Client-side preflight and result handling for the same-signature gateway.
 *
 * The caller must declare the signature permission and a package query for the host.
 * Calling this class does not grant permission or change Android's package visibility.
 */
public final class CapabilityClient {
    public enum Reason {
        HOST_NOT_INSTALLED,
        HOST_ACTIVITY_MISSING,
        SIGNATURE_MISMATCH,
        PERMISSION_DENIED,
        INVALID_REQUEST,
        INVALID_RESPONSE,
        LAUNCH_FAILED
    }

    public static final class ClientException extends Exception {
        public final Reason reason;

        public ClientException(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        public ClientException(Reason reason, String message, Throwable cause) {
            super(message, cause);
            this.reason = reason;
        }
    }

    private final Context context;

    public CapabilityClient(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required");
        this.context = context.getApplicationContext() == null
                ? context : context.getApplicationContext();
    }

    /** Preflight package, activity, same-signature and self-permission checks. */
    public void verifyHost() throws ClientException {
        PackageManager manager = context.getPackageManager();
        try {
            manager.getPackageInfo(Protocol.HOST_PACKAGE, 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new ClientException(Reason.HOST_NOT_INSTALLED, "简应用未安装", e);
        }
        try {
            ActivityInfo info = manager.getActivityInfo(
                    new ComponentName(Protocol.HOST_PACKAGE, Protocol.GATEWAY_ACTIVITY), 0);
            if (!info.exported || !info.enabled
                    || info.applicationInfo == null || !info.applicationInfo.enabled
                    || !Protocol.PERMISSION.equals(info.permission)) {
                throw new ClientException(Reason.HOST_ACTIVITY_MISSING,
                        "简应用能力入口未启用或权限声明不匹配");
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new ClientException(Reason.HOST_ACTIVITY_MISSING,
                    "简应用版本不提供能力入口", e);
        }
        if (manager.checkSignatures(Protocol.HOST_PACKAGE, context.getPackageName())
                != PackageManager.SIGNATURE_MATCH) {
            throw new ClientException(Reason.SIGNATURE_MISMATCH,
                    "调用方与简应用签名不一致");
        }
        if (context.checkPermission(Protocol.PERMISSION, Process.myPid(), Process.myUid())
                != PackageManager.PERMISSION_GRANTED) {
            throw new ClientException(Reason.PERMISSION_DENIED,
                    "调用方未获得简应用能力权限");
        }
    }

    /**
     * Starts a gateway request. Use an Activity (not an Application context) and keep
     * the request/requestCode until the Activity result arrives.
     */
    public void launch(Activity activity, Request request, int requestCode)
            throws ClientException {
        if (activity == null) {
            throw new ClientException(Reason.INVALID_REQUEST, "必须由 Activity 发起请求");
        }
        if (requestCode < 0 || requestCode > 0xffff) {
            throw new ClientException(Reason.INVALID_REQUEST, "requestCode 超出范围");
        }
        verifyHost();
        Intent intent;
        try {
            intent = IntentCodec.encodeRequest(request);
        } catch (RuntimeException e) {
            throw new ClientException(Reason.INVALID_REQUEST, "请求格式无效", e);
        }
        try {
            activity.startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException e) {
            throw new ClientException(Reason.HOST_ACTIVITY_MISSING,
                    "简应用能力入口不可用", e);
        } catch (SecurityException e) {
            throw new ClientException(Reason.PERMISSION_DENIED,
                    "系统拒绝调用简应用能力入口", e);
        }
    }

    /** Decodes a result and verifies request/response correlation. */
    public Response decodeResult(Intent resultIntent, Request request) throws ClientException {
        if (request == null) {
            throw new ClientException(Reason.INVALID_REQUEST, "缺少原始请求");
        }
        try {
            Response response = IntentCodec.decodeResponse(resultIntent);
            if (request.requestId == null
                    || !request.requestId.equals(response.requestId)) {
                throw new ClientException(Reason.INVALID_RESPONSE,
                        "响应 requestId 与请求不一致");
            }
            return response;
        } catch (IntentCodec.ProtocolException e) {
            throw new ClientException(Reason.INVALID_RESPONSE, "简应用返回了无效响应", e);
        }
    }

    /** Convenience helper for callers that want to inspect the explicit Intent first. */
    public Intent buildIntent(Request request) throws ClientException {
        try {
            return IntentCodec.encodeRequest(request);
        } catch (RuntimeException e) {
            throw new ClientException(Reason.INVALID_REQUEST, "请求格式无效", e);
        }
    }
}

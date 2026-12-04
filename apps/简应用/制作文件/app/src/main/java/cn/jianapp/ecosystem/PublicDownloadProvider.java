// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.AutomationCodec;
import java.util.Map;
import java.util.concurrent.*;

/** Only the trusted, user-facing SugarDot client may delegate a confirmed public attachment. */
public final class PublicDownloadProvider extends ContentProvider {
    static final String DOT = "io.github.jackwener.dsh.linux.standalone";

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (!cn.jianapp.BuildConfig.ECOSYSTEM_INTEGRATION)
            return reply(null, "CAPABILITY_UNAVAILABLE", "此版本未启用生态后台下载");
        Context context = getContext();
        final int uid = Binder.getCallingUid();
        try {
            if (!DOT.equals(getCallingPackage())
                    || context.checkCallingPermission(Protocol.PERMISSION) != PackageManager.PERMISSION_GRANTED
                    || context.getPackageManager().checkSignatures(android.os.Process.myUid(), uid) != PackageManager.SIGNATURE_MATCH)
                throw new SecurityException();
        } catch (SecurityException denied) { throw new SecurityException("Caller cannot delegate public downloads"); }
        AutomationCodec.Call call;
        try {
            if (!AutomationProtocol.ENQUEUE_CONFIRMED_DOWNLOAD.equals(method) || extras != null || arg == null || arg.length() > 32768)
                throw new IllegalArgumentException();
            call = AutomationCodec.parseCall(arg);
            if (!AutomationProtocol.CALL.equals(call.method) || !Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(call.capabilityId))
                return reply(call.requestId, "INVALID_REQUEST", "只接受经过确认的公开附件请求");
        } catch (IllegalArgumentException invalid) { return reply(null, "INVALID_REQUEST", "公开附件请求格式无效"); }

        FutureTask<Bundle> work = new FutureTask<>(() -> submit(context, uid, call));
        try {
            AutomationAccess.WORKER.execute(work);
            return work.get(5, TimeUnit.SECONDS);
        } catch (RejectedExecutionException | TimeoutException busy) {
            work.cancel(false);
            return reply(call.requestId, "BUSY", "暂不能确认受理，请用原编号核对");
        } catch (InterruptedException interrupted) {
            work.cancel(false); Thread.currentThread().interrupt();
            return reply(call.requestId, "INTERRUPTED", "查询中断，请用原编号核对");
        } catch (ExecutionException failure) {
            return reply(call.requestId, "INTERNAL_ERROR", "暂不能确认受理，请用原编号核对");
        }
    }

    private Bundle submit(Context context, int uid, AutomationCodec.Call call) throws Exception {
        AutomationCaller caller = AutomationCaller.installed(context, DOT);
        AutomationAccess access = new AutomationAccess(context);
        if (uid != caller.uid || !access.sameSignature(caller)
                || context.getPackageManager().checkPermission(Protocol.PERMISSION, DOT) != PackageManager.PERMISSION_GRANTED)
            return reply(call.requestId, "UNAUTHORIZED", "调用方身份无效");
        if (!cn.jianapp.MultiAppLinks.enabled(context))
            return reply(call.requestId, "LINK_DISABLED", "多应用联通已关闭");
        if (!access.allows(caller, call.capabilityId))
            return reply(call.requestId, "AUTHORIZATION_REQUIRED", "请先在简应用授权公开附件下载");
        Response result = CapabilityCenter.get(context).enqueueConfirmedDownload(caller, call.requestId, call.arguments);
        Map<String, Object> body = AutomationCodec.response(result);
        // The provider has no result Intent URI grants; completed replays use tasks.get.
        if (result.task != null && result.task.result.containsKey("uri")) {
            @SuppressWarnings("unchecked") Map<String, Object> task = (Map<String, Object>) body.get("task");
            task.remove("result");
        }
        access.audit(caller, call.capabilityId, AutomationProtocol.ENQUEUE_CONFIRMED_DOWNLOAD,
                result.errorCode.name(), result.task == null ? null : result.task.taskId);
        return bundle(body);
    }

    private static Bundle reply(String id, String code, String message) { return bundle(AutomationCodec.envelope(id, code, message)); }
    private static Bundle bundle(Map<String, Object> body) {
        Bundle reply = new Bundle(); reply.putString(AutomationProtocol.RESPONSE_JSON, AutomationCodec.json(body)); return reply;
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) { throw new SecurityException(); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException(); }
}

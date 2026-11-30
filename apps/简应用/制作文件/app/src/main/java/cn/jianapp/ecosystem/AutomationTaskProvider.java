// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.AutomationCodec;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.*;

/** Narrow exported read endpoint. No caller-supplied identity, dispatch, cancellation or authorization. */
public final class AutomationTaskProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        AutomationCodec.Call call;
        try {
            if (!AutomationProtocol.STATUS.equals(method) || extras != null || arg == null || arg.length() > 2048)
                throw new IllegalArgumentException();
            call = AutomationCodec.parseCall(arg);
            if (!AutomationProtocol.STATUS.equals(call.method)) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) { return reply(AutomationCodec.envelope(null, "INVALID_REQUEST", "仅接受任务状态查询")); }
        final int uid = Binder.getCallingUid();
        final String callerPackage;
        try { callerPackage = getCallingPackage(); if (callerPackage == null) throw new SecurityException(); }
        catch (SecurityException denied) { return reply(AutomationCodec.envelope(call.requestId, "UNAUTHORIZED", "调用方身份无效")); }
        FutureTask<Bundle> query = new FutureTask<>(() -> snapshot(callerPackage, uid, call));
        try {
            AutomationAccess.WORKER.execute(query);
            return query.get(5, TimeUnit.SECONDS);
        } catch (RejectedExecutionException | TimeoutException busy) {
            query.cancel(false);
            return reply(AutomationCodec.envelope(call.requestId, "BUSY", "状态暂不可用，请稍后重试"));
        } catch (InterruptedException interrupted) {
            query.cancel(false); Thread.currentThread().interrupt();
            return reply(AutomationCodec.envelope(call.requestId, "INTERRUPTED", "查询已中断"));
        } catch (ExecutionException unavailable) {
            return reply(AutomationCodec.envelope(call.requestId, "INTERNAL_ERROR", "无法读取任务状态"));
        }
    }

    private Bundle snapshot(String name, int uid, AutomationCodec.Call call) {
        try {
            AutomationCaller caller = AutomationCaller.installed(getContext(), name);
            if (caller.uid != uid) throw new SecurityException();
            AutomationAccess access = new AutomationAccess(getContext());
            if (!access.allows(caller, call.capabilityId))
                return reply(AutomationCodec.envelope(call.requestId, "AUTHORIZATION_REQUIRED", "授权已到期或撤销"));
            Response snapshot = CapabilityCenter.get(getContext()).automationSnapshot(caller.taskOwner(),
                    Request.task(call.requestId, Protocol.STATUS, call.capabilityId, call.taskId));
            Map<String, Object> body = AutomationCodec.response(snapshot);
            // State is the center's last durable update, not a synchronous query of every engine.
            body.put("statusSource", "persisted");
            if (!caller.same(AutomationCaller.installed(getContext(), name)) || !access.allows(caller, call.capabilityId))
                throw new SecurityException();
            if (snapshot.task != null && snapshot.task.result.containsKey("uri")) {
                if (snapshot.task.state != TaskState.COMPLETED) throw new IllegalStateException();
                String output = AutomationOutputProvider.uri(call.capabilityId, call.taskId);
                @SuppressWarnings("unchecked") Map<String, Object> task = (Map<String, Object>) body.get("task");
                Map<String, String> files = new LinkedHashMap<>(snapshot.task.result);files.put("uri", output);task.put("result", files);
                getContext().grantUriPermission(caller.packageName, Uri.parse(output), Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            return reply(body);
        } catch (SecurityException denied) {
            return reply(AutomationCodec.envelope(call.requestId, "UNAUTHORIZED", "调用方身份或授权已变化"));
        } catch (Exception unavailable) {
            return reply(AutomationCodec.envelope(call.requestId, "INTERNAL_ERROR", "无法读取任务状态"));
        }
    }
    private static Bundle reply(Map<String, Object> response) { Bundle reply = new Bundle();reply.putString(AutomationProtocol.RESPONSE_JSON, AutomationCodec.json(response));return reply; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) { throw new SecurityException("Use tasks.get"); }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("Read only"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException("Read only"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException("Read only"); }
}

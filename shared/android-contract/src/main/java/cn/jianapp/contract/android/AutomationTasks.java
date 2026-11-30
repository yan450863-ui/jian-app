// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import cn.jianapp.contract.AutomationProtocol;
import cn.jianapp.contract.Protocol;
import java.util.Map;

/** Worker-only status snapshot. Never launches an Activity or falls back to a UI implicitly. */
public final class AutomationTasks {
    private AutomationTasks() {}
    public static Map<String, Object> get(Context context, String requestId, String capabilityId,
                                          String taskId, byte[] trustedHostCertificate) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Task polling needs a worker");
        String request = AutomationCodec.request(requestId, AutomationProtocol.STATUS, capabilityId, taskId, null)
                .getStringExtra(AutomationProtocol.REQUEST_JSON);
        AutomationClient.verifyHost(context, trustedHostCertificate);
        ProviderInfo endpoint = context.getPackageManager().resolveContentProvider(AutomationProtocol.TASK_AUTHORITY, 0);
        if (endpoint == null || !Protocol.HOST_PACKAGE.equals(endpoint.packageName)
                || !AutomationProtocol.TASK_PROVIDER.equals(endpoint.name) || !endpoint.exported || !endpoint.enabled
                || endpoint.applicationInfo == null || !endpoint.applicationInfo.enabled)
            throw new SecurityException("Host status endpoint unavailable; update the host");
        Bundle reply = context.getContentResolver().call(Uri.parse("content://" + AutomationProtocol.TASK_AUTHORITY),
                AutomationProtocol.STATUS, request, null);
        if (reply == null || reply.size() != 1 || !(reply.get(AutomationProtocol.RESPONSE_JSON) instanceof String))
            throw new IllegalArgumentException("Invalid task response");
        Map<String, Object> result = AutomationCodec.parseObject(reply.getString(AutomationProtocol.RESPONSE_JSON), AutomationProtocol.MAX_RESPONSE_CHARS);
        AutomationClient.validateEnvelope(result, requestId);
        if (result.get("task") instanceof Map<?, ?> task) {
            if (!taskId.equals(task.get("taskId")) || !capabilityId.equals(task.get("capabilityId")))
                throw new IllegalArgumentException("Task correlation mismatch");
            if (task.get("result") instanceof Map<?, ?> files && files.get("uri") instanceof String value) {
                Uri expected = Uri.parse("content://" + Protocol.HOST_PACKAGE + ".automation.outputs")
                        .buildUpon().appendPath(capabilityId).appendPath(taskId).build();
                if (!"COMPLETED".equals(task.get("state")) || !expected.toString().equals(value))
                    throw new IllegalArgumentException("Invalid task output");
            }
        }
        return result;
    }
}

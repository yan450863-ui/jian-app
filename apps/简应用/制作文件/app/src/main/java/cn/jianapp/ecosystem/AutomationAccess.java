// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.Context;
import android.content.SharedPreferences;
import cn.jianapp.contract.AutomationGrant;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Private consent store. All dispatch admission and revocation use the same bounded worker. */
final class AutomationAccess {
    static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), runnable -> new Thread(runnable, "automation-admission"),
            new ThreadPoolExecutor.AbortPolicy());
    private final SharedPreferences preferences;
    private final Context context;
    AutomationAccess(Context context) { this.context = context.getApplicationContext(); preferences = context.getSharedPreferences("automation-grants-v1", Context.MODE_PRIVATE); }

    List<AutomationGrant> list() {
        try {
            String raw = preferences.getString("grants", "[]");
            if (raw == null || raw.length() > 65536) throw new IllegalStateException();
            JSONArray array = new JSONArray(raw);
            if (array.length() > 128) throw new IllegalStateException();
            List<AutomationGrant> result = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                result.add(new AutomationGrant(item.getString("package"), item.getInt("uid"), item.getString("fingerprint"),
                        item.getString("scope"), item.getLong("issuedAt"), item.getLong("expiresAt")));
            }
            return result;
        } catch (Exception malformed) { throw new IllegalStateException("授权记录无法读取，请清除自动化授权后重试"); }
    }

    boolean allows(AutomationCaller caller, String scope) {
        if (cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(scope) && !sameSignature(caller)) return false;
        long now = System.currentTimeMillis();
        for (AutomationGrant grant : list()) {
            if (grant.permits(caller.packageName, caller.uid, caller.fingerprint, scope, now)) return true;
        }
        return false;
    }

    void grant(AutomationCaller caller, String scope) {
        grant(caller, scope, false);
    }
    void grant(AutomationCaller caller, String scope, boolean fullAccess) {
        if (cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(scope) && !sameSignature(caller)) throw new SecurityException();
        long now = System.currentTimeMillis();
        List<AutomationGrant> grants = list();
        grants.removeIf(item -> item.expiresAt <= now || (item.packageName.equals(caller.packageName) && item.capabilityId.equals(scope)));
        if (grants.size() >= 128) throw new IllegalStateException("授权数量已达上限，请先撤销不再使用的授权");
        grants.add(new AutomationGrant(caller.packageName, caller.uid, caller.fingerprint, scope, now,
                now + AutomationGrant.MAX_DURATION_MS));
        save(grants, epochKey(caller, scope));
        String consentEpoch = preferences.getString(epochKey(caller, scope), "");
        if (!preferences.edit().putString("full:" + caller.packageName + ":" + scope, fullAccess ? consentEpoch : "").commit())
            throw new IllegalStateException("授权模式未保存");
        new AutomationResources(context).forget(caller.packageName, scope);
    }

    long expiresAt(AutomationCaller caller, String scope) {
        if (cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(scope) && !sameSignature(caller)) return 0;
        long now = System.currentTimeMillis();
        for (AutomationGrant grant : list()) if (grant.permits(caller.packageName, caller.uid, caller.fingerprint, scope, now)) return grant.expiresAt;
        return 0;
    }

    boolean fullAccess(AutomationCaller caller, String scope) {
        return cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(scope)
                && PublicDownloadProvider.DOT.equals(caller.packageName) && sameSignature(caller) && allows(caller, scope)
                && !preferences.getString("epoch:" + caller.packageName + ":" + scope, "").isEmpty()
                && preferences.getString("epoch:" + caller.packageName + ":" + scope, "").equals(
                        preferences.getString("full:" + caller.packageName + ":" + scope, ""));
    }

    void setFullAccess(AutomationGrant grant, boolean enabled) {
        try {
            AutomationCaller caller = AutomationCaller.installed(context, grant.packageName);
            if (!cn.jianapp.contract.Protocol.DOWNLOAD_PUBLIC_ATTACHMENT.equals(grant.capabilityId)
                    || !PublicDownloadProvider.DOT.equals(caller.packageName) || !sameSignature(caller)
                    || !grant.permits(caller.packageName, caller.uid, caller.fingerprint, grant.capabilityId, System.currentTimeMillis())
                    || expiresAt(caller, grant.capabilityId) != grant.expiresAt) throw new SecurityException();
            String epoch = epoch(caller, grant.capabilityId);
            if (!preferences.edit().putString("full:" + caller.packageName + ":" + grant.capabilityId, enabled ? epoch : "").commit())
                throw new IllegalStateException();
        } catch (Exception failure) { throw new IllegalStateException("授权或应用身份已改变，请重新检查。", failure); }
    }

    boolean sameSignature(AutomationCaller caller) {
        return context.getPackageManager().checkSignatures(android.os.Process.myUid(), caller.uid)
                == android.content.pm.PackageManager.SIGNATURE_MATCH;
    }

    void revoke(AutomationGrant grant) {
        List<AutomationGrant> grants = list();
        grants.removeIf(item -> item.packageName.equals(grant.packageName) && item.capabilityId.equals(grant.capabilityId)
                && item.signerDigest.equals(grant.signerDigest));
        save(grants);
        preferences.edit().remove("full:" + grant.packageName + ":" + grant.capabilityId).commit();
        new AutomationResources(context).forget(grant.packageName, grant.capabilityId);
    }

    void clear() {
        SharedPreferences.Editor editor = preferences.edit().putString("grants", "[]");
        for (String key : preferences.getAll().keySet()) if (key.startsWith("epoch:") || key.startsWith("full:")) editor.remove(key);
        if (!editor.commit()) throw new IllegalStateException("授权撤销未保存");
        new AutomationResources(context).clearReferences();
    }

    /** Bounded non-sensitive audit, independent of execution/idempotency state. */
    void audit(AutomationCaller caller, String scope, String method, String code, String taskId) {
        try {
            String raw = preferences.getString("audit", "[]");
            JSONArray previous = new JSONArray(raw != null && raw.length() <= 65536 ? raw : "[]");
            JSONArray next = new JSONArray();
            next.put(new JSONObject().put("time", System.currentTimeMillis()).put("package", caller.packageName)
                    .put("scope", scope == null ? "tools.catalog" : scope).put("method", method).put("code", code)
                    .put("task", taskId == null ? "" : taskId));
            for (int i = 0; i < Math.min(previous.length(), 99); i++) next.put(previous.getJSONObject(i));
            if (!preferences.edit().putString("audit", next.toString()).commit()) {
                preferences.edit().putBoolean("auditIncomplete", true).apply();
            }
        } catch (Exception failure) { preferences.edit().putBoolean("auditIncomplete", true).apply(); }
    }

    List<String> recentCalls() {
        List<String> result = new ArrayList<>();
        try {
            if (preferences.getBoolean("auditIncomplete", false)) result.add("部分调用记录未能保存，任务状态请以所属模块为准。");
            String raw = preferences.getString("audit", "[]");
            if (raw == null || raw.length() > 65536) throw new IllegalStateException();
            JSONArray array = new JSONArray(raw);
            java.text.DateFormat format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT);
            for (int i = 0; i < Math.min(array.length(), 20); i++) {
                JSONObject item = array.getJSONObject(i);
                String task = item.optString("task");
                result.add(format.format(new java.util.Date(item.getLong("time"))) + " · " + item.getString("package")
                        + "\n" + item.getString("scope") + " · " + item.getString("method") + " · " + item.getString("code")
                        + (task.isEmpty() ? "" : "\n任务 " + task));
            }
        } catch (Exception invalid) { result.add("调用记录无法读取。"); }
        return result;
    }

    private void save(List<AutomationGrant> grants) {
        save(grants, null);
    }
    String epoch(AutomationCaller caller, String scope) {
        if (!allows(caller, scope)) throw new SecurityException("Authorization expired");
        String epoch = preferences.getString(epochKey(caller, scope), null);
        if (epoch == null) throw new SecurityException("Please renew capability consent before binding resources");
        return epoch;
    }
    private static String epochKey(AutomationCaller caller, String scope) { return "epoch:" + caller.packageName + ":" + scope; }
    private void save(List<AutomationGrant> grants, String rotateEpoch) {
        try {
            JSONArray array = new JSONArray();
            for (AutomationGrant grant : grants) array.put(new JSONObject().put("package", grant.packageName)
                    .put("uid", grant.uid).put("fingerprint", grant.signerDigest).put("scope", grant.capabilityId)
                    .put("issuedAt", grant.issuedAt).put("expiresAt", grant.expiresAt));
            String encoded = array.toString();
            SharedPreferences.Editor editor = preferences.edit().putString("grants", encoded);
            java.util.Set<String> epochs = new java.util.HashSet<>();
            for (AutomationGrant grant : grants) epochs.add("epoch:" + grant.packageName + ":" + grant.capabilityId);
            for (String key : preferences.getAll().keySet()) if (key.startsWith("epoch:") && !epochs.contains(key)) editor.remove(key);
            if (rotateEpoch != null) editor.putString(rotateEpoch, java.util.UUID.randomUUID().toString());
            if (encoded.length() > 65536 || !editor.commit()) throw new IllegalStateException();
        } catch (Exception failure) { throw new IllegalStateException("授权记录未保存"); }
    }
}

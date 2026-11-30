// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import cn.jianapp.contract.ResourceSet;
import cn.jianapp.contract.ResourceTools;
import java.util.*;
import org.json.*;

/** Private owner/scope bound references. Never accepts a caller's claimed identity or grants all sources WRITE. */
final class AutomationResources {
    private final Context context;
    private final SharedPreferences preferences;
    AutomationResources(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("automation-resources-v1", Context.MODE_PRIVATE);
    }
    static int access(String role) {
        if (ResourceTools.SOURCE.equals(role)) return Intent.FLAG_GRANT_READ_URI_PERMISSION;
        if (ResourceTools.TARGET.equals(role)) return Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        throw new IllegalArgumentException("Invalid resource role");
    }
    void check(AutomationCaller caller, String uri, String role) {
        new ResourceSet(Collections.singletonList(uri), null, null);
        Uri parsed = Uri.parse(uri); int flags = access(role);
        if (ResourceTools.TARGET.equals(role) && !DocumentsContract.isTreeUri(parsed)) throw new IllegalArgumentException("Target must be a document tree");
        if (!UriAccessPolicy.hasAccess(context, parsed, caller.uid, flags)
                || !UriAccessPolicy.hasAccess(context, parsed, Process.myUid(), flags))
            throw new SecurityException("Caller and host both need URI access");
    }
    String label(String uri) {
        Uri parsed = document(Uri.parse(uri));
        try (Cursor c = context.getContentResolver().query(parsed, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String text = c.getString(0);
                if (text != null) { text = text.replaceAll("[\\p{Cc}\\p{Cf}]", ""); return text.length() <= 200 ? text : text.substring(0, 200); }
            }
        }
        return "所选文件或目录";
    }
    String bind(AutomationCaller caller, String scope, String uri, String role) throws Exception {
        check(caller, uri, role);
        String epoch = new AutomationAccess(context).epoch(caller, scope);
        List<JSONObject> entries = read(); long now = System.currentTimeMillis();
        entries.removeIf(item -> item.optLong("expires") <= now);
        String id = UUID.randomUUID().toString();
        for (JSONObject item : entries) {
            if (owned(item, caller, scope, epoch) && uri.equals(item.getString("uri")) && role.equals(item.getString("role"))) {
                context.getContentResolver().takePersistableUriPermission(Uri.parse(uri), access(role));
                return item.getString("id");
            }
        }
        if (entries.size() >= 512) throw new IllegalStateException("Resource reference limit reached");
        // Only after explicit user consent. Android rejects a temporary-only/nonpersistable transfer.
        context.getContentResolver().takePersistableUriPermission(Uri.parse(uri), access(role));
        entries.add(new JSONObject().put("id", id).put("owner", caller.taskOwner().packageName).put("uid", caller.uid)
                .put("scope", scope).put("epoch", epoch).put("uri", uri).put("role", role).put("expires", now + 24L * 60 * 60 * 1000));
        JSONArray array = new JSONArray(); for (JSONObject item : entries) array.put(item);
        String raw = array.toString();
        if (raw.length() > 1024 * 1024 || !preferences.edit().putString("references", raw).commit()) throw new IllegalStateException("Resource reference not saved");
        return id;
    }
    String resolve(AutomationCaller caller, String scope, String reference, String role) {
        try {
            if (!ResourceTools.validReference(reference)) throw new SecurityException();
            String epoch = new AutomationAccess(context).epoch(caller, scope);
            for (JSONObject item : read()) if (reference.equals(item.getString("id"))) {
                if (!owned(item, caller, scope, epoch) || !role.equals(item.getString("role")) || item.getLong("expires") <= System.currentTimeMillis()) throw new SecurityException();
                String uri = item.getString("uri"); check(caller, uri, role);
                if (!persisted(Uri.parse(uri), role)) throw new SecurityException("Persistent resource grant was revoked");
                return uri;
            }
            throw new SecurityException();
        } catch (SecurityException denied) { throw denied; }
        catch (Exception invalid) { throw new SecurityException("Resource reference unavailable"); }
    }
    private boolean persisted(Uri uri, String role) {
        for (android.content.UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
            if (uri.equals(permission.getUri()) && permission.isReadPermission()
                    && (!ResourceTools.TARGET.equals(role) || permission.isWritePermission())) return true;
        }
        return false;
    }
    void forget(String packageName, String scope) {
        try {
            List<JSONObject> entries = read();
            entries.removeIf(item -> item.optString("owner").startsWith("automation:" + packageName + ":") && scope.equals(item.optString("scope")));
            JSONArray array = new JSONArray(); for (JSONObject item : entries) array.put(item);
            if (!preferences.edit().putString("references", array.toString()).commit()) throw new IllegalStateException();
        } catch (Exception failure) { throw new IllegalStateException("Resource references could not be removed"); }
    }
    void clearReferences() {
        if (!preferences.edit().putString("references", "[]").commit()) throw new IllegalStateException("Resource references could not be cleared");
    }
    private static boolean owned(JSONObject item, AutomationCaller caller, String scope, String epoch) throws JSONException {
        return caller.taskOwner().packageName.equals(item.getString("owner")) && caller.uid == item.getInt("uid")
                && scope.equals(item.getString("scope")) && epoch.equals(item.getString("epoch"));
    }
    private List<JSONObject> read() throws JSONException {
        String raw = preferences.getString("references", "[]");
        if (raw == null || raw.length() > 1024 * 1024) throw new SecurityException("Resource store invalid");
        JSONArray values = new JSONArray(raw); if (values.length() > 512) throw new SecurityException("Resource store invalid");
        List<JSONObject> entries = new ArrayList<>(); for (int i = 0; i < values.length(); i++) entries.add(values.getJSONObject(i));
        return entries;
    }
    private static Uri document(Uri uri) {
        if (!DocumentsContract.isTreeUri(uri)) return uri;
        try { DocumentsContract.getDocumentId(uri); return uri; }
        catch (IllegalArgumentException treeRoot) { return DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)); }
    }
}

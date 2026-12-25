package cn.jianapp;

import android.app.PendingIntent;
import android.app.ActivityOptions;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Verified SugarDot boundary for legacy web modules and schema-3 packages. */
public final class PersonalModuleProvider extends ContentProvider {
    private static final String SUGARDOT = "io.github.jackwener.dsh.linux.standalone";
    private static final String PERMISSION = "cn.jianapp.permission.USE_CAPABILITIES";
    private static final int SCHEMA = PersonalModule.SCHEMA;

    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Context context = getContext();
        if (context == null) throw new SecurityException("No context");
        PackageManager pm = context.getPackageManager();
        int uid = Binder.getCallingUid();
        if (MiniGateway.REPORT.equals(method) || MiniGateway.RESOLVE.equals(method)
                || MiniGateway.LEGACY_READ.equals(method) || MiniGateway.LEGACY_DONE.equals(method)) {
            if (uid != Process.myUid()) throw new SecurityException("Host process required");
            return MiniGateway.internal(context, method, arg, extras);
        }
        try {
            if (!SUGARDOT.equals(getCallingPackage()) || pm.getPackageUid(SUGARDOT, 0) != uid
                    || pm.checkSignatures(uid, Process.myUid()) != PackageManager.SIGNATURE_MATCH
                    || context.checkCallingPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED)
                throw new SecurityException("Trusted SugarDot required");
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("Trusted SugarDot required", e);
        }
        // ZIP intake and CRC validation can take seconds. Keep it outside the v2
        // store lock so an incoming schema-3 package cannot stall existing v2 calls.
        if (method != null && (method.endsWith("3") || method.equals("capabilities"))) {
            long identity = Binder.clearCallingIdentity();
            try { return MiniGateway.call(context, method, arg, extras); }
            finally { Binder.restoreCallingIdentity(identity); }
        }
        if (!MultiAppLinks.enabled(context)) return result("link_disabled");
        if (android.os.Build.VERSION.SDK_INT < 28) return result("android_unsupported");

        PersonalModuleStore store = new PersonalModuleStore(context);
        try {
            synchronized (PersonalModuleStore.LOCK) {
                if (!MultiAppLinks.enabled(context)) return result("link_disabled");
                switch (method) {
                    case "status":
                        return arg == null && extras == null ? result("ok") : result("invalid_request");
                    case "list": {
                        if (arg != null || extras != null) return result("invalid_request");
                        JSONArray list = new JSONArray();
                        for (String id : store.ids()) {
                            PersonalModule m = store.get(id);
                            if (m == null) continue;
                            list.put(new JSONObject().put("id", id).put("name", m.name).put("version", m.version));
                        }
                        Bundle reply = result("ok"); reply.putString("modules", list.toString()); return reply;
                    }
                    case "read": {
                        if (!PersonalModule.validId(arg) || extras != null) return result("invalid_request");
                        PersonalModule module = store.get(arg);
                        if (module == null) return result("not_found");
                        Bundle reply = result("ok");
                        reply.putString("definition", module.json());
                        return reply;
                    }
                    case "save": {
                        if (arg == null || arg.length() > PersonalModule.MAX_BYTES || extras == null ||
                                extras.size() != 1 || !extras.containsKey("expectedVersion")) return result("invalid_request");
                        int expected = extras.getInt("expectedVersion", -1);
                        if (expected < 0 || expected >= 999999) return result("invalid_request");
                        byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
                        final PersonalModule requested;
                        try { requested = PersonalModule.parse(bytes); }
                        catch (IOException invalid) {
                            Bundle reply = result("invalid_module");
                            reply.putString("detail", invalid.getMessage());
                            return reply;
                        }
                        if (requested.version != expected + 1) return result("invalid_version");
                        if (new MiniStore(context).get(requested.id) != null) return result("source_conflict");
                        try { return saved(store.save(requested, expected) ? "ok" : "already_saved", requested); }
                        catch (PersonalModuleStore.Conflict conflict) { return result("version_conflict"); }
                    }
                    case "open": {
                        if (!PersonalModule.validId(arg) || extras != null) return result("invalid_request");
                        PersonalModule module = store.get(arg);
                        if (module == null) return result("not_found");
                        Intent intent = PersonalModuleRunActivity.intent(context, module, true);
                        long caller = Binder.clearCallingIdentity();
                        try {
                            Bundle reply = result("ok");
                            Bundle options = null;
                            if (android.os.Build.VERSION.SDK_INT >= 35) {
                                options = ActivityOptions.makeBasic()
                                        .setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                                        .toBundle();
                            }
                            reply.putParcelable("launch", PendingIntent.getActivity(context, 0, intent,
                                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT, options));
                            return reply;
                        } finally { Binder.restoreCallingIdentity(caller); }
                    }
                    default: return result("unsupported_method");
                }
            }
        } catch (IOException | org.json.JSONException failure) {
            return result("storage_error");
        }
    }

    private static Bundle result(String code) {
        Bundle b = new Bundle(); b.putString("code", code); b.putInt("schemaVersion", SCHEMA); return b;
    }
    private static Bundle saved(String code, PersonalModule m) {
        Bundle b = result(code); b.putString("id", m.id); b.putString("name", m.name); b.putInt("version", m.version); return b;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] args, String order) { throw new SecurityException(); }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { throw new SecurityException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] args) { throw new SecurityException(); }
    @Override public int delete(Uri u, String s, String[] a) { throw new SecurityException(); }
}

package cn.jianapp;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Successfully previewed files that the host can reopen without another picker prompt. */
final class ViewerRecents {
    private static final String KEY = "documents";
    private static final int MAX_RECORDS = 30;
    // Leave plenty of room for the other host features using the same UID grant table.
    private static final int GRANT_SOFT_LIMIT = 96;

    record Entry(Uri uri, String name, String mime, long size, long opened) { }

    private ViewerRecents() { }

    static boolean persistablePickerResult(Intent data) {
        int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        return (data.getFlags() & required) == required;
    }

    static boolean hasGrant(Context context, Uri uri) {
        var persisted = context.getContentResolver().getPersistedUriPermissions();
        return readable(context, uri, persisted, grants(persisted));
    }

    static synchronized void record(Context context, Entry entry, boolean fromPersistablePicker) {
        Uri uri = entry.uri();
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getUserInfo() != null || uri.toString().length() > 4096) return;
        ContentResolver resolver = context.getContentResolver();
        List<UriPermission> persisted = resolver.getPersistedUriPermissions();
        if (!readable(context, uri, persisted, grants(persisted))) {
            if (!fromPersistablePicker || persisted.size() >= GRANT_SOFT_LIMIT) return;
            try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException | IllegalArgumentException failure) { return; }
            if (!hasGrant(context, uri)) return;
        }
        SharedPreferences preferences = preferences(context);
        List<Entry> entries = read(preferences);
        String key = ViewerLocalDocuments.documentKey(context, uri);
        for (Entry existing : entries) {
            if (ViewerLocalDocuments.documentKey(context, existing.uri()).equals(key)
                    && existing.opened() > entry.opened()) return;
        }
        entries.removeIf(old -> ViewerLocalDocuments.documentKey(context, old.uri()).equals(key));
        entries.add(entry);
        entries.sort(Comparator.comparingLong(Entry::opened).reversed());
        write(preferences, entries);
    }

    static synchronized List<Entry> list(Context context) {
        List<Entry> entries = read(preferences(context));
        retainReadable(context, entries);
        return entries;
    }

    static synchronized void remove(Context context, Uri uri) {
        SharedPreferences preferences = preferences(context);
        List<Entry> entries = read(preferences);
        if (entries.removeIf(entry -> entry.uri().equals(uri))) write(preferences, entries);
    }

    static synchronized int clearRevoked(Context context) {
        SharedPreferences preferences = preferences(context);
        List<Entry> entries = read(preferences);
        int original = entries.size();
        retainReadable(context, entries);
        if (entries.size() != original) write(preferences, entries);
        return original - entries.size();
    }

    private static void retainReadable(Context context, List<Entry> entries) {
        var persisted = context.getContentResolver().getPersistedUriPermissions();
        Set<Uri> exact = grants(persisted);
        entries.removeIf(entry -> !readable(context, entry.uri(), persisted, exact));
    }

    private static boolean readable(Context context, Uri uri, List<UriPermission> persisted, Set<Uri> exact) {
        if (ViewerLocalDocuments.isLocalUri(context, uri))
            return ViewerLocalDocuments.readableLocalFile(context, uri) != null;
        return exact.contains(uri) || ViewerLocalDocuments.hasTreeRead(uri, persisted);
    }

    private static Set<Uri> grants(List<UriPermission> permissions) {
        Set<Uri> readable = new HashSet<>();
        for (UriPermission permission : permissions) {
            if (permission.isReadPermission()) readable.add(permission.getUri());
        }
        return readable;
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("viewer_document_recents", Context.MODE_PRIVATE);
    }

    private static List<Entry> read(SharedPreferences preferences) {
        List<Entry> entries = new ArrayList<>();
        try {
            JSONArray values = new JSONArray(preferences.getString(KEY, "[]"));
            for (int index = 0; index < Math.min(values.length(), MAX_RECORDS); index++) {
                JSONObject value = values.optJSONObject(index);
                if (value == null) continue;
                Uri uri = Uri.parse(value.optString("uri"));
                if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null) continue;
                entries.add(new Entry(uri, value.optString("name", "文档"), value.optString("mime"),
                        value.optLong("size", -1), value.optLong("opened", 0)));
            }
        } catch (JSONException ignored) { }
        return entries;
    }

    private static void write(SharedPreferences preferences, List<Entry> entries) {
        JSONArray values = new JSONArray();
        for (int index = 0; index < Math.min(entries.size(), MAX_RECORDS); index++) {
            Entry entry = entries.get(index);
            try {
                values.put(new JSONObject().put("uri", entry.uri().toString()).put("name", entry.name())
                        .put("mime", entry.mime()).put("size", entry.size()).put("opened", entry.opened()));
            } catch (JSONException ignored) { }
        }
        preferences.edit().putString(KEY, values.toString()).apply();
    }
}

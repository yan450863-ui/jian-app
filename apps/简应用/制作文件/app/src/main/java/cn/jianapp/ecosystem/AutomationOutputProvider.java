// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.ecosystem;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.database.MatrixCursor;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;
import java.util.*;
import cn.jianapp.contract.android.AutomationCodec;

/** Owner-only output indirection. Revocation/expiry blocks new reads, including previously granted URIs. */
public final class AutomationOutputProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    static String uri(String capability, String task) {
        return new Uri.Builder().scheme("content").authority("cn.jianapp.offline.automation.outputs")
                .appendPath(capability).appendPath(task).build().toString();
    }

    private Uri resolve(Uri uri) {
        return resolveResult(uri).source;
    }
    private static final class Resolved {
        final Uri source;
        final String packageName;
        Resolved(Uri source, String packageName) { this.source = source; this.packageName = packageName; }
    }
    private Resolved resolveResult(Uri uri) {
        if (uri.toString().length() > 16384 || !"content".equals(uri.getScheme()) || !(getContext().getPackageName() + ".automation.outputs").equals(uri.getEncodedAuthority())
                || uri.getQuery() != null || uri.getFragment() != null || uri.getPathSegments().size() < 2 || uri.getPathSegments().size() > 34) throw new SecurityException();
        String capability = uri.getPathSegments().get(0), task = uri.getPathSegments().get(1);
        if (!capability.matches("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*){1,3}")
                || !task.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) throw new SecurityException();
        Uri.Builder canonical = Uri.parse(uri(capability, task)).buildUpon();
        for (int i = 2; i < uri.getPathSegments().size(); i++) canonical.appendPath(uri.getPathSegments().get(i));
        if (!canonical.build().equals(uri)) throw new SecurityException();
        try {
            String packageName = getCallingPackage();
            if (packageName == null) throw new SecurityException();
            AutomationCaller caller = AutomationCaller.installed(getContext(), packageName);
            if (caller.uid != Binder.getCallingUid() || !new AutomationAccess(getContext()).allows(caller, capability)) throw new SecurityException();
            Uri source = Uri.parse(CapabilityCenter.get(getContext()).automationOutput(caller.taskOwner(), task, capability));
            long identity = Binder.clearCallingIdentity();
            try {
                for (int i = 2; i < uri.getPathSegments().size(); i++) {
                    String token = uri.getPathSegments().get(i);
                    if (!token.matches("[A-Za-z0-9_-]{1,11000}")) throw new SecurityException();
                    String documentId = new String(android.util.Base64.decode(token, android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING), java.nio.charset.StandardCharsets.UTF_8);
                    if (!token.equals(token(documentId))) throw new SecurityException();
                    source = child(source, documentId);
                }
                return new Resolved(source, packageName);
            } finally { Binder.restoreCallingIdentity(identity); }
        } catch (SecurityException denied) { throw denied; }
        catch (Exception unavailable) { throw new SecurityException("Automation output authorization unavailable"); }
    }

    /** Resolve only a directly enumerated child, rechecking the provider's membership on every read. */
    private Uri child(Uri parent, String requested) {
        if (!DocumentsContract.isTreeUri(parent) || !DocumentsContract.Document.MIME_TYPE_DIR.equals(getContext().getContentResolver().getType(parent))) throw new SecurityException();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent));
        boolean found = false; int count = 0;
        try (Cursor cursor = getContext().getContentResolver().query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            if (cursor == null) throw new SecurityException();
            while (cursor.moveToNext()) {
                if (++count > 20000) throw new SecurityException("Directory limit exceeded");
                if (requested.equals(cursor.getString(0))) { if (found) throw new SecurityException("Duplicate child ID"); found = true; }
            }
        }
        Uri candidate = DocumentsContract.buildDocumentUriUsingTree(parent, requested);
        try {
            if (!found || DocumentsContract.getDocumentId(parent).equals(requested)
                    || !DocumentsContract.isChildDocument(getContext().getContentResolver(), parent, candidate)) throw new SecurityException();
        } catch (FileNotFoundException invalid) { throw new SecurityException(); }
        return candidate;
    }
    private static String token(String id) {
        if (id == null || id.length() > 8192) throw new SecurityException("Invalid document ID");
        return android.util.Base64.encodeToString(id.getBytes(java.nio.charset.StandardCharsets.UTF_8), android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (!"listChildren".equals(method) || arg != null || extras == null || extras.size() != 2
                || !(extras.get("uri") instanceof String) || !(extras.get("offset") instanceof Integer)) throw new IllegalArgumentException();
        int offset = extras.getInt("offset"); if (offset < 0 || offset > 20000) throw new IllegalArgumentException();
        Uri wrapper = Uri.parse(extras.getString("uri")); Resolved resolved = resolveResult(wrapper);
        long identity = Binder.clearCallingIdentity();
        try {
            Uri directory = resolved.source;
            if (!DocumentsContract.isTreeUri(directory) || !DocumentsContract.Document.MIME_TYPE_DIR.equals(getContext().getContentResolver().getType(directory))) throw new IllegalArgumentException("Not a directory result");
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(directory, DocumentsContract.getDocumentId(directory));
            List<Map<String, Object>> entries = new ArrayList<>(); int scanned = 0; boolean more = false;
            Set<String> seen = new HashSet<>(); int responseCharacters = 0;
            try (Cursor c = getContext().getContentResolver().query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
                if (c == null) throw new SecurityException();
                while (c.moveToNext()) {
                    if (++scanned > 20000) throw new IllegalArgumentException("Directory too large");
                    if (scanned <= offset) continue;
                    if (entries.size() == 100) { more = true; break; }
                    String id = c.getString(0); Uri candidate = DocumentsContract.buildDocumentUriUsingTree(directory, id);
                    if (!seen.add(id) || id.equals(DocumentsContract.getDocumentId(directory)) || !DocumentsContract.isChildDocument(getContext().getContentResolver(), directory, candidate)) throw new SecurityException();
                    Uri output = wrapper.buildUpon().appendPath(token(id)).build();
                    if (output.toString().length() > 16384) throw new IllegalArgumentException("Directory depth/URI limit exceeded");
                    responseCharacters += output.toString().length() + 2048;
                    if (responseCharacters > 120000 && !entries.isEmpty()) { more = true; break; }
                    getContext().grantUriPermission(resolved.packageName, output, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    Map<String, Object> item = new LinkedHashMap<>(); item.put("uri", output.toString()); item.put("name", bounded(c.getString(1), 512));
                    item.put("mimeType", bounded(c.getString(2), 127)); item.put("size", c.isNull(3) ? -1 : c.getLong(3)); entries.add(item);
                }
            }
            Map<String, Object> response = new LinkedHashMap<>(); response.put("entries", entries); response.put("nextOffset", more ? offset + entries.size() : -1);
            Bundle result = new Bundle(); result.putString("json", AutomationCodec.json(response)); return result;
        } catch (FileNotFoundException invalid) { throw new SecurityException("Directory unavailable"); }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    private static String bounded(String value, int max) {
        if (value == null) return "";
        String clean = value.replaceAll("[\\p{Cc}\\p{Cf}]", "");
        return clean.length() <= max ? clean : clean.substring(0, max);
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("Read-only output");
        Uri source = resolve(uri);
        long identity = Binder.clearCallingIdentity();
        try { return getContext().getContentResolver().openFileDescriptor(source, "r"); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        if (selection != null || args != null || sort != null) throw new IllegalArgumentException("Fixed output query");
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        for (String column : columns) if (!OpenableColumns.DISPLAY_NAME.equals(column) && !OpenableColumns.SIZE.equals(column)) throw new IllegalArgumentException();
        Uri source = resolve(uri);
        long identity = Binder.clearCallingIdentity();
        try { return getContext().getContentResolver().query(source, columns, null, null, null); }
        finally { Binder.restoreCallingIdentity(identity); }
    }

    @Override public String getType(Uri uri) {
        Uri source = resolve(uri);
        long identity = Binder.clearCallingIdentity();
        try { return getContext().getContentResolver().getType(source); }
        finally { Binder.restoreCallingIdentity(identity); }
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new SecurityException("Read only"); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new SecurityException("Read only"); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new SecurityException("Read only"); }
}

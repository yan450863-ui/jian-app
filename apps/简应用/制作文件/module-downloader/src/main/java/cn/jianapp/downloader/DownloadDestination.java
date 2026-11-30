package cn.jianapp.downloader;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/** A persisted tree grant and safe creation of a download's sole data file. */
public final class DownloadDestination {
    private DownloadDestination() {}

    public static Uri current(Context context) {
        String value = context.getSharedPreferences("download_destination", 0).getString("tree", "");
        return value.isEmpty() ? null : Uri.parse(value);
    }

    public static void select(Context context, Uri tree, int flags) throws IOException {
        if (!isTree(tree)) throw new IOException();
        ContentResolver resolver = context.getContentResolver();
        int modes = flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (modes != (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) throw new IOException();
        resolver.takePersistableUriPermission(tree, modes);
        if (!canWrite(context, tree)) throw new IOException();
        if (!context.getSharedPreferences("download_destination", 0).edit().putString("tree", tree.toString()).commit()) throw new IOException();
    }

    public static void reset(Context context) {
        context.getSharedPreferences("download_destination", 0).edit().remove("tree").apply();
    }

    private static boolean isTree(Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null
                && uri.getUserInfo() == null && DocumentsContract.isTreeUri(uri) && uri.getPathSegments().size() == 2;
    }

    private static Uri parent(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
    }

    public static boolean canWrite(Context context, Uri tree) {
        if (!isTree(tree)) return false;
        ContentResolver resolver = context.getContentResolver();
        try {
            boolean granted = resolver.getPersistedUriPermissions().stream().anyMatch(permission ->
                    tree.equals(permission.getUri()) && permission.isReadPermission() && permission.isWritePermission());
            if (!granted) return false;
            try (Cursor row = resolver.query(parent(tree), new String[]{Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS}, null, null, null)) {
                return row != null && row.moveToFirst() && Document.MIME_TYPE_DIR.equals(row.getString(0))
                        && (row.getLong(1) & Document.FLAG_DIR_SUPPORTS_CREATE) != 0;
            }
        } catch (RuntimeException failure) { return false; }
    }

    public static String label(Context context, Uri tree) {
        if (!isTree(tree)) return "";
        try (Cursor row = context.getContentResolver().query(parent(tree), new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && !row.isNull(0)) {
                return row.getString(0).replaceAll("[\\p{Cc}\\p{Cf}]", "");
            }
        } catch (RuntimeException ignored) { }
        return "所选文件夹";
    }

    static Uri create(Context context, Uri tree, String name, String mime) throws IOException {
        if (!canWrite(context, tree)) throw new IOException();
        ContentResolver resolver = context.getContentResolver();
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId);
        Set<String> existing = new HashSet<>();
        try (Cursor rows = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            if (rows == null || rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)) throw new IOException();
            while (rows.moveToNext()) {
                if (existing.size() >= 20000) throw new IOException();
                existing.add(rows.getString(0));
            }
        }
        Uri created = DocumentsContract.createDocument(resolver, parent(tree), mime, name);
        if (created == null || !"content".equals(created.getScheme()) || !tree.getAuthority().equals(created.getAuthority())) throw new IOException();
        String id = DocumentsContract.getDocumentId(created);
        if (id.equals(rootId) || existing.contains(id)) throw new IOException();
        Uri target = DocumentsContract.buildDocumentUriUsingTree(tree, id);
        try (Cursor row = resolver.query(target, new String[]{Document.COLUMN_SIZE}, null, null, null)) {
            if (row == null || !row.moveToFirst() || row.isNull(0) || row.getLong(0) != 0) throw new IOException();
        }
        return target;
    }

    static String name(Context context, Uri document, String fallback) {
        try (Cursor row = context.getContentResolver().query(document, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst() && !row.isNull(0)) return row.getString(0);
        } catch (RuntimeException ignored) { }
        return fallback;
    }

    static void delete(Context context, String value) throws IOException {
        if (value == null || value.isEmpty()) return;
        Uri document = Uri.parse(value);
        try {
            if (!DocumentsContract.deleteDocument(context.getContentResolver(), document)) throw new IOException();
        } catch (java.io.FileNotFoundException alreadyGone) { /* The target was removed outside the app. */ }
        catch (RuntimeException denied) { throw new IOException(denied); }
    }
}

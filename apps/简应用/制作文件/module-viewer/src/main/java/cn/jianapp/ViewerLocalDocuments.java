// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.webkit.MimeTypeMap;

import cn.jianapp.viewer.core.ViewerFormat;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Foreground-only discovery in the host's readable public folders and one chosen folder. */
final class ViewerLocalDocuments {
    static final String AUTHORITY_SUFFIX = ".viewer.localdocs";
    private static final String EXTERNAL_PROVIDER = "com.android.externalstorage.documents";
    private static final String STORE = "viewer_local_documents";
    private static final String FOLDER = "folder";
    private static final String[] ROOTS = { Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DOCUMENTS };
    private static final String[] COLUMNS = { DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_FLAGS };
    private static final int MAX_DEPTH = 2, MAX_FOLDERS = 24, MAX_ENTRIES = 1200;

    record Entry(Uri uri, String name, String mime, long size, long modified, String folder) { }
    record Result(List<Entry> files, boolean publicAccess, boolean hasFolder, boolean folderReadable,
                  boolean incomplete) { }
    private record Node<T>(T id, String label, int depth) { }

    private ViewerLocalDocuments() { }

    static boolean hasPublicAccess(Context context) {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return (Build.VERSION.SDK_INT < 29 || Environment.isExternalStorageLegacy())
                && context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    static Uri selectedFolder(Context context) {
        String value = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(FOLDER, "");
        return value.isEmpty() ? null : treeFor(Uri.parse(value));
    }

    static boolean selectFolder(Context context, Intent result) {
        Uri tree = treeFor(result.getData());
        if (tree == null || !tree.equals(result.getData())) return false;
        var resolver = context.getContentResolver();
        if (!hasTreeRead(tree, resolver.getPersistedUriPermissions())) {
            if (!ViewerRecents.persistablePickerResult(result)) return false;
            try { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException | IllegalArgumentException failure) { return false; }
            if (!hasTreeRead(tree, resolver.getPersistedUriPermissions())) return false;
        }
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(FOLDER, tree.toString()).apply();
        return true;
    }

    static void forgetFolder(Context context) {
        // Grant ownership is shared with the host. Only remove this feature's discovery setting.
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(FOLDER).apply();
    }

    static Uri treeFor(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.toString().length() > 4096 || !DocumentsContract.isTreeUri(uri)) return null;
        try { return DocumentsContract.buildTreeDocumentUri(uri.getAuthority(), DocumentsContract.getTreeDocumentId(uri)); }
        catch (IllegalArgumentException failure) { return null; }
    }

    static boolean hasTreeRead(Uri uri, List<UriPermission> permissions) {
        Uri tree = treeFor(uri);
        if (tree == null) return false;
        if (!tree.equals(uri)) {
            try {
                if (!DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(uri)).equals(uri)) return false;
            } catch (IllegalArgumentException failure) { return false; }
        }
        for (UriPermission grant : permissions) if (grant.isReadPermission() && tree.equals(grant.getUri())) return true;
        return false;
    }

    static String authority(Context context) { return context.getPackageName() + AUTHORITY_SUFFIX; }

    static boolean isLocalUri(Context context, Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && authority(context).equals(uri.getAuthority());
    }

    /** Identity shared by our public-folder URI and Android's external storage document URI. */
    static String documentKey(Context context, Uri uri) {
        if (isLocalUri(context, uri)) return "primary:" + String.join("/", uri.getPathSegments());
        if ("content".equals(uri.getScheme()) && EXTERNAL_PROVIDER.equals(uri.getAuthority())) {
            try {
                String id = DocumentsContract.getDocumentId(uri);
                if (id.startsWith("primary:")) return id;
            } catch (IllegalArgumentException ignored) { }
        }
        return uri.toString();
    }

    private static File publicRoot(String name) throws IOException {
        if (!ROOTS[0].equals(name) && !ROOTS[1].equals(name)) return null;
        return new File(Environment.getExternalStorageDirectory().getCanonicalFile(), name);
    }

    static File readableLocalFile(Context context, Uri uri) {
        if (!isLocalUri(context, uri) || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.toString().length() > 4096 || !hasPublicAccess(context)) return null;
        List<String> parts = uri.getPathSegments();
        if (parts.size() < 2 || parts.size() > MAX_DEPTH + 2) return null;
        try {
            File file = publicRoot(parts.get(0));
            if (file == null) return null;
            for (int i = 1; i < parts.size(); i++) {
                String part = parts.get(i);
                if (!validSegment(part)) return null;
                file = new File(file, part);
            }
            return discoverable(file.getName(), null) && file.equals(file.getCanonicalFile())
                    && file.isFile() && file.canRead() ? file : null;
        } catch (IOException | SecurityException failure) { return null; }
    }

    static String mimeFor(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return mime == null ? "application/octet-stream" : mime;
    }

    private static boolean validSegment(String value) {
        return !value.isEmpty() && !value.startsWith(".") && value.indexOf('/') < 0
                && value.indexOf('\\') < 0 && value.indexOf(0) < 0;
    }

    private static boolean discoverable(String name, String mime) {
        if (name == null || name.trim().isEmpty() || name.startsWith(".") || name.startsWith("~$")) return false;
        ViewerFormat format = ViewerFormat.detect(name, mime);
        return format == ViewerFormat.PDF || format == ViewerFormat.OFFICE || format.isText();
    }

    static Result scan(Context context, CancellationSignal signal) {
        boolean publicAccess = hasPublicAccess(context);
        Map<String, Entry> files = new LinkedHashMap<>();
        boolean incomplete = false;
        if (publicAccess) {
            for (String name : ROOTS) {
                signal.throwIfCanceled();
                try {
                    File root = publicRoot(name);
                    if (root.isDirectory() && root.equals(root.getCanonicalFile()))
                        incomplete |= scanPublic(context, root.toPath(), name, signal, files);
                } catch (IOException | SecurityException failure) { incomplete = true; }
            }
        }
        Uri tree = selectedFolder(context);
        boolean hasFolderGrant = tree != null && hasTreeRead(tree, context.getContentResolver().getPersistedUriPermissions());
        boolean openedFolder = false;
        if (hasFolderGrant) {
            try {
                incomplete |= scanTree(context, tree, signal, files);
                openedFolder = true;
            } catch (IllegalArgumentException | IllegalStateException | SecurityException failure) { incomplete = true; }
        }
        signal.throwIfCanceled();
        var sorted = new ArrayList<>(files.values());
        sorted.sort(Comparator.comparingLong(Entry::modified).reversed()
                .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER).thenComparing(entry -> entry.uri().toString()));
        return new Result(sorted, publicAccess, tree != null, openedFolder, incomplete);
    }

    private static boolean scanPublic(Context context, Path root, String name, CancellationSignal signal,
                                      Map<String, Entry> files) {
        ArrayDeque<Node<Path>> folders = new ArrayDeque<>();
        folders.add(new Node<>(root, publicLabel(name), 0));
        int seen = 0, queued = 1;
        boolean incomplete = false;
        while (!folders.isEmpty()) {
            signal.throwIfCanceled();
            Node<Path> folder = folders.removeFirst();
            try (DirectoryStream<Path> children = Files.newDirectoryStream(folder.id())) {
                for (Path child : children) {
                    signal.throwIfCanceled();
                    if (++seen > MAX_ENTRIES) return true;
                    String filename = child.getFileName().toString();
                    if (!validSegment(filename)) continue;
                    BasicFileAttributes attr;
                    try { attr = Files.readAttributes(child, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS); }
                    catch (IOException | SecurityException failure) { continue; }
                    if (attr.isDirectory() && folder.depth() < MAX_DEPTH) {
                        if (queued >= MAX_FOLDERS) { incomplete = true; continue; }
                        folders.add(new Node<>(child, folder.label() + " / " + ViewerSession.safeName(filename), folder.depth() + 1));
                        queued++;
                    } else if (attr.isRegularFile() && discoverable(filename, null) && Files.isReadable(child)) {
                        Path relative = root.relativize(child);
                        Uri.Builder uri = new Uri.Builder().scheme("content").authority(authority(context)).appendPath(name);
                        for (Path segment : relative) uri.appendPath(segment.toString());
                        Uri ref = uri.build();
                        if (ref.toString().length() > 4096) continue;
                        files.put(documentKey(context, ref), new Entry(ref, ViewerSession.safeName(filename), mimeFor(filename),
                                attr.size(), attr.lastModifiedTime().toMillis(), folder.label()));
                    }
                }
            } catch (IOException | java.nio.file.DirectoryIteratorException | SecurityException failure) { incomplete = true; }
        }
        return incomplete;
    }

    private static boolean scanTree(Context context, Uri tree, CancellationSignal signal, Map<String, Entry> files) {
        var resolver = context.getContentResolver();
        String root = DocumentsContract.getTreeDocumentId(tree);
        String label = "已选文件夹";
        try (Cursor meta = resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, root),
                new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null, signal)) {
            if (meta != null && meta.moveToFirst() && meta.getColumnCount() > 0 && !meta.isNull(0)) label = ViewerSession.safeName(meta.getString(0));
        } catch (IllegalArgumentException | IllegalStateException ignored) { /* The child listing may still be available. */ }
        ArrayDeque<Node<String>> folders = new ArrayDeque<>();
        folders.add(new Node<>(root, label, 0));
        var visited = new HashSet<String>();
        visited.add(root);
        int count = 0;
        boolean incomplete = false;
        while (!folders.isEmpty()) {
            signal.throwIfCanceled();
            Node<String> folder = folders.removeFirst();
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder.id());
            try (Cursor cursor = resolver.query(children, COLUMNS, null, null, null, signal)) {
                if (cursor == null) throw new IllegalStateException("Folder no longer readable");
                int idCol = cursor.getColumnIndex(COLUMNS[0]), nameCol = cursor.getColumnIndex(COLUMNS[1]),
                        mimeCol = cursor.getColumnIndex(COLUMNS[2]), sizeCol = cursor.getColumnIndex(COLUMNS[3]),
                        dateCol = cursor.getColumnIndex(COLUMNS[4]), flagsCol = cursor.getColumnIndex(COLUMNS[5]);
                if (idCol < 0 || nameCol < 0 || mimeCol < 0) throw new IllegalStateException("Folder metadata unavailable");
                while (cursor.moveToNext()) {
                    signal.throwIfCanceled();
                    if (++count > MAX_ENTRIES) return true;
                    String id = cursor.getString(idCol), filename = cursor.getString(nameCol), mime = cursor.getString(mimeCol);
                    if (id == null || id.isEmpty() || filename == null || filename.trim().isEmpty() || filename.startsWith(".")) continue;
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if (folder.depth() >= MAX_DEPTH || visited.contains(id)) continue;
                        if (visited.size() >= MAX_FOLDERS) { incomplete = true; continue; }
                        visited.add(id);
                        folders.add(new Node<>(id, folder.label() + " / " + ViewerSession.safeName(filename), folder.depth() + 1));
                    } else if (discoverable(filename, mime) && (flag(cursor, flagsCol) & DocumentsContract.Document.FLAG_VIRTUAL_DOCUMENT) == 0) {
                        Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                        if (uri.toString().length() > 4096) continue;
                        // Prefer the narrower folder grant where both discovery paths find the same file.
                        files.put(documentKey(context, uri), new Entry(uri, ViewerSession.safeName(filename), mime == null ? mimeFor(filename) : mime,
                                number(cursor, sizeCol, -1), number(cursor, dateCol, 0), folder.label()));
                    }
                }
            } catch (IllegalArgumentException | IllegalStateException | SecurityException failure) {
                if (folder.depth() == 0) throw failure;
                incomplete = true;
            }
        }
        return incomplete;
    }

    private static long number(Cursor cursor, int index, long fallback) {
        return index < 0 || cursor.isNull(index) ? fallback : cursor.getLong(index);
    }

    private static int flag(Cursor cursor, int index) { return (int) number(cursor, index, 0); }

    private static String publicLabel(String name) { return ROOTS[0].equals(name) ? "下载" : "文档"; }
}

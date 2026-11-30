package com.simpleplayer.app;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import java.io.File;
import java.util.*;

/** Resolves metadata without treating a file grant as a grant to its parent. */
final class SourceLocation {
    Uri source, directory;
    String name, mime, size, path, provider, reason;
    boolean network;
    List<String> children;

    static Uri receivedUri(Intent intent) {
        if (intent.getData() != null) return intent.getData();
        Object stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (stream instanceof Uri) return (Uri) stream;
        ClipData clip = intent.getClipData();
        return clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).getUri() : null;
    }

    static SourceLocation resolve(Context context, Uri uri) {
        SourceLocation result = new SourceLocation();
        result.source = uri;
        if (uri == null) { result.reason = "来源没有提供视频 URI，无法定位。"; return result; }
        String scheme = uri.getScheme();
        result.network = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (result.network) { result.reason = "这是在线视频，没有本地所在文件夹。可复制视频网址。"; return result; }
        if ("file".equalsIgnoreCase(scheme)) {
            result.filePath(uri.getPath());
        } else if ("content".equalsIgnoreCase(scheme)) {
            result.provider = uri.getAuthority();
            try {
                android.content.pm.ProviderInfo info = context.getPackageManager().resolveContentProvider(uri.getAuthority(), 0);
                if (info != null) result.provider += "（" + info.loadLabel(context.getPackageManager()) + "）";
            } catch (RuntimeException ignored) { }
            result.metadata(context, uri);
            Uri document = uri;
            try {
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    String id = DocumentsContract.getDocumentId(uri);
                    if ("com.android.externalstorage.documents".equals(uri.getAuthority())) {
                        result.externalDocument(id);
                    } else if ("com.android.providers.downloads.documents".equals(uri.getAuthority())) {
                        if (id.startsWith("raw:")) result.filePath(id.substring(4));
                        else if (id.matches("[0-9]+"))
                            result.metadata(context, ContentUris.withAppendedId(Uri.parse("content://downloads/public_downloads"), Long.parseLong(id)));
                    }
                    if (Build.VERSION.SDK_INT >= 29 && "com.android.providers.media.documents".equals(uri.getAuthority())) {
                        Uri media = MediaStore.getMediaUri(context, uri);
                        if (media != null) result.metadata(context, media);
                    }
                    // Only the provider can interpret opaque document IDs.
                    if (result.directory == null && Build.VERSION.SDK_INT >= 26) {
                        DocumentsContract.Path chain = DocumentsContract.findDocumentPath(context.getContentResolver(), uri);
                        if (chain != null && chain.getPath().size() >= 2) {
                            List<String> ids = chain.getPath();
                            String parent = ids.get(ids.size() - 2);
                            result.directory = isTree(uri)
                                ? DocumentsContract.buildDocumentUriUsingTree(uri, parent)
                                : DocumentsContract.buildDocumentUri(uri.getAuthority(), parent);
                        }
                    }
                } else if ("media".equals(uri.getAuthority()) && Build.VERSION.SDK_INT >= 26) {
                    Uri converted = MediaStore.getDocumentUri(context, uri);
                    if (converted != null) document = converted;
                }
            } catch (SecurityException e) { result.reason = "来源仅授予视频文件权限，未授予父目录访问权限。"; }
            catch (Exception ignored) { /* Provider does not offer parent traversal. */ }

            // Reuse an existing directory grant, including a temporary tree grant.
            List<Uri> trees = new ArrayList<>();
            if (isTree(uri)) trees.add(uri);
            for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions())
                if (permission.isReadPermission()) trees.add(permission.getUri());
            Uri mapped = result.fileDocument;
            for (Uri tree : trees) {
                Uri parent = FolderNavigator.parentInTree(context, tree, mapped != null ? mapped : document);
                if (parent != null && result.readDirectory(context, parent)) { result.directory = parent; break; }
            }
        } else { result.reason = "不支持定位此来源类型：" + scheme; return result; }
        if (result.children == null && result.fileDocument != null) {
            for (UriPermission grant : context.getContentResolver().getPersistedUriPermissions()) {
                if (!grant.isReadPermission()) continue;
                Uri parent = FolderNavigator.parentInTree(context, grant.getUri(), result.fileDocument);
                if (parent != null && result.readDirectory(context, parent)) { result.directory = parent; break; }
            }
        }
        if (result.children == null && result.directory != null) result.readDirectory(context, result.directory);
        if (result.children == null && result.localFolder != null) {
            try {
                File[] files = result.localFolder.listFiles();
                if (files != null) {
                    result.children = new ArrayList<>();
                    for (File file : files) {
                        if (result.children.size() >= 2000) break;
                        result.children.add((file.isDirectory() ? "▸ " : "") + file.getName());
                    }
                }
            } catch (SecurityException ignored) { }
        }
        if (result.children != null) Collections.sort(result.children, String.CASE_INSENSITIVE_ORDER);
        if (result.children != null) result.reason = "已通过现有权限读取目录内容（最多显示 2000 项）。";
        if (result.reason == null) result.reason = result.path != null
            ? "已识别目录路径，但本应用未获得可读取该目录的权限。"
            : "文件提供方未公开真实路径或父目录。这个 URI 可能是临时共享、浏览器缓存或云端文件；不能据此推断所在文件夹。";
        return result;
    }

    private File localFolder;
    private Uri fileDocument;

    private void metadata(Context context, Uri uri) {
        try {
            if (mime == null) mime = context.getContentResolver().getType(uri);
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor == null || !cursor.moveToFirst()) return;
                String value = column(cursor, "_display_name"); if (name == null) name = value;
                value = column(cursor, "_size"); if (size == null) size = value;
                value = column(cursor, "_data");
                if (value != null && value.startsWith("/")) filePath(value);
                String relative = column(cursor, "relative_path"), volume = column(cursor, "volume_name");
                // RELATIVE_PATH is not an absolute path. Never assume an unknown volume is primary.
                if (relative != null && path == null && safeRelative(relative)) {
                    path = (volume == null ? "存储卷未公开" : volume) + ":/" + relative;
                    String prefix = "external_primary".equals(volume) ? "primary:" :
                        volume != null && volume.matches("(?i)[0-9a-f]{4}-[0-9a-f]{4}") ? volume + ":" : null;
                    if (prefix != null) {
                        externalDirectory(prefix + relative);
                        if (name != null && !name.contains("/") && !name.contains("\\") && safeRelative(name))
                            fileDocument = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",
                                prefix + relative + (relative.endsWith("/") ? "" : "/") + name);
                    }
                }
            }
        } catch (SecurityException e) { reason = "来源的读取权限不足或临时授权已失效，无法读取更多文件信息。"; }
        catch (RuntimeException e) { reason = "文件提供方无法返回文件信息或父目录。"; }
    }

    static boolean safeRelative(String relative) {
        if (relative.startsWith("/") || relative.contains("\\")) return false;
        for (String segment : relative.split("/")) if ("..".equals(segment) || ".".equals(segment)) return false;
        return true;
    }

    private static boolean isTree(Uri uri) {
        return uri != null && uri.getPathSegments().size() >= 2 && "tree".equals(uri.getPathSegments().get(0));
    }

    private static String column(Cursor c, String key) {
        int index = c.getColumnIndex(key);
        return index < 0 || c.isNull(index) ? null : c.getString(index);
    }

    private void filePath(String value) {
        if (value == null || !value.startsWith("/")) return;
        try {
            File file = new File(value).getCanonicalFile();
            localFolder = file.getParentFile();
            if (localFolder == null) return;
            path = localFolder.getPath();
            if (name == null) name = file.getName();
            String primary = Environment.getExternalStorageDirectory().getCanonicalPath() + "/";
            String full = file.getPath();
            if (full.startsWith(primary)) externalDocument("primary:" + full.substring(primary.length()));
            else if (full.matches("/storage/(?i:[0-9a-f]{4}-[0-9a-f]{4})/.*")) {
                String tail = full.substring(9); int slash = tail.indexOf('/');
                externalDocument(tail.substring(0, slash) + ":" + tail.substring(slash + 1));
            }
        } catch (Exception ignored) { }
    }

    private void externalDocument(String id) {
        int colon = id.indexOf(':');
        if (colon < 1 || !safeRelative(id.substring(colon + 1))) return;
        int slash = id.lastIndexOf('/');
        String parent = slash > colon ? id.substring(0, slash) : id.substring(0, colon + 1);
        fileDocument = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id);
        externalDirectory(parent);
    }

    private void externalDirectory(String id) {
        if (id.endsWith("/")) id = id.substring(0, id.length() - 1);
        directory = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id);
        if (path == null) path = id.startsWith("primary:") ? "内部存储/" + id.substring(8) : id;
    }

    private boolean readDirectory(Context context, Uri parent) {
        try {
            Uri childrenUri = isTree(parent)
                ? DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
                : DocumentsContract.buildChildDocumentsUri(parent.getAuthority(), DocumentsContract.getDocumentId(parent));
            // ContentResolver enforces actual grants. A video-only grant cannot pass this query.
            List<String> found = new ArrayList<>();
            try (Cursor c = context.getContentResolver().query(childrenUri,
                    new String[]{"_display_name", "mime_type"}, null, null, null)) {
                if (c == null) return false;
                while (c.moveToNext() && found.size() < 2000)
                    found.add((DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(1)) ? "▸ " : "") + c.getString(0));
            }
            children = found; return true;
        } catch (RuntimeException e) { return false; }
    }

    String describe(String referrer) {
        StringBuilder text = new StringBuilder();
        if (name != null) text.append("文件：").append(name).append('\n');
        if (path != null) text.append("所在路径：").append(path).append('\n');
        if (mime != null) text.append("类型：").append(mime).append('\n');
        if (size != null) text.append("大小：").append(size).append(" 字节\n");
        if (provider != null) text.append("文件提供方：").append(provider).append('\n');
        if (referrer != null) text.append("来源标记（由发送方提供）：").append(referrer).append('\n');
        text.append(network ? "视频网址：" : "视频 URI：").append(source).append("\n\n");
        return text.append(reason == null ? "" : reason).toString();
    }
}

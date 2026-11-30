// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.webkit.MimeTypeMap;
import cn.jianapp.archive.core.ArchiveEngine;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** SAF adapter. All archive decoding stays in ArchiveEngine; user sources are read-only. */
final class ArchiveSaf {
    private final ContentResolver resolver;
    private final ArchiveTasks.Task task;
    private final Set<String> seen = new HashSet<>();
    private final Map<Uri, SourceStamp> sourceStamps = new HashMap<>();
    private final Set<String> sourceIdentities = new HashSet<>();
    private boolean allSourceIdentitiesKnown = true;
    private int entryCount;
    private long stagedBytes;

    ArchiveSaf(Context context, ArchiveTasks.Task task) {
        resolver = context.getContentResolver(); this.task = task;
    }

    static final class Info {
        final String name, mime; final long size;
        Info(String name, String mime, long size) { this.name = name; this.mime = mime; this.size = size; }
        boolean directory() { return DocumentsContract.Document.MIME_TYPE_DIR.equals(mime); }
    }

    Info info(Uri uri) throws IOException {
        check(); ArchiveEntry.requireContent(uri);
        Uri document = document(uri);
        try (Cursor cursor = resolver.query(document, new String[]{OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE}, null, null, null, task.signal)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("来源文件不存在或无法读取");
            int name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
            int size = cursor.getColumnIndex(OpenableColumns.SIZE);
            String label = name >= 0 && !cursor.isNull(name) ? cursor.getString(name) : null;
            String type = resolver.getType(document);
            if (label == null || label.isEmpty()) throw new IOException("无法读取来源文件名");
            component(label);
            return new Info(label, type, size >= 0 && !cursor.isNull(size) ? cursor.getLong(size) : -1);
        }
    }

    List<ArchiveEngine.Source> stage(List<Uri> sources, Uri sourceTree, File directory, Uri excluded) throws IOException {
        if (!directory.mkdir()) throw new IOException("无法创建暂存目录，请检查可用空间");
        ArrayList<ArchiveEngine.Source> staged = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Uri uri : sources) {
            Uri input = scoped(uri, sourceTree);
            if (same(input, excluded)) throw new IOException("输出不能是来源文件");
            Info info = info(input);
            if (!names.add(fold(info.name))) throw new IOException("来源存在同名文件，请分开压缩");
            File output = new File(directory, info.name);
            stageOne(input, info, output, 1, excluded);
            staged.add(new ArchiveEngine.Source(output, info.name));
        }
        return staged;
    }

    File stageArchive(Uri uri, File directory) throws IOException {
        Info info = info(uri);
        if (info.directory()) throw new IOException("请选择一个压缩包");
        if (!directory.mkdir()) throw new IOException("无法创建暂存目录");
        File output = new File(directory, info.name);
        stageOne(document(uri), info, output, 1, null);
        return output;
    }

    private void stageOne(Uri uri, Info info, File output, int depth, Uri excluded) throws IOException {
        check();
        if (depth > task.control.limits.maxDepth || ++entryCount > task.control.limits.maxEntries)
            throw new IOException("来源超过 20000 项或 32 层限制");
        if (!seen.add(identity(uri))) throw new IOException("来源包含重复文件或循环目录");
        if (info.directory()) {
            if (!output.mkdir()) throw new IOException("无法创建来源暂存目录");
            Set<String> names = new HashSet<>();
            for (Uri child : children(uri)) {
                if (same(child, excluded)) continue;
                Info childInfo = info(child);
                if (!names.add(fold(childInfo.name))) throw new IOException("来源目录存在重复名称");
                stageOne(child, childInfo, new File(output, childInfo.name), depth + 1, excluded);
            }
        } else {
            if (info.size > task.control.limits.maxArchiveBytes - stagedBytes)
                throw new IOException("来源累计超过 2 GiB 限制");
            try (ParcelFileDescriptor descriptor = resolver.openFileDescriptor(uri, "r", task.signal)) {
                if (descriptor == null) throw new IOException("无法打开来源文件");
                SourceStamp stamp = sourceStamp(descriptor);
                if (stamp == null) allSourceIdentitiesKnown = false;
                else { sourceStamps.put(uri, stamp); sourceIdentities.add(stamp.identity); }
                try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(descriptor); OutputStream out = new FileOutputStream(output)) {
                    task.stream = in;
                    long count = copy(in, out, true);
                    if ((info.size >= 0 && count != info.size) || (stamp != null && count != stamp.size))
                        throw new IOException("来源文件在读取时发生变化，请重新选择");
                    if (stamp != null) stamp.verify(sourceStamp(descriptor));
                }
            } finally { task.stream = null; }
        }
    }

    private List<Uri> children(Uri parent) throws IOException {
        if (!DocumentsContract.isDocumentUri(task.context, parent)) throw new IOException("此提供方不支持读取目录");
        String id = DocumentsContract.getDocumentId(parent);
        Uri children = DocumentsContract.isTreeUri(parent)
                ? DocumentsContract.buildChildDocumentsUriUsingTree(parent, id)
                : DocumentsContract.buildChildDocumentsUri(parent.getAuthority(), id);
        ArrayList<Uri> result = new ArrayList<>();
        try (Cursor cursor = resolver.query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID},
                null, null, null, task.signal)) {
            if (cursor == null) throw new IOException("无法读取目录");
            while (cursor.moveToNext()) {
                check();
                if (result.size() >= task.control.limits.maxEntries) throw new IOException("目录项目超过 20000 项");
                String child = cursor.getString(0);
                result.add(DocumentsContract.isTreeUri(parent) ? DocumentsContract.buildDocumentUriUsingTree(parent, child)
                        : DocumentsContract.buildDocumentUri(parent.getAuthority(), child));
            }
        }
        return result;
    }

    /** Metadata screening only; empty size is enforced again on the actual write descriptor. */
    void validateNewArchive(Uri destination, Uri requestedParent, List<Uri> sources) throws IOException {
        ArchiveEntry.requireContent(destination);
        for (Uri source : sources) if (same(source, destination)) throw new IOException("不能覆盖来源文件");
        requireMember(document(requestedParent), destination);
        if (!DocumentsContract.isDocumentUri(task.context, destination)) throw new IOException("目标不是可创建的系统文档");
        Info info = info(destination);
        if (info.directory() || info.size > 0) throw new IOException("目标已存在内容，请另选新文件");
    }

    Uri createArchiveTarget(Uri selectedTree, String requestedName, String mime) throws IOException {
        check(); verifySources();
        ArchiveEntry.requireContent(selectedTree);
        if (!DocumentsContract.isTreeUri(selectedTree)) throw new IOException("请选择归档目标文件夹");
        Uri parent = document(selectedTree);
        if (!info(parent).directory()) throw new IOException("目标不是目录");
        int dot = requestedName.lastIndexOf('.');
        String name = requestedName.substring(0, dot) + "-" + task.id + requestedName.substring(dot);
        Uri created = createChild(parent, name, mime);
        task.output = created;
        validateNewArchive(created, selectedTree, task.sources);
        return created;
    }

    void commitArchive(File file, Uri destination, Uri parent) throws IOException {
        check();
        try (InputStream in = new FileInputStream(file); ArchiveFdOutput out = openNewOutput(destination, document(parent))) {
            task.stream = out; task.bytes = 0; task.total = file.length();
            copy(in, out, false); out.verifyContents(task.control);
        } finally { task.stream = null; }
        verifySources(); check();
    }

    Uri createOutputDirectory(Uri selectedTree) throws IOException {
        check();
        verifySources();
        ArchiveEntry.requireContent(selectedTree);
        if (!DocumentsContract.isTreeUri(selectedTree)) throw new IOException("请选择可写的目标目录");
        Uri parent = document(selectedTree);
        if (!info(parent).directory()) throw new IOException("目标不是目录");
        String name = "解压-" + task.id;
        Set<String> before = beforeCreate(parent, name);
        task.outputCreateAttempted = true;
        Uri created = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name);
        if (created == null || same(created, parent) || before.contains(identity(created)))
            throw new IOException("未获得新的输出目录，未写入");
        requireMember(parent, created);
        task.createdChildren.add(identity(created));
        task.output = created;
        task.outputMime = DocumentsContract.Document.MIME_TYPE_DIR;
        return created;
    }

    void commitExtraction(ArchiveEngine.Extraction extraction, Uri root) throws IOException {
        check();
        if (!info(root).directory() || !children(root).isEmpty()) throw new IOException("新输出目录不是空目录，未写入");
        Map<String, Uri> directories = new HashMap<>(); directories.put("", root);
        Set<String> files = new HashSet<>();
        task.bytes = 0; task.total = extraction.totalBytes; task.entries = 0;
        for (ArchiveEngine.Output output : extraction.outputs) {
            check();
            String path = relative(output.name);
            File canonical = output.file.getCanonicalFile();
            if (!canonical.toPath().startsWith(extraction.root.getCanonicalFile().toPath())
                    || Files.isSymbolicLink(output.file.toPath())) throw new IOException("解压输出路径无效");
            Uri parent = parentDirectory(path, directories);
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (output.directory) {
                if (!directories.containsKey(path)) directories.put(path, createChild(parent, name, DocumentsContract.Document.MIME_TYPE_DIR));
            } else {
                if (!files.add(fold(path)) || directories.containsKey(path)) throw new IOException("解压输出名称重复");
                Uri target = createChild(parent, name, mime(name));
                try (InputStream in = new FileInputStream(canonical); ArchiveFdOutput out = openNewOutput(target, parent)) {
                    task.stream = out;
                    long count = copy(in, out, false); out.verifyContents(task.control);
                    if (count != output.size) throw new IOException("解压输出长度不一致");
                } finally { task.stream = null; }
            }
            task.entries++; task.notifyProgress();
        }
        verifySources(); check();
    }

    private Uri parentDirectory(String path, Map<String, Uri> dirs) throws IOException {
        int end = path.lastIndexOf('/');
        String parent = end < 0 ? "" : path.substring(0, end);
        if (dirs.containsKey(parent)) return dirs.get(parent);
        Uri grand = parentDirectory(parent, dirs);
        Uri created = createChild(grand, parent.substring(parent.lastIndexOf('/') + 1), DocumentsContract.Document.MIME_TYPE_DIR);
        dirs.put(parent, created); return created;
    }

    private Uri createChild(Uri parent, String name, String mime) throws IOException {
        check(); component(name);
        Set<String> before = beforeCreate(parent, name);
        task.outputCreateAttempted = true;
        Uri created = DocumentsContract.createDocument(resolver, parent, mime, name);
        if (created == null || same(created, parent) || before.contains(identity(created))) throw new IOException("未获得新解压文件，未写入");
        requireMember(parent, created);
        String identity = identity(created);
        if (!task.createdChildren.add(identity)) throw new IOException("目标提供方返回了重复文件，已停止");
        Info actual = info(created);
        if (!actual.name.equals(name) || actual.directory() != DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)
                || (!actual.directory() && actual.size > 0))
            throw new IOException("目标提供方改变了名称或返回已有内容，已停止");
        return created;
    }

    private Set<String> beforeCreate(Uri parent, String name) throws IOException {
        Set<String> before = new HashSet<>();
        for (Uri child : children(parent)) {
            before.add(identity(child));
            if (fold(info(child).name).equals(fold(name))) throw new IOException("目标名称已存在，请选择新目录后重试");
        }
        return before;
    }

    private ArchiveFdOutput openNewOutput(Uri uri, Uri parent) throws IOException {
        check(); requireMember(parent, uri);
        ParcelFileDescriptor fd = resolver.openFileDescriptor(uri, "rw", task.signal);
        if (fd == null) throw new IOException("提供方不能以非截断方式打开目标，未写入");
        boolean accepted = false;
        try {
            // Same FD from open through checks and writes. Never reopen via "w" or "wt".
            requireMember(parent, uri);
            verifySources();
            ArchiveFdOutput output = new ArchiveFdOutput(fd, sourceIdentities, () -> task.writeStarted = true);
            check(); accepted = true; return output;
        } finally { if (!accepted) fd.close(); }
    }

    private static final class SourceStamp {
        final String identity; final long size, modified, changed;
        SourceStamp(StructStat stat) {
            identity = ArchiveFdOutput.identity(stat); size = stat.st_size;
            modified = stat.st_mtime; changed = stat.st_ctime;
        }
        void verify(SourceStamp current) throws IOException {
            if (current == null || !identity.equals(current.identity) || size != current.size
                    || modified != current.modified || changed != current.changed)
                throw new IOException("来源文件身份或大小发生变化，已停止写入");
        }
    }

    private static SourceStamp sourceStamp(ParcelFileDescriptor descriptor) throws IOException {
        try {
            StructStat stat = Os.fstat(descriptor.getFileDescriptor());
            return OsConstants.S_ISREG(stat.st_mode) && stat.st_ino != 0 && stat.st_nlink >= 1 ? new SourceStamp(stat) : null;
        } catch (ErrnoException error) { throw new IOException("无法检查来源文件身份", error); }
    }

    private void verifySources() throws IOException {
        check();
        if (!allSourceIdentitiesKnown) throw new IOException("来源不提供可核验的普通文件身份；为保护来源，未写入目标");
        for (Map.Entry<Uri, SourceStamp> entry : sourceStamps.entrySet()) {
            check();
            try (ParcelFileDescriptor source = resolver.openFileDescriptor(entry.getKey(), "r", task.signal)) {
                if (source == null) throw new IOException("来源已不可读取，未继续写入");
                entry.getValue().verify(sourceStamp(source));
            }
        }
    }

    private long copy(InputStream in, OutputStream out, boolean staging) throws IOException {
        byte[] buffer = new byte[64 * 1024]; long count = 0; int read;
        while ((read = in.read(buffer)) != -1) {
            check(); if (read == 0) continue;
            count += read;
            if (staging) {
                stagedBytes += read;
                if (stagedBytes > task.control.limits.maxArchiveBytes) throw new IOException("来源累计超过 2 GiB 限制");
                task.bytes = stagedBytes;
            } else {
                task.bytes += read;
                if (task.bytes > task.control.limits.maxExpandedBytes) throw new IOException("输出累计超过 4 GiB 限制");
            }
            out.write(buffer, 0, read); task.notifyProgress();
        }
        return count;
    }

    private void check() throws IOException {
        if (task.control.isCancelled()) throw new ArchiveEngine.ArchiveException(ArchiveEngine.ErrorCode.CANCELLED, "已取消");
    }

    private static Uri document(Uri uri) {
        if (DocumentsContract.isTreeUri(uri)) {
            try { DocumentsContract.getDocumentId(uri); return uri; }
            catch (IllegalArgumentException notDocument) { return DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri)); }
        }
        return uri;
    }

    private void requireMember(Uri parent, Uri child) throws IOException {
        check(); ArchiveEntry.requireContent(parent); ArchiveEntry.requireContent(child);
        if (!parent.getAuthority().equals(child.getAuthority()) || same(parent, child)
                || !DocumentsContract.isTreeUri(parent) || !DocumentsContract.isDocumentUri(task.context, child))
            throw new IOException("无法核实目标父目录，未操作返回的文件");
        if (DocumentsContract.isTreeUri(child)
                && !DocumentsContract.getTreeDocumentId(parent).equals(DocumentsContract.getTreeDocumentId(child)))
            throw new IOException("提供方返回了目标目录之外的文件，未操作该文件");
        boolean found = false;
        // isChildDocument alone permits descendants. The exact requested parent's children
        // query must also contain this document ID; a matching tree ID is not sufficient.
        for (Uri member : children(parent)) if (same(member, child)) { found = true; break; }
        if (!found || !DocumentsContract.isChildDocument(resolver, parent, child))
            throw new IOException("返回的文件不是所选父目录的直接成员，未操作该文件");
    }

    private static Uri scoped(Uri uri, Uri tree) {
        if (DocumentsContract.isTreeUri(uri) || tree == null || !DocumentsContract.isTreeUri(tree)
                || !uri.getAuthority().equals(tree.getAuthority())) return document(uri);
        try { return DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(uri)); }
        catch (IllegalArgumentException ignored) { return uri; }
    }

    private static String identity(Uri uri) {
        try { return uri.getAuthority() + ":" + DocumentsContract.getDocumentId(document(uri)); }
        catch (IllegalArgumentException e) { return uri.toString(); }
    }
    private static boolean same(Uri a, Uri b) { return a != null && b != null && identity(a).equals(identity(b)); }
    private static String fold(String name) { return Normalizer.normalize(name, Normalizer.Form.NFC).toLowerCase(Locale.ROOT); }
    static void validComponent(String name) throws IOException { component(name); }
    private static void component(String name) throws IOException {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..") || name.endsWith(".") || name.endsWith(" ")
                || name.getBytes(StandardCharsets.UTF_8).length > 240 || java.util.regex.Pattern.compile("[\\p{Cntrl}\\p{Cf}/\\\\:]").matcher(name).find())
            throw new IOException("文件名不安全或过长，未处理");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i >= name.length() || !Character.isLowSurrogate(name.charAt(i))) throw new IOException("文件名编码无效");
            } else if (Character.isLowSurrogate(c)) throw new IOException("文件名编码无效");
        }
    }
    private static String relative(String name) throws IOException {
        String value = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        if (value.length() > 4096) throw new IOException("解压路径过长");
        for (String part : value.split("/", -1)) component(part);
        return value;
    }
    private static String mime(String name) {
        int dot = name.lastIndexOf('.');
        String known = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        return known == null ? "application/octet-stream" : known;
    }
}

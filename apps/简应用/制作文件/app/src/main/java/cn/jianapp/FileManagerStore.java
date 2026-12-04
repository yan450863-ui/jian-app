package cn.jianapp;

import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** All identifiers below are opaque SAF IDs. Display labels never become paths. */
final class FileManagerStore {
    static final int LIMIT = 10000;
    static final int SELECTION_LIMIT = 500;
    private static final String[] FIELDS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
    private static final Pattern UNSAFE_LABEL = Pattern.compile("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]");
    private final Context context;
    private final ContentResolver resolver;

    FileManagerStore(Context context) {
        this.context = context.getApplicationContext();
        resolver = context.getContentResolver();
    }

    static final class Entry {
        final String id, name, mime;
        final long flags, bytes, modified;
        Entry(Cursor c) {
            this(c.getString(0), c.getString(1), c.getString(2), c.getLong(3),
                    c.isNull(4) ? -1 : c.getLong(4), c.isNull(5) ? -1 : c.getLong(5));
        }
        Entry(String id, String name, String mime, long flags, long bytes, long modified) {
            this.id = id; this.name = name; this.mime = mime; this.flags = flags;
            this.bytes = bytes; this.modified = modified;
        }
        boolean directory() { return Document.MIME_TYPE_DIR.equals(mime); }
        boolean supports(long flag) { return (flags & flag) != 0; }
        boolean streamable() { return !directory() && !supports(Document.FLAG_VIRTUAL_DOCUMENT); }
        boolean sameSnapshot(Entry other) {
            return id.equals(other.id) && name.equals(other.name) && mime.equals(other.mime)
                    && bytes == other.bytes && modified == other.modified;
        }
    }

    static final class Location {
        final Uri tree;
        final List<String> ids;
        Location(Uri tree, List<String> ids) { this.tree = tree; this.ids = Collections.unmodifiableList(new ArrayList<>(ids)); }
        String id() { return ids.get(ids.size() - 1); }
        Uri uri() { return document(id()); }
        Uri document(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }
        boolean sameScope(Location other) { return tree.equals(other.tree) && ids.equals(other.ids); }
        boolean sameDirectory(Location other) {
            return tree.getAuthority().equals(other.tree.getAuthority()) && id().equals(other.id());
        }
    }

    static final class Listing {
        final Location location;
        final List<String> names;
        final Entry directory;
        final List<Entry> entries;
        final boolean writable;
        Listing(Location location, List<String> names, Entry directory, Map<String, Entry> entries, boolean writable) {
            this.location = location; this.names = Collections.unmodifiableList(new ArrayList<>(names));
            this.directory = directory; this.entries = Collections.unmodifiableList(new ArrayList<>(entries.values()));
            this.writable = writable;
        }
    }

    enum Action { COPY, MOVE, DELETE }
    enum Outcome { SUCCESS, STOPPED, ERROR }
    static final class Result {
        final Outcome outcome;
        final String message;
        Result(Outcome outcome, String message) { this.outcome = outcome; this.message = message; }
    }
    interface Progress { void update(int done, int total, long copied, long size); }
    static final class Stopped extends IOException {
        Stopped() { }
        Stopped(String message, Throwable cause) { super(message, cause); }
    }
    static final class Control {
        private boolean cancelled, committing;
        synchronized boolean cancel() {
            cancelled = true;
            return !committing;
        }
        synchronized void check() throws Stopped { if (cancelled) throw new Stopped(); }
        synchronized void commit() throws Stopped { check(); committing = true; }
        synchronized void endCommit() { committing = false; }
    }

    static boolean treeUri(Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null
                && DocumentsContract.isTreeUri(uri) && uri.getPathSegments().size() == 2;
    }

    boolean grant(Uri tree, boolean write) {
        if (!treeUri(tree)) return false;
        for (UriPermission permission : resolver.getPersistedUriPermissions()) {
            if (tree.equals(permission.getUri()) && permission.isReadPermission()
                    && (!write || permission.isWritePermission())) return true;
        }
        return false;
    }

    Location root(Uri tree) { return new Location(tree, Collections.singletonList(DocumentsContract.getTreeDocumentId(tree))); }

    void edit(Listing source, Entry item, String value, boolean directory) throws IOException {
        String name = PhoneFileActions.name(value);
        Listing current = load(source.location, false, null);
        if (!current.writable || !source.names.equals(current.names)) throw new IOException("目录或写入授权已改变。");
        for (Entry entry : current.entries) if (nameKey(entry.name).equals(nameKey(name))
                && (item == null || !item.id.equals(entry.id))) throw new IOException("已有同名项，未覆盖。");
        try {
            if (item == null) {
                if (!current.directory.supports(Document.FLAG_DIR_SUPPORTS_CREATE)) throw new IOException("此目录不支持新建。");
                Uri created = DocumentsContract.createDocument(resolver, source.location.uri(),
                        directory ? Document.MIME_TYPE_DIR : "application/octet-stream", name);
                String id = returnedId(created, source.location);
                Entry added = children(source.location.tree, source.location.id(), null).get(id);
                if (added == null || !name.equals(added.name)) throw new IOException("新建结果未确认，请刷新目录检查。");
            } else {
                Entry before = current.entries.stream().filter(e -> e.id.equals(item.id)).findFirst().orElse(null);
                if (before == null || !item.sameSnapshot(before) || !before.supports(Document.FLAG_SUPPORTS_RENAME))
                    throw new IOException("文件已改变或不支持重命名。");
                Uri renamed = DocumentsContract.renameDocument(resolver, source.location.document(item.id), name);
                String id = returnedId(renamed, source.location);
                Entry after = children(source.location.tree, source.location.id(), null).get(id);
                if (after == null || !name.equals(after.name)) throw new IOException("重命名结果未确认，请刷新目录检查。");
            }
        } catch (IOException failure) { throw failure; }
        catch (Exception failure) { throw new IOException("操作结果未确认，请刷新目录检查。", failure); }
    }

    Listing load(Location location, boolean fallback, CancellationSignal signal) throws IOException {
        if (!grant(location.tree, false)) throw new IOException("目录授权已失效，请重新选择文件夹。");
        if (location.ids.isEmpty() || !root(location.tree).id().equals(location.ids.get(0)))
            throw new IOException("目录路径无效。");
        Entry directory = query(location.document(location.ids.get(0)), signal);
        if (!directory.directory()) throw new IOException("授权位置不是目录。");
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        ids.add(directory.id); names.add(directory.name);
        for (int i = 1; i < location.ids.size(); i++) {
            Entry child = children(location.tree, directory.id, signal).get(location.ids.get(i));
            if (child == null || !child.directory() || ids.contains(child.id)) {
                if (!fallback) throw new IOException("原目录已移动或不再可访问，请刷新后重试。");
                break;
            }
            directory = child; ids.add(directory.id); names.add(directory.name);
        }
        Location verified = new Location(location.tree, ids);
        return new Listing(verified, names, directory, children(verified.tree, verified.id(), signal),
                grant(verified.tree, true));
    }

    private Entry query(Uri uri, CancellationSignal signal) throws IOException {
        try (Cursor c = resolver.query(uri, FIELDS, null, null, null, signal)) {
            if (c == null || !c.moveToFirst()) throw new IOException("无法读取目录或文件信息。");
            Entry e = new Entry(c);
            if (!valid(e) || !DocumentsContract.getDocumentId(uri).equals(e.id))
                throw new IOException("提供方返回了不同文件的身份。");
            return e;
        }
    }

    private Map<String, Entry> children(Uri tree, String parentId, CancellationSignal signal) throws IOException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        Map<String, Entry> result = new LinkedHashMap<>();
        try (Cursor c = resolver.query(uri, FIELDS, null, null, null, signal)) {
            if (c == null) throw new IOException("无法读取目录列表。");
            if (c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))
                throw new IOException("提供方仍在加载目录，请稍后刷新。");
            int count = 0;
            while (c.moveToNext()) {
                if (signal != null) signal.throwIfCanceled();
                if (++count > LIMIT) throw new IOException("目录超过 10,000 项，首版无法安全列出全部内容。");
                Entry entry = new Entry(c);
                if (!valid(entry) || parentId.equals(entry.id) || result.put(entry.id, entry) != null)
                    throw new IOException("提供方返回了异常或重复的文件身份。");
            }
        }
        return result;
    }

    private static boolean valid(Entry entry) {
        return entry.id != null && !entry.id.isEmpty() && entry.name != null && !entry.name.isEmpty()
                && entry.mime != null && !entry.mime.isEmpty();
    }

    Result execute(Action action, Listing confirmedSource, List<Entry> selection, Listing confirmedTarget,
                   Control control, Progress progress) {
        int done = 0;
        try {
            control.check();
            Location source = confirmedSource.location;
            Location target = confirmedTarget == null ? null : confirmedTarget.location;
            boolean transfer = action != Action.DELETE;
            if (selection.isEmpty() || selection.size() > SELECTION_LIMIT) throw new IOException("无可操作的选中项。");
            if (transfer && (target == null || source.sameDirectory(target))) throw new IOException("来源与目标目录相同。");
            if (action != Action.COPY && !grant(source.tree, true)) throw new IOException("来源目录没有写入授权。");
            if (transfer && !grant(target.tree, true)) throw new IOException("目标目录没有写入授权。");
            if (action == Action.MOVE && !source.tree.getAuthority().equals(target.tree.getAuthority()))
                throw new IOException("跨提供方不支持移动，可以另行选择复制。");
            Listing from = load(source, false, null);
            Listing to = transfer ? load(target, false, null) : null;
            if (!confirmedSource.names.equals(from.names) || to != null && !confirmedTarget.names.equals(to.names))
                throw new IOException("确认时显示的目录路径已改变，请刷新并重新确认。");
            if (to != null && !to.directory.supports(Document.FLAG_DIR_SUPPORTS_CREATE))
                throw new IOException("提供方不允许向目标目录写入。");
            Set<String> targetNames = new HashSet<>();
            if (to != null) for (Entry entry : to.entries) targetNames.add(nameKey(entry.name));
            Map<String, Entry> present = new LinkedHashMap<>();
            for (Entry entry : from.entries) present.put(entry.id, entry);
            for (Entry item : selection) {
                Entry fresh = present.get(item.id);
                requireItem(action, item, fresh);
                if (transfer && !targetNames.add(nameKey(item.name)))
                    throw new IOException("目标已有同名项：" + label(item.name));
            }
            for (Entry item : selection) {
                control.check();
                Entry fresh = children(source.tree, source.id(), null).get(item.id);
                requireItem(action, item, fresh);
                Map<String, Entry> currentTarget = transfer ? children(target.tree, target.id(), null) : null;
                if (transfer) for (Entry entry : currentTarget.values()) {
                    if (nameKey(item.name).equals(nameKey(entry.name))
                            || source.tree.getAuthority().equals(target.tree.getAuthority()) && item.id.equals(entry.id))
                        throw new IOException("目标已有同名项或同一文件：" + label(item.name));
                }
                progress.update(done, selection.size(), 0, item.bytes);
                if (action == Action.COPY) {
                    copy(source.document(item.id), target, item, currentTarget, control, progress, done, selection.size());
                } else if (action == Action.MOVE) {
                    move(source, target, item, currentTarget, control);
                } else {
                    control.commit();
                    try {
                        if (!DocumentsContract.deleteDocument(resolver, source.document(item.id))
                                || children(source.tree, source.id(), null).containsKey(item.id))
                            throw new IOException("删除结果未确认，请刷新来源目录检查。");
                    } catch (Exception e) {
                        throw new IOException("删除结果未确认，请刷新来源目录检查。", e);
                    } finally { control.endCommit(); }
                }
                done++;
            }
            return new Result(Outcome.SUCCESS, verb(action) + "完成：" + done + " 项。");
        } catch (Stopped stop) {
            String detail = stop.getMessage();
            return new Result(Outcome.STOPPED, "已停止，已完成 " + done + "/" + selection.size() + " 项。"
                    + (detail == null ? "" : "\n" + detail));
        } catch (Exception failure) {
            String reason = failure instanceof IOException ? failure.getMessage() : "提供方拒绝或目录权限已变化。";
            return new Result(Outcome.ERROR, verb(action) + "未全部完成（" + done + "/" + selection.size() + "）：" + reason);
        }
    }

    private static void requireItem(Action action, Entry selected, Entry current) throws IOException {
        if (current == null || !selected.sameSnapshot(current))
            throw new IOException("来源已改变：" + label(selected.name) + "，请刷新后重新选择。");
        if (action == Action.DELETE) {
            if (!current.supports(Document.FLAG_SUPPORTS_DELETE)) throw new IOException("提供方不允许删除所选项。");
        } else if (!current.streamable() || !safeName(current.name)) {
            throw new IOException("首版仅支持复制或移动可读取的普通文件。");
        } else if (action == Action.MOVE && !current.supports(Document.FLAG_SUPPORTS_MOVE)) {
            throw new IOException("此文件的提供方未支持原生移动，可以另行选择复制。");
        }
    }

    private void move(Location source, Location target, Entry item, Map<String, Entry> before, Control control)
            throws IOException {
        control.commit();
        try {
            Uri output = DocumentsContract.moveDocument(resolver, source.document(item.id), source.uri(), target.uri());
            String id = returnedId(output, target);
            Entry moved = children(target.tree, target.id(), null).get(id);
            if (before.containsKey(id) || moved == null || moved.directory() || !item.name.equals(moved.name)
                    || children(source.tree, source.id(), null).containsKey(item.id)) throw new IOException();
        } catch (Exception failure) {
            throw new IOException("系统移动结果未确认。请检查原目录与目标目录，勿重复移动。", failure);
        } finally { control.endCommit(); }
    }

    private void copy(Uri source, Location target, Entry item, Map<String, Entry> before, Control control,
                      Progress progress, int done, int total) throws Exception {
        control.check();
        if (before.size() >= LIMIT) throw new IOException("目标目录已达首版可验证的条目上限。");
        boolean attempted = false;
        String createdName = item.name;
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IOException("无法读取来源文件。");
            control.check();
            attempted = true;
            Uri created = DocumentsContract.createDocument(resolver, target.uri(), item.mime, item.name);
            String id = returnedId(created, target);
            Entry output = children(target.tree, target.id(), null).get(id);
            if (output == null || before.containsKey(id) || id.equals(target.id())
                    || target.tree.getAuthority().equals(source.getAuthority()) && id.equals(item.id))
                throw new IOException("无法确认提供方创建的是独立的新文件。");
            createdName = output.name;
            if (!output.streamable() || !item.name.equals(output.name) || output.bytes > 0)
                throw new IOException("提供方改变了目标文件名或返回了非空文件，未写入。");
            Uri uri = target.document(id);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            long bytes = 0, last = 0;
            control.check();
            try (OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) throw new IOException("无法写入目标文件。");
                int n;
                while ((n = input.read(buffer)) != -1) {
                    control.check();
                    out.write(buffer, 0, n); digest.update(buffer, 0, n); bytes += n;
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (now - last >= 140) { progress.update(done, total, bytes, item.bytes); last = now; }
                }
            }
            if (item.bytes >= 0 && bytes != item.bytes) throw new IOException("源文件长度已改变。");
            progress.update(done, total, bytes, -2);
            control.check();
            try (InputStream check = resolver.openInputStream(uri)) {
                if (check == null) throw new IOException("无法重新读取目标校验。");
                MessageDigest verify = MessageDigest.getInstance("SHA-256");
                long count = 0;
                int n;
                while ((n = check.read(buffer)) != -1) {
                    control.check();
                    count += n;
                    if (count > bytes) throw new IOException("目标长度不匹配。");
                    verify.update(buffer, 0, n);
                }
                if (count != bytes || !MessageDigest.isEqual(digest.digest(), verify.digest()))
                    throw new IOException("目标内容校验失败。");
            }
        } catch (Exception failure) {
            if (!attempted) throw failure;
            // The provider may have created a file before failing. Never delete a URI of uncertain ownership.
            String residual = "原文件保留；请检查目标目录可能留下的「" + label(createdName) + "」。";
            if (failure instanceof Stopped) throw new Stopped(residual, failure);
            String reason = failure instanceof IOException ? failure.getMessage() : "提供方写入或校验失败。";
            throw new IOException(reason + " " + residual, failure);
        }
    }

    private String returnedId(Uri result, Location target) throws IOException {
        if (result == null || !"content".equals(result.getScheme())
                || !target.tree.getAuthority().equals(result.getAuthority())
                || !DocumentsContract.isDocumentUri(context, result)) throw new IOException("未收到有效的目标文件。");
        return DocumentsContract.getDocumentId(result);
    }

    private static String nameKey(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static boolean safeName(String name) {
        return !".".equals(name) && !"..".equals(name) && name.indexOf('/') < 0 && name.indexOf('\\') < 0
                && name.length() <= 255 && name.equals(label(name));
    }

    static String verb(Action action) { return action == Action.COPY ? "复制" : action == Action.MOVE ? "移动" : "删除"; }

    static String label(String value) {
        return UNSAFE_LABEL.matcher(value).replaceAll("�");
    }
}

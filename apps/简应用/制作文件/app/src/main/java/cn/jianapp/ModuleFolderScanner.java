package cn.jianapp;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Bounded SAF reader. It never resolves a document URI to a filesystem path. */
public final class ModuleFolderScanner {
    static final int MAX_CANDIDATES = 128;
    static final long MAX_VALIDATED = 4L * 1024 * 1024 * 1024;
    static final String SCOPE = "支持 ZIP 和 .jianapp，文件夹扫描包含下一层子文件夹。";

    public interface Progress { void update(String text); }

    static final class Cancelled extends IOException {
        private static final long serialVersionUID = 1L;
        Cancelled() { super("已取消扫描"); }
    }

    /** The provider query and the currently open input can both be cancelled. */
    static final class Cancellation implements ModuleBatchLimits.Probe {
        private volatile boolean cancelled;
        private final long deadline = System.nanoTime() + 10L * 60 * 1_000_000_000L;
        final CancellationSignal signal = new CancellationSignal();
        private Closeable active;
        public void check() throws IOException {
            checkCancellation();
            if (System.nanoTime() - deadline >= 0)
                throw new LimitReached("扫描已达 10 分钟，请安装本批后再选择更小的文件夹。");
        }
        void checkCancellation() throws Cancelled {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new Cancelled();
        }
        synchronized void track(Closeable value) throws IOException {
            check();
            active = value;
        }
        synchronized void untrack(Closeable value) { if (active == value) active = null; }
        void cancel() {
            if (cancelled) return;
            cancelled = true;
            // A remote provider may block close/cancel; do not block the main thread.
            Thread closer = new Thread(() -> {
                Closeable value;
                synchronized (this) { value = active; active = null; }
                if (value != null) try { value.close(); } catch (IOException ignored) { }
            }, "module-scan-cancel");
            closer.setDaemon(true);
            closer.start();
            Thread queryCanceller = new Thread(signal::cancel, "module-query-cancel");
            queryCanceller.setDaemon(true);
            queryCanceller.start();
        }
    }

    static final class Entry {
        final String source, id, version, title, problem;
        final ModuleDataStore.Pack pack;
        final File local;
        final String digest;
        final MiniStore.Record reviewed;
        final boolean storage;
        final AuthorSource author;
        final boolean incompatible;
        String installedVersion = "";
        boolean recommended, selected;
        volatile String outcome = "";
        volatile boolean succeeded, failed, skipped;
        Entry(String source, String id, String version, ModuleDataStore.Pack pack,
                boolean incompatible, String problem) {
            this.source = source; this.id = id; this.version = version;
            this.title = id.isEmpty() ? "未识别模块" : ModuleRegistry.title(id);
            this.pack = pack; this.incompatible = incompatible; this.problem = problem;
            local = null; digest = ""; reviewed = null; storage = false; author = null;
        }
        Entry(String source, File local, MiniPackage program, MiniStore.Record current) {
            this.source = source; this.local = local; this.digest = program.hash; this.reviewed = current;
            this.author = AuthorSource.declared(program.info);
            this.id = program.info.id; this.version = Integer.toString(program.info.version);
            this.title = program.info.name; this.storage = program.info.capabilities.contains("storage");
            pack = null; incompatible = false;
            installedVersion = current == null ? "" : Integer.toString(current.version);
            problem = current != null && digest.equals(current.hash) ? "已安装相同版本" : "";
        }
        File archive() { return local != null ? local : pack == null ? null : pack.archive; }
        boolean selectable() {
            return archive() != null && archive().isFile() && problem.isEmpty() && !succeeded;
        }
    }

    static final class Result {
        final List<Entry> entries = new ArrayList<>();
        final List<String> notices = new ArrayList<>();
        int files;
    }

    private static final class LimitReached extends IOException {
        private static final long serialVersionUID = 1L;
        LimitReached(String message) { super(message); }
    }

    private final Context context;
    private final ContentResolver resolver;
    private final File directory;
    private final Cancellation cancellation;
    private final Progress progress;
    private final Result result = new Result();
    private long readBytes, cachedBytes, validatedBytes;
    private int nodes, directories;

    ModuleFolderScanner(Context context, File directory, Cancellation cancellation, Progress progress) {
        this.context = context.getApplicationContext(); this.resolver = context.getContentResolver();
        this.directory = directory; this.cancellation = cancellation; this.progress = progress;
    }

    Result scan(Uri uri, boolean tree) throws Exception {
        cancellation.check();
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("无法准备扫描缓存");
        try {
            if (tree) {
                String rootId = DocumentsContract.getTreeDocumentId(uri);
                scanDirectory(uri, rootId, "", 0, new HashSet<>());
            } else {
                scanFile(uri, displayName(uri), -1);
            }
        } catch (LimitReached e) {
            result.notices.add(e.getMessage());
        }
        return result;
    }

    private void scanDirectory(Uri tree, String documentId, String path, int depth,
            Set<String> visited) throws Exception {
        cancellation.check();
        if (!visited.add(documentId)) return;
        if (++directories > ModuleBatchLimits.MAX_DIRECTORIES) {
            note("仅扫描前 32 个文件夹，其余未扫描。"); return;
        }
        List<String[]> children = new ArrayList<>();
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE};
        try (Cursor cursor = resolver.query(query, columns, null, null, null, cancellation.signal)) {
            if (cursor == null) throw new IOException("文件提供器未返回目录内容");
            while (cursor.moveToNext()) {
                cancellation.check();
                if (++nodes > ModuleBatchLimits.MAX_NODES) throw new LimitReached("已检查 1024 项，其余未扫描；请选择更小的文件夹。");
                String id = cursor.getString(0), rawName = cursor.getString(1), name = clean(rawName);
                String mime = cursor.getString(2);
                if (id == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (depth == 0) children.add(new String[]{id, path + name + "/"});
                    else note("更深层的文件夹未扫描。");
                } else if ((rawName != null && rawName.length() >= 4
                        && rawName.regionMatches(true, rawName.length() - 4, ".zip", 0, 4))
                        || (rawName != null && rawName.toLowerCase(Locale.ROOT).endsWith(".jianapp"))
                        || MiniPackage.MIME.equals(mime) || "application/zip".equals(mime) || "application/x-zip-compressed".equals(mime)) {
                    scanFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), path + name,
                            cursor.isNull(3) ? -1 : cursor.getLong(3));
                }
            }
        } catch (LimitReached | Cancelled e) {
            throw e;
        } catch (Exception e) {
            cancellation.check();
            note((path.isEmpty() ? "所选文件夹" : path) + "：" + readable(e));
        }
        for (String[] child : children) scanDirectory(tree, child[0], child[1], depth + 1, visited);
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{"_display_name"}, null, null, null,
                cancellation.signal)) {
            if (cursor != null && cursor.moveToFirst()) return clean(cursor.getString(0));
        } catch (Exception ignored) { }
        return "所选 ZIP";
    }

    private void scanFile(Uri uri, String source, long declaredSize) throws Exception {
        cancellation.check();
        if (result.files >= ModuleBatchLimits.MAX_ZIPS) throw new LimitReached("已检查 64 个 ZIP，其余未扫描。");
        if (result.entries.size() >= MAX_CANDIDATES) throw new LimitReached("已识别 128 个候选项，其余未扫描。");
        result.files++;
        progress.update("正在检查第 " + result.files + " 个 ZIP：" + source);
        File local = new File(directory, UUID.randomUUID() + ".zip");
        boolean keep = false;
        try {
            if (declaredSize > ModuleBatchLimits.MAX_ARCHIVE) throw new IOException("ZIP 超过 512 MB 限制");
            if (declaredSize > 0) ensureSpace(declaredSize);
            ParcelFileDescriptor descriptor = resolver.openFileDescriptor(uri, "r", cancellation.signal);
            if (descriptor == null) throw new IOException("无法读取此文件");
            try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor)) {
                cancellation.track(input);
                try { copy(input, local, ModuleBatchLimits.MAX_ARCHIVE); }
                finally { cancellation.untrack(input); }
            }
            ModuleBatchLimits.inspect(local, cancellation);
            try (JarFile archive = new JarFile(local, false)) {
                if (archive.getEntry("module.json") != null || archive.getEntry("manifest.json") != null) {
                    Entry item = inspectModule(local, source);
                    result.entries.add(item);
                    keep = item.selectable();
                } else {
                    inspectCollection(archive, source);
                }
            }
        } catch (LimitReached | Cancelled e) {
            throw e;
        } catch (Exception e) {
            cancellation.check();
            result.entries.add(new Entry(source, "", "", null, false, readable(e)));
        } finally {
            if (!keep) discard(local);
        }
    }

    private void inspectCollection(JarFile archive, String source) throws Exception {
        List<JarEntry> nested = new ArrayList<>();
        long nestedBytes = 0;
        int count = 0;
        Enumeration<JarEntry> all = archive.entries();
        // Check the whole collection directory before copying any children.
        while (all.hasMoreElements()) {
            cancellation.check();
            JarEntry entry = all.nextElement();
            if (++count > 64) throw new IOException("合集目录超过 64 项");
            if (entry.isDirectory()) continue;
            String suffix = entry.getName().toLowerCase(Locale.ROOT);
            if (suffix.endsWith(".zip") || suffix.endsWith(".jianapp")) {
                nestedBytes += entry.getSize();
                if (nested.size() >= 16 || nestedBytes > ModuleBatchLimits.MAX_ARCHIVE)
                    throw new IOException("合集最多 16 个模块，内部 ZIP 总计不超过 512 MB");
                nested.add(entry);
            } else if (entry.getSize() > 65536) throw new IOException("合集含有过大的非模块文件");
        }
        if (nested.isEmpty()) throw new IOException("ZIP 内没有简应用数据模块");
        for (JarEntry entry : nested) {
            cancellation.check();
            if (result.entries.size() >= MAX_CANDIDATES) throw new LimitReached("已识别 128 个候选项，其余未扫描。");
            String childSource = source + " › " + clean(entry.getName());
            progress.update("正在检查：" + childSource);
            File child = new File(directory, UUID.randomUUID() + ".zip");
            boolean keep = false;
            try {
                ensureSpace(entry.getSize());
                try (InputStream input = archive.getInputStream(entry)) {
                    long copied = copy(input, child, Math.min(entry.getSize(), ModuleBatchLimits.MAX_ARCHIVE));
                    if (copied != entry.getSize()) throw new IOException("合集内 ZIP 长度不一致");
                }
                Entry item = inspectModule(child, childSource);
                result.entries.add(item);
                keep = item.selectable();
            } catch (LimitReached | Cancelled e) {
                throw e;
            } catch (Exception e) {
                cancellation.check();
                result.entries.add(new Entry(childSource, "", "", null, false, readable(e)));
            } finally {
                if (!keep) discard(child);
            }
        }
    }

    private Entry inspectModule(File archive, String source) throws Exception {
        JSONObject trustedMeta = null;
        try {
            cancellation.check();
            ModuleBatchLimits.inspect(archive, cancellation);
            try (JarFile zip = new JarFile(archive, true)) {
                JarEntry header = zip.getJarEntry("module.json");
                // Never downgrade an official package with a failed signature to a personal module.
                if (header == null && zip.getJarEntry("manifest.json") != null) {
                    if (Build.VERSION.SDK_INT < 28) throw new IOException("个人模块需要 Android 9 或更高版本");
                    if (archive.length() > MiniPackage.MAX) throw new IOException("个人模块不能超过 16 MiB");
                    ensureSpace(archive.length());
                    try (InputStream input = new FileInputStream(archive);
                         MiniPackage program = MiniPackage.stage(context, input, null)) {
                        cancellation.check();
                        MiniStore.Record current = new MiniStore(context).checkShare(program);
                        return new Entry(source, archive, program, current);
                    }
                }
                if (header == null) throw new IOException("未找到模块信息；不支持多层嵌套合集");
                byte[] bytes = ModuleDataStore.read(zip.getInputStream(header), 32768);
                ModuleDataStore.trusted(header, ModuleDataStore.certificates(context));
                validateJsonDepth(bytes);
                trustedMeta = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            }
            ModuleDataStore.Pack pack = ModuleDataStore.header(context, archive);
            // Read signed payloads without expanding to disk. A tampered payload is a damaged row.
            verifyPayload(pack);
            return new Entry(source, pack.id, pack.version, pack, false, "");
        } catch (LimitReached | Cancelled e) {
            throw e;
        } catch (Exception e) {
            cancellation.check();
            String id = trustedMeta == null ? "" : clean(trustedMeta.optString("id"));
            String version = trustedMeta == null ? "" : clean(trustedMeta.optString("version"));
            boolean incompatible = false;
            if (trustedMeta != null) {
                String abi = trustedMeta.optString("abi", "");
                incompatible = trustedMeta.optInt("format", -1) != 1 || !ModuleDataStore.known(id)
                        || trustedMeta.optInt("minHost", Integer.MAX_VALUE) > ModuleRegistry.HOST_VERSION
                        || (!abi.isEmpty() && !Arrays.asList(Build.SUPPORTED_ABIS).contains(abi));
            }
            return new Entry(source, id, version, null, incompatible, readable(e));
        }
    }

    private void verifyPayload(ModuleDataStore.Pack pack) throws Exception {
        Set<String> certificates = ModuleDataStore.certificates(context);
        try (JarFile zip = new JarFile(pack.archive, true)) {
            Enumeration<JarEntry> entries = zip.entries();
            byte[] buffer = new byte[65536];
            long total = 0;
            while (entries.hasMoreElements()) {
                cancellation.check();
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || entry.getName().startsWith("META-INF/")) continue;
                long size = 0;
                try (InputStream input = zip.getInputStream(entry)) {
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        cancellation.check();
                        size += n; total += n; validatedBytes += n;
                        if (size > entry.getSize() || total > ModuleBatchLimits.MAX_EXPANDED)
                            throw new IOException("模块展开长度超过限制");
                        if (validatedBytes > MAX_VALIDATED)
                            throw new LimitReached("本次内容校验已达 4 GB，请分批选择文件夹。");
                    }
                }
                if (size != entry.getSize()) throw new IOException("模块资源长度不一致");
                ModuleDataStore.trusted(entry, certificates);
            }
        }
    }

    private long copy(InputStream input, File target, long maximum) throws IOException {
        long copied = 0;
        long originalLength = target.length();
        long accounted = 0;
        try (OutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[65536];
            int n;
            while (true) {
                cancellation.check();
                n = input.read(buffer);
                if (n == -1) return copied;
                if (copied + n > maximum) throw new IOException("ZIP 大小超过限制");
                if (readBytes + n > ModuleBatchLimits.MAX_BATCH_READ)
                    throw new LimitReached("本次读取已达 2 GB，请分批选择文件夹。");
                ensureSpace(n);
                // Account bytes before write: a disk-full error can partially write a block.
                readBytes += n;
                output.write(buffer, 0, n);
                copied += n; cachedBytes += n; accounted += n;
            }
        } finally {
            cachedBytes = Math.max(0, cachedBytes + target.length() - originalLength - accounted);
        }
    }

    private void ensureSpace(long additional) throws IOException {
        cancellation.check();
        if (additional < 0 || additional > ModuleBatchLimits.MAX_CACHE - cachedBytes)
            throw new LimitReached("扫描缓存已达 1 GB，请安装本批后继续选择。");
        if (directory.getUsableSpace() < additional + ModuleBatchLimits.RESERVE)
            throw new LimitReached("存储空间不足，请清理空间后重试；保留至少 32 MB 可用空间。");
    }

    private void discard(File file) {
        long length = file.length();
        if (file.delete()) cachedBytes = Math.max(0, cachedBytes - length);
    }
    private void note(String text) { if (!result.notices.contains(text)) result.notices.add(text); }
    private static String clean(String value) {
        if (value == null || value.isEmpty()) return "未命名";
        boolean truncated = value.length() > 180;
        String plain = (truncated ? value.substring(0, 180) : value)
                .replaceAll("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]", " ");
        return truncated ? plain + "…" : plain;
    }
    private static void validateJsonDepth(byte[] bytes) throws IOException {
        boolean string = false, escaped = false;
        int depth = 0;
        for (byte value : bytes) {
            if (string) {
                if (escaped) escaped = false;
                else if (value == '\\') escaped = true;
                else if (value == '"') string = false;
            } else if (value == '"') string = true;
            else if (value == '{' || value == '[') {
                if (++depth > 8) throw new IOException("模块信息嵌套过深");
            } else if (value == '}' || value == ']') depth--;
        }
    }
    static String readable(Throwable error) {
        if (error instanceof SecurityException) return "读取授权已失效，或数据包签名无效；请重新选择文件夹或检查 ZIP";
        String text = error.getMessage();
        return text == null || text.trim().isEmpty() ? "文件无法读取或已损坏" : clean(text);
    }
}

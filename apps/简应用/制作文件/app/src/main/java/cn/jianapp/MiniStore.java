// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** Immutable program bytes; the index commits before old packages are discarded. */
final class MiniStore {
    static final Object LOCK = new Object();
    private static final int MAX_APPS = 32, MAX_INDEX_BYTES = 16 * 1024 * 1024;
    static final class Conflict extends IOException { Conflict(String s) { super(s); } }

    static final class Record {
        final MiniPackage.Info info;
        final String hash, source;
        final int version;
        final File file;
        Record(MiniPackage.Info info, String hash, String source, int version, File file) {
            this.info = info; this.hash = hash; this.source = source; this.version = version; this.file = file;
        }
        boolean available() {
            long size = file.length();
            return size > 0 && size <= MiniPackage.MAX && file.isFile();
        }
    }

    static final class Entry {
        final Record current, previous;
        final boolean legacyStorage;
        final String shareSpace;
        Entry(Record current, Record previous, boolean legacyStorage, String shareSpace) {
            this.current = current; this.previous = previous; this.legacyStorage = legacyStorage;
            this.shareSpace = shareSpace;
        }
    }

    record Install(Record record, boolean changed) { }

    private final Context context;
    private final File root, meta;
    MiniStore(Context context) {
        this.context = context.getApplicationContext();
        root = new File(this.context.getNoBackupFilesDir(), "mini-v3/packages");
        meta = new File(root, "index.json");
    }

    private void ensure() throws IOException {
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) throw new IOException("无法建立小应用目录");
    }

    List<Record> list() throws IOException {
        synchronized (LOCK) {
            ArrayList<Record> result = new ArrayList<>();
            for (Entry entry : entries().values()) result.add(entry.current);
            return result;
        }
    }

    Record get(String id) throws IOException {
        Entry entry = entry(id);
        return entry == null ? null : entry.current;
    }

    Entry entry(String id) throws IOException {
        synchronized (LOCK) { return entries().get(id); }
    }

    void imported(String id, int version, String hash) throws IOException {
        synchronized (LOCK) {
            LinkedHashMap<String, Entry> all = entries();
            Entry entry = all.get(id);
            if (entry == null || !entry.legacyStorage || entry.current.version != version
                    || !entry.current.hash.equals(hash)) return;
            all.put(id, new Entry(entry.current, entry.previous, false, entry.shareSpace));
            write(all);
        }
    }

    List<Entry> library() throws IOException {
        synchronized (LOCK) { return new ArrayList<>(entries().values()); }
    }

    // File imports can start at the exported version. A confirmed update must match the
    // exact previous file, even if a rollback has reused the same version number.
    Record checkShare(MiniPackage staged) throws IOException {
        synchronized (PersonalModuleStore.LOCK) {
            if (new PersonalModuleStore(context).get(staged.info.id) != null)
                throw new MiniPackage.Failure("source_conflict", "此标识已用于旧版网页模块，无法覆盖。");
            Record old = get(staged.info.id);
            staged.info.requireRunnable();
            if (old == null) return null;
            if (!"share".equals(old.source))
                throw new MiniPackage.Failure("source_conflict", "此标识已用于 SugarDot 小应用，请从原来源更新。");
            AuthorSource.requireContinuity(old, staged);
            if (old.hash.equals(staged.hash)) { verify(old); return old; }
            if (staged.info.version <= old.version) throw new Conflict("请导入更高版本，或从小应用详情恢复上一版。");
            if (old.info.dataVersion != staged.info.dataVersion)
                throw new MiniPackage.Failure("migration_failed", "数据版本不同，原程序和数据已保留。");
            return old;
        }
    }

    Install importShare(MiniPackage staged, Record reviewed) throws IOException {
        synchronized (PersonalModuleStore.LOCK) {
            synchronized (LOCK) {
                Record current = checkShare(staged);
                if (reviewed == null ? current != null : current == null || current.version != reviewed.version
                        || !current.hash.equals(reviewed.hash))
                    throw new Conflict("确认期间小应用已变化，请重新导入。");
                return commit(staged, "share", reviewed == null ? 0 : reviewed.version, true);
            }
        }
    }

    Install install(MiniPackage staged, String source, int expected, boolean confirmed) throws IOException {
        MiniPackage.require("sugardot".equals(source), "invalid_request", "请从小应用库导入本地文件");
        return commit(staged, source, expected, confirmed);
    }

    private Install commit(MiniPackage staged, String source, int expected, boolean confirmed) throws IOException {
        if (!confirmed) throw new MiniPackage.Failure("confirmation_required", "需要用户确认同一份安装包");
        if (!"share".equals(source) && !"sugardot".equals(source)) throw new MiniPackage.Failure("invalid_request", "安装来源无效");
        staged.info.requireRunnable();
        boolean shared = source.equals("share");
        if (expected < 0 || (!shared && (expected >= 999999 || staged.info.version != expected + 1)))
            throw new Conflict("请核对当前版本和目标版本");
        synchronized (LOCK) {
            LinkedHashMap<String, Entry> all = entries();
            Entry entry = all.get(staged.info.id);
            Record current = entry == null ? null : entry.current;
            if (current != null && !current.source.equals(source))
                throw new MiniPackage.Failure("source_conflict", "同一标识来自不同来源");
            if (current != null && current.hash.equals(staged.hash)) {
                verify(current);
                return new Install(current, false);
            }
            int have = current == null ? 0 : current.version;
            if (current == null && all.size() >= MAX_APPS)
                throw new MiniPackage.Failure("limit_exceeded", "最多保存 32 个小应用");
            if (current != null && current.info.dataVersion != staged.info.dataVersion)
                throw new MiniPackage.Failure("migration_failed", "当前版本没有可用的数据迁移流程，原版本和数据均已保留");
            if (expected != have || staged.info.version <= have || (!shared && staged.info.version != have + 1))
                throw new Conflict("版本已变化，请重新检查");

            String space = "";
            if (shared) {
                space = entry != null ? entry.shareSpace : context.getSharedPreferences("mini-retained", 0)
                        .getString(staged.hash, staged.hash);
                if (!space.matches("[a-f0-9]{64}")) throw new IOException("保存的数据标识无效");
            }
            File target = packageFile(staged.info.id, staged.info.version, staged.hash);
            // Stage files are synced, private and on this filesystem. A rollback can
            // leave the same target as the alternate version, so never truncate it.
            boolean retained = entry != null && entry.previous != null && entry.previous.file.equals(target);
            if (retained) {
                if (!entry.previous.hash.equals(staged.hash)) throw new Conflict("已有不同内容的历史版本");
                verify(entry.previous);
            } else {
                Files.move(staged.file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
            }
            Record updated = new Record(staged.info, staged.hash, source, staged.info.version, target);
            all.put(staged.info.id, new Entry(updated, current, entry != null && entry.legacyStorage, space));
            try { write(all); }
            catch (IOException failure) { if (!retained) target.delete(); throw failure; }
            if (entry != null && entry.previous != null && !retained) entry.previous.file.delete();
            return new Install(updated, true);
        }
    }

    static void verify(Record record) throws IOException {
        MiniPackage.require(record.hash.equals(MiniPackage.hash(record.file, MiniPackage.MAX)),
                "hash_mismatch", "小应用包校验失败，未切换版本");
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(record.file)) {
            MiniPackage.valid(record.info.json.equals(MiniPackage.readManifest(zip))
                    && zip.getEntry(record.info.entry) != null, "程序清单或入口与安装记录不符");
        }
    }

    Record rollback(String id, int expected, String expectedHash) throws IOException {
        synchronized (LOCK) {
            LinkedHashMap<String, Entry> all = entries();
            Entry entry = all.get(id);
            if (entry == null || entry.previous == null || entry.current.version != expected
                    || !entry.current.hash.equals(expectedHash))
                throw new Conflict("小应用已变化，请重新加载");
            if (entry.current.info.dataVersion != entry.previous.info.dataVersion)
                throw new MiniPackage.Failure("migration_failed", "数据版本不同，不能安全恢复旧程序；现有程序和数据均已保留");
            entry.previous.info.requireRunnable();
            verify(entry.previous);
            Entry restored = new Entry(entry.previous, entry.current, entry.legacyStorage, entry.shareSpace);
            all.put(id, restored);
            write(all);
            if (!Objects.equals(AuthorSource.from(entry.current), AuthorSource.from(restored.current)))
                AuthorSource.forget(context, id);
            return restored.current;
        }
    }

    void remove(String id, int expected, String expectedHash) throws IOException {
        synchronized (LOCK) {
            LinkedHashMap<String, Entry> all = entries();
            Entry entry = all.get(id);
            if (entry == null || entry.current.version != expected || !entry.current.hash.equals(expectedHash))
                throw new Conflict("小应用已变化，请重新加载");
            // Reinstalling the same bytes may recover the existing space. A different
            // package merely reusing a removed id must never inherit its contents.
            if ("share".equals(entry.current.source) && !context.getSharedPreferences("mini-retained", 0).edit()
                    .putString(entry.current.hash, entry.shareSpace).commit()) throw new IOException("无法保留本地数据标识");
            all.remove(id);
            write(all);
            AuthorSource.forget(context, id);
            entry.current.file.delete();
            if (entry.previous != null) entry.previous.file.delete();
        }
    }

    private File packageFile(String id, int version, String hash) {
        return new File(root, id + "-" + version + "-" + hash.substring(0, 12) + ".jianapp");
    }

    private LinkedHashMap<String, Entry> entries() throws IOException {
        ensure();
        JSONObject index = read();
        int schema = index.optInt("schemaVersion", 1);
        if (schema != 1 && schema != 2) throw new IOException("小应用目录索引版本不受支持，已停止修改");
        JSONArray items = index.optJSONArray("items");
        if (items == null) {
            if (index.length() == 0) return new LinkedHashMap<>();
            throw new IOException("小应用目录索引格式无效，已停止读取和写入以保护现有记录");
        }
        if (items.length() > MAX_APPS) throw new IOException("小应用目录索引超出容量，已停止修改");
        LinkedHashMap<String, Entry> result = new LinkedHashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) throw new IOException("小应用目录索引记录无效，已停止修改");
            Record current, previous = null;
            try {
                if (item.has("current")) {
                    current = record(item.getJSONObject("current"));
                    if (item.has("previous") && !item.isNull("previous")) previous = record(item.getJSONObject("previous"));
                } else {
                    // Read the original 1.8.0 candidate index and upgrade it on the next successful write.
                    current = record(item);
                }
            } catch (org.json.JSONException corrupt) {
                throw new IOException("小应用目录索引记录损坏，已停止修改", corrupt);
            }
            if (previous != null && (!previous.info.id.equals(current.info.id)
                    || !previous.source.equals(current.source) || previous.file.equals(current.file)))
                throw new IOException("小应用历史版本索引不一致，已停止修改");
            boolean legacy = schema == 1 && !item.has("current") || item.optBoolean("legacyStorage", false);
            String space = "share".equals(current.source) ? item.optString("shareSpace", current.hash) : "";
            if ("share".equals(current.source) && !space.matches("[a-f0-9]{64}"))
                throw new IOException("小应用数据标识损坏，已停止修改");
            if (result.put(current.info.id, new Entry(current, previous, legacy && space.isEmpty(), space)) != null)
                throw new IOException("小应用目录索引含重复标识，已停止修改");
        }
        return result;
    }

    private Record record(JSONObject item) throws IOException {
        try {
            MiniPackage.Info info = new MiniPackage.Info(item.getString("manifest"));
            String id = item.getString("id"), hash = item.getString("hash"), source = item.getString("source");
            int version = item.getInt("version");
            if (!id.equals(info.id) || version != info.version || !hash.matches("[a-f0-9]{64}")
                    || !"share".equals(source) && !"sugardot".equals(source)) throw new IOException();
            File packageFile = packageFile(id, version, hash);
            if (!item.getString("file").equals(packageFile.getName())) throw new IOException();
            File canonicalRoot = root.getCanonicalFile();
            // An unavailable ZIP must not prevent reading the index or restoring a good alternate.
            if (!canonicalRoot.equals(packageFile.getCanonicalFile().getParentFile())) throw new IOException();
            return new Record(info, hash, source, version, packageFile);
        } catch (Exception invalid) {
            throw new IOException("小应用程序或目录索引记录不可用，已停止修改", invalid);
        }
    }

    private JSONObject read() throws IOException {
        File backup = new File(meta.getPath() + ".bak");
        if (!meta.exists() && !backup.exists()) return new JSONObject();
        try (FileInputStream input = new AtomicFile(meta).openRead()) {
            byte[] bytes = new byte[8192];
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            for (int n; (n = input.read(bytes)) != -1;) {
                if (n > MAX_INDEX_BYTES - output.size()) throw new IOException("小应用目录索引超出容量，已停止修改");
                output.write(bytes, 0, n);
            }
            return new JSONObject(new String(output.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (FileNotFoundException absent) {
            if (!meta.exists() && !backup.exists()) return new JSONObject();
            throw new IOException("无法读取小应用目录索引，已停止修改", absent);
        } catch (org.json.JSONException corrupt) {
            throw new IOException("小应用目录索引损坏，已停止修改以保护现有记录", corrupt);
        }
    }

    private void write(LinkedHashMap<String, Entry> entries) throws IOException {
        JSONObject index = new JSONObject();
        JSONArray items = new JSONArray();
        try {
            index.put("schemaVersion", 2);
            for (Entry entry : entries.values()) {
                JSONObject row = new JSONObject().put("current", json(entry.current));
                if (!entry.shareSpace.isEmpty()) row.put("shareSpace", entry.shareSpace);
                if (entry.legacyStorage) row.put("legacyStorage", true);
                if (entry.previous != null) row.put("previous", json(entry.previous));
                items.put(row);
            }
            index.put("items", items);
        } catch (org.json.JSONException invalid) { throw new IOException("无法更新小应用目录索引", invalid); }

        byte[] body = index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (body.length > MAX_INDEX_BYTES) throw new IOException("小应用目录索引容量已满，现有程序和数据均保留");

        AtomicFile atomic = new AtomicFile(meta);
        FileOutputStream output = atomic.startWrite();
        try {
            output.write(body);
            output.getFD().sync();
            atomic.finishWrite(output);
        } catch (IOException failure) {
            atomic.failWrite(output);
            throw failure;
        }
    }

    private static JSONObject json(Record record) throws org.json.JSONException {
        return new JSONObject().put("id", record.info.id).put("name", record.info.name)
                .put("version", record.version).put("dataVersion", record.info.dataVersion)
                .put("manifest", record.info.json).put("hash", record.hash).put("source", record.source)
                .put("file", record.file.getName());
    }
}

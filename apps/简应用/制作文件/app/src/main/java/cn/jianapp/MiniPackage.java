// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.util.JsonReader;
import android.util.JsonToken;
import org.json.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.io.StringReader;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** A verified immutable ZIP. The host never extracts user-supplied file names. */
final class MiniPackage implements AutoCloseable {
    static final String MIME = "application/vnd.jian.miniapp+zip";
    static final int MAX = 16 << 20, EXPANDED = 32 << 20, FILES = 256, MANIFEST = 65536;
    static final List<String> CAPS = List.of("storage", "network", "file.pick", "file.save", "image.pick",
            "camera", "scan", "location", "clipboard.read", "clipboard.write", "vibrate", "notify",
            "share", "media", "jian", "tasks", "ai");
    /** Capabilities the current web runner can actually provide without a native bridge. */
    static final List<String> SUPPORTED_CAPS = List.of("storage");
    static class Failure extends IOException {
        final String code;
        Failure(String code, String message) { super(message); this.code = code; }
    }
    static void require(boolean ok, String code, String message) throws Failure {
        if (!ok) throw new Failure(code, message);
    }
    static void valid(boolean ok, String message) throws Failure { require(ok, "invalid_package", message); }
    static File directory(Context c) throws IOException {
        File directory = new File(c.getNoBackupFilesDir(), "mini-v3");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException();
        return directory;
    }
    static final class Info {
        final String id, name, entry, icon, category, json;
        final int version, dataVersion;
        final Set<String> files, pages, capabilities, domains;
        final JSONObject migration;
        Info(String json) throws Exception {
            this.json = json;
            validateJson(json);
            JSONTokener reader = new JSONTokener(json);
            JSONObject m = (JSONObject)reader.nextValue();
            valid(reader.nextClean() == 0 && number(m, "schema") == 3, "请使用第 3 版清单");
            id = string(m, "id", 48); name = string(m, "name", 40);
            valid(PersonalModule.validId(id), "小应用标识不正确");
            version = number(m, "version"); dataVersion = number(m, "dataVersion");
            entry = string(m, "entry", 180);
            icon = m.has("icon") ? string(m, "icon", 180) : "";
            category = m.has("category") ? string(m, "category", 16) : "其他";
            files = items(m, "files"); pages = items(m, "pages");
            capabilities = items(m, "capabilities"); domains = items(m, "domains");
            valid(files.size() <= FILES && files.containsAll(pages) && pages.contains(entry), "请声明入口和所有页面");
            valid(icon.isEmpty() || (files.contains(icon) && icon.endsWith(".png")), "图标必须是包内 PNG");
            for (String path : files) {
                valid(pathOk(path) && !path.equals("manifest.json") && !path.equals("__jian.js") &&
                        path.matches("(?i).+\\.(html?|css|js|mjs|json|txt|csv|png|webp|jpe?g|gif|svg|ico|woff2?|ttf|mp3|wav|ogg|m4a|mp4|webm|vtt)"), "不支持此资源路径或类型");
                valid(pages.contains(path) == path.matches("(?i).*\\.html?"), "网页须在 pages 中声明");
            }
            require(CAPS.containsAll(capabilities), "unsupported_capability", "含当前版本不支持的能力");
            for (String host : domains) valid(host.length() <= 180 && host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.[a-z]{2,63}"), "请填写完整域名");
            valid(domains.size() <= 24 && (capabilities.contains("network") == !domains.isEmpty()), "联网须同时声明域名和能力");
            migration = m.has("migration") ? m.getJSONObject("migration") : null;
            if (migration != null) {
                valid(number(migration,"from") == dataVersion - 1 && number(migration,"to") == dataVersion, "迁移版本不正确");
                JSONObject rename = migration.getJSONObject("rename");
                valid(rename.length() <= 128, "迁移项过多");
                Set<String> targets = new HashSet<>();
                for (Iterator<String> it = rename.keys(); it.hasNext();) {
                    String from = it.next(), to = string(rename, from, 128);
                    valid(key(from) && key(to) && targets.add(to) && !rename.has(to), "迁移键冲突");
                }
            }
        }
        // 1.8.0 accepted declarations which the offline runner cannot provide.
        // Keep their metadata readable so one such package cannot hide the library.
        boolean runnable() { return SUPPORTED_CAPS.containsAll(capabilities); }

        void requireRunnable() throws Failure {
            require(runnable(), "unsupported_capability", "此小应用需要当前版本暂不支持的功能");
        }

        static void validateJson(String json) throws IOException {
            valid(json.getBytes(StandardCharsets.UTF_8).length <= MANIFEST, "清单太大");
            JsonReader reader = new JsonReader(new StringReader(json));
            reader.setLenient(false);
            int[] nodes = {0};
            readJsonValue(reader, 0, nodes);
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("清单有多余内容");
        }
        private static void readJsonValue(JsonReader reader, int depth, int[] nodes) throws IOException {
            if (++nodes[0] > 4096 || depth > 16) throw new IOException("清单结构过大");
            switch (reader.peek()) {
                case BEGIN_OBJECT:
                    reader.beginObject();
                    HashSet<String> keys = new HashSet<>();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        if (!keys.add(key)) throw new IOException("清单字段重复");
                        readJsonValue(reader, depth + 1, nodes);
                    }
                    reader.endObject();
                    return;
                case BEGIN_ARRAY:
                    reader.beginArray();
                    while (reader.hasNext()) readJsonValue(reader, depth + 1, nodes);
                    reader.endArray();
                    return;
                case STRING:
                    if (reader.nextString().length() > MANIFEST) throw new IOException("清单字符串过长");
                    return;
                case NUMBER:
                    reader.nextString();
                    return;
                case BOOLEAN:
                    reader.nextBoolean();
                    return;
                case NULL:
                    reader.nextNull();
                    return;
                default:
                    throw new IOException("清单 JSON 格式无效");
            }
        }
        static boolean key(String s) { return s != null && s.length() <= 128 && !s.isEmpty() && !s.matches("(?s).*[\\p{Cc}].*"); }
        private static int number(JSONObject m, String key) throws Exception {
            Object n = m.get(key); valid(n instanceof Integer && (int)n > 0 && (int)n <= 999999, "版本须为正整数"); return (int)n;
        }
        private static String string(JSONObject m, String key, int max) throws Exception {
            Object obj = m.get(key); valid(obj instanceof String, "清单字段类型不正确");
            String s = (String)obj;
            valid(!s.trim().isEmpty() && s.length() <= max && !s.matches("(?s).*[\\p{Cc}\\p{Cf}].*"), "清单字段无效"); return s;
        }
        private static Set<String> items(JSONObject m, String name) throws Exception {
            JSONArray a = m.has(name) ? m.getJSONArray(name) : new JSONArray();
            Set<String> values = new LinkedHashSet<>();
            for (int i=0; i<a.length(); i++) valid(a.get(i) instanceof String && values.add(a.getString(i)), "清单中有重复或无效条目");
            return Collections.unmodifiableSet(values);
        }
    }
    final Info info;
    final String hash;
    final File file;
    private MiniPackage(File file, String hash, Info info) { this.file=file; this.hash=hash; this.info=info; }
    public void close() { file.delete(); }
    static String readManifest(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry("manifest.json");
        valid(entry != null && !entry.isDirectory(), "包内清单缺失");
        try (InputStream input = zip.getInputStream(entry)) {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(PersonalModule.read(input, MANIFEST))).toString();
        }
    }

    static boolean pathOk(String path) {
        if (path == null || path.length() > 180 || !path.matches("[a-zA-Z0-9_./-]+")) return false;
        for (String part : path.split("/",-1)) if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        return true;
    }
    static String hash(File file, long maximum) throws IOException {
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16384];
            long total = 0;
            for (int n; (n = input.read(buffer)) != -1;) {
                require(n <= maximum - total, "limit_exceeded", "小应用包超过容量");
                total += n;
                digest.update(buffer, 0, n);
            }
        }
        StringBuilder value = new StringBuilder(64);
        for (byte b : digest.digest()) value.append(String.format(Locale.ROOT, "%02x", b & 255));
        return value.toString();
    }

    static MiniPackage stage(Context c, InputStream input, String expectedHash) throws IOException {
        File file = File.createTempFile("stage-", ".part", directory(c));
        boolean done = false;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16384];
            try (FileOutputStream out = new FileOutputStream(file)) {
                int total = 0;
                for (int n; (n = input.read(buffer)) != -1;) {
                    require((total += n) <= MAX, "limit_exceeded", "安装包不能超过 16 MiB");
                    out.write(buffer,0,n); digest.update(buffer,0,n);
                }
                out.getFD().sync();
            }
            String hash = String.format(Locale.ROOT, "%064x", new java.math.BigInteger(1,digest.digest()));
            require(expectedHash == null || hash.equals(expectedHash), "hash_mismatch", "文件校验不一致");
            Info info;
            try (ZipFile zip = new ZipFile(file)) {
                HashSet<String> entries = new HashSet<>();
                int expanded=0, count=0;
                byte[] manifest = null;
                Enumeration<? extends ZipEntry> all = zip.entries();
                while (all.hasMoreElements()) {
                    ZipEntry e = all.nextElement(); String path = e.getName();
                    require(++count <= FILES*2+1, "limit_exceeded", "条目太多");
                    if (e.isDirectory()) { valid(pathOk(path.substring(0,path.length()-1)) && e.getSize()==0,"目录无效"); continue; }
                    valid(pathOk(path) && entries.add(path), "资源路径重复或无效");
                    require(entries.size() <= FILES+1 && e.getSize() >= 0 && e.getSize() <= EXPANDED-expanded,
                            "limit_exceeded", "资源超出容量");
                    boolean meta = path.equals("manifest.json");
                    if (meta) require(e.getSize() <= MANIFEST, "limit_exceeded", "清单太大");
                    ByteArrayOutputStream out = meta ? new ByteArrayOutputStream() : null;
                    CRC32 crc = new CRC32(); int size = 0;
                    try (InputStream in = zip.getInputStream(e)) {
                        for (int n; (n=in.read(buffer)) != -1;) {
                            valid((size+=n) <= e.getSize(), "资源大小不符");
                            crc.update(buffer,0,n); if (out!=null) out.write(buffer,0,n);
                        }
                    }
                    expanded += size;
                    valid(size == e.getSize() && crc.getValue() == e.getCrc(), "文件已损坏");
                    if (meta) manifest=out.toByteArray();
                }
                valid(manifest!=null && entries.remove("manifest.json"), "缺少 manifest.json");
                info = new Info(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(manifest)).toString());
                info.requireRunnable();
                valid(entries.equals(info.files), "资源与清单不一致");
                AuthorSource.verifyPackage(info, zip);
                for (String page : info.pages) {
                    long size = zip.getEntry(page).getSize(); valid(size > 0 && size <= 2*1024*1024, "网页为空或超过 2 MiB");
                }
                if (!info.icon.isEmpty()) {
                    BitmapFactory.Options opts = new BitmapFactory.Options(); opts.inJustDecodeBounds = true;
                    try (InputStream in = zip.getInputStream(zip.getEntry(info.icon))) { BitmapFactory.decodeStream(in,null,opts); }
                    valid("image/png".equals(opts.outMimeType) && opts.outWidth>0 && opts.outHeight>0 && opts.outWidth<=1024 && opts.outHeight<=1024,"图标尺寸或格式无效");
                }
            }
            done = true; return new MiniPackage(file,hash,info);
        } catch (Failure f) { throw f; }
        catch (Exception e) { throw new Failure("invalid_package", "安装包损坏或清单无效"); }
        finally { if (!done) file.delete(); }
    }
}

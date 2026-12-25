package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** Versions only: WebView data is in its separate profile and is never overwritten by this store. */
final class PersonalModuleStore {
    static final Object LOCK = new Object();
    private final File dir;

    PersonalModuleStore(Context context) {
        this(new File(context.getFilesDir(), "web-modules-v2"));
    }
    PersonalModuleStore(File dir) { this.dir = dir; }

    private static final class Entry {
        final PersonalModule current, previous;
        Entry(PersonalModule current, PersonalModule previous) { this.current = current; this.previous = previous; }
    }

    List<String> ids() throws IOException {
        synchronized (LOCK) {
            TreeSet<String> result = new TreeSet<>();
            if (!dir.exists()) return new ArrayList<>();
            String[] files = dir.list();
            if (files == null) throw new IOException("无法读取模块列表");
            for (String name : files) {
                if (name.endsWith(".bak")) name = name.substring(0, name.length() - 4);
                if (!name.endsWith(".json")) continue;
                String id = name.substring(0, name.length() - 5);
                if (PersonalModule.validId(id)) result.add(id);
            }
            return new ArrayList<>(result);
        }
    }

    PersonalModule get(String id) throws IOException {
        synchronized (LOCK) {
            Entry e = load(id); return e == null ? null : e.current;
        }
    }

    boolean canRollback(String id) throws IOException {
        synchronized (LOCK) { Entry e = load(id); return e != null && e.previous != null; }
    }

    record Summary(String id, String name, int version, boolean canRollback) { }

    Summary summary(String id) throws IOException {
        synchronized (LOCK) {
            Entry entry = load(id);
            return entry == null ? null : new Summary(id, entry.current.name, entry.current.version, entry.previous != null);
        }
    }

    boolean save(PersonalModule module, int expected) throws IOException {
        synchronized (LOCK) {
            if (expected < 0 || expected >= 999999 || module.version != expected + 1) throw new Conflict();
            Entry e = load(module.id);
            if (e != null && Arrays.equals(e.current.bytes(), module.bytes())) return false;
            if ((e == null ? 0 : e.current.version) != expected) throw new Conflict();
            if (e == null && ids().size() >= 32) throw new IOException("最多保存 32 个网页模块");
            write(module.id, new Entry(module, e == null ? null : e.current));
            return true;
        }
    }

    void rollback(String id, int expected) throws IOException {
        synchronized (LOCK) {
            Entry e = load(id);
            if (e == null || e.previous == null || e.current.version != expected || expected >= 999999) throw new Conflict();
            write(id, new Entry(e.previous.revision(expected + 1), e.current));
        }
    }

    void remove(String id, int expected) throws IOException {
        synchronized (LOCK) {
            Entry e = load(id);
            if (e == null || e.current.version != expected) throw new Conflict();
            file(id).delete();
            if (ids().contains(id)) throw new IOException("模块未移除");
        }
    }

    static final class Conflict extends IOException { Conflict() { super("模块已变化，请重新加载"); } }

    private Entry load(String id) throws IOException {
        try (FileInputStream in = file(id).openRead()) {
            JSONObject json = new JSONObject(new String(PersonalModule.read(in, PersonalModule.MAX_BYTES * 2 + 128), StandardCharsets.UTF_8));
            PersonalModule current = PersonalModule.parse(json.getJSONObject("current").toString().getBytes(StandardCharsets.UTF_8));
            JSONObject previousJson = json.optJSONObject("previous");
            PersonalModule previous = previousJson == null ? null : PersonalModule.parse(previousJson.toString().getBytes(StandardCharsets.UTF_8));
            if (!id.equals(current.id) || (previous != null && !id.equals(previous.id))) throw new IOException("模块 ID 与记录不一致");
            return new Entry(current, previous);
        } catch (FileNotFoundException missing) {
            if (ids().contains(id)) throw new IOException("无法读取已保存模块", missing);
            return null;
        } catch (JSONException invalid) { throw new IOException("模块记录已损坏", invalid); }
    }

    private void write(String id, Entry e) throws IOException {
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法建立模块目录");
        final byte[] body;
        try {
            JSONObject entry = new JSONObject().put("current", new JSONObject(e.current.json()));
            if (e.previous != null) entry.put("previous", new JSONObject(e.previous.json()));
            body = entry.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException invalid) { throw new IOException("无法保存模块", invalid); }
        AtomicFile file = file(id);
        FileOutputStream out = file.startWrite();
        try { out.write(body); out.getFD().sync(); file.finishWrite(out); }
        catch (IOException failed) { file.failWrite(out); throw failed; }
        Entry saved = load(id);
        if (saved == null || !Arrays.equals(e.current.bytes(), saved.current.bytes())) throw new IOException("未核实保存结果");
    }

    private AtomicFile file(String id) throws IOException {
        if (!PersonalModule.validId(id)) throw new IOException("模块 ID 无效");
        return new AtomicFile(new File(dir, id + ".json"));
    }
}

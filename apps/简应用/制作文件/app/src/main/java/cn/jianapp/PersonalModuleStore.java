package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

final class PersonalModuleStore {
    private static final int MAX_MODULES = 32;
    private final File directory;

    PersonalModuleStore(Context context) {
        directory = new File(context.getFilesDir(), "personal-modules-v1");
    }

    List<String> ids() throws IOException {
        if (!directory.exists()) return new ArrayList<>();
        String[] files = directory.list();
        if (files == null) throw new IOException("无法读取模块列表。");
        Set<String> ids = new TreeSet<>();
        for (String name : files) {
            // AtomicFile may have a legacy backup to recover, even if the base file is missing.
            if (name.endsWith(".bak")) name = name.substring(0, name.length() - 4);
            if (!name.endsWith(".json")) continue;
            String id = name.substring(0, name.length() - 5);
            if (PersonalModule.validId(id)) ids.add(id);
        }
        return new ArrayList<>(ids);
    }

    PersonalModule get(String id) throws IOException {
        try (FileInputStream in = file(id).openRead()) {
            PersonalModule module = PersonalModule.parse(PersonalModule.read(in, PersonalModule.MAX_BYTES));
            if (!id.equals(module.id)) throw new IOException("模块 ID 与存储记录不匹配。");
            return module;
        } catch (FileNotFoundException missing) {
            if (ids().contains(id)) throw new IOException("无法读取已保存的模块。", missing);
            return null;
        }
    }

    void save(PersonalModule module, byte[] data, Integer expectedVersion) throws IOException {
        PersonalModule current = get(module.id);
        if (expectedVersion == null ? current != null : current == null || current.version != expectedVersion) {
            throw new IOException("模块已发生变化，请重新导入。");
        }
        if (current != null && current.version >= module.version) throw new IOException("更新版本必须高于已安装版本。");
        if (current == null && ids().size() >= MAX_MODULES) throw new IOException("最多保存 32 个模块，请先移除一个。");
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("无法创建模块目录。");
        AtomicFile file = file(module.id);
        FileOutputStream out = file.startWrite();
        try {
            out.write(data);
            out.getFD().sync();
            file.finishWrite(out);
        } catch (IOException failure) {
            file.failWrite(out);
            throw new IOException("保存模块失败，请检查可用空间。", failure);
        }
        PersonalModule saved = get(module.id);
        if (saved == null || saved.version != module.version) throw new IOException("保存模块失败，请检查可用空间。");
    }

    void remove(String id) throws IOException {
        file(id).delete();
        if (ids().contains(id)) throw new IOException("无法移除模块，请重试。");
    }

    private AtomicFile file(String id) throws IOException {
        if (!PersonalModule.validId(id)) throw new IOException("模块 ID 无效。");
        return new AtomicFile(new File(directory, id + ".json"));
    }
}

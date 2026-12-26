// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only official data packs go through this installer. */
final class ModuleUpdater {
    private ModuleUpdater() {}
    private static final String WEBSITE = "https://jian.sugardot.top/updates/modules.json";

    record Available(ModuleUpdateFeed.Release release, String installed) {}

    static List<Available> check(Context c) throws IOException {
        ModuleUpdateFeed feed;
        try { feed = read(WEBSITE); }
        catch (IOException unavailable) { feed = read(ModuleUpdateFeed.URL); }
        List<Available> results = new ArrayList<>();
        for (ModuleUpdateFeed.Release r : feed.releases.values()) {
            if (r.minHost > ModuleRegistry.HOST_VERSION || !ModuleDataStore.installed(c, r.id)) continue;
            var meta = ModuleDataStore.metadata(c, r.id);
            String old = meta.optString("version", "");
            if (old.isEmpty()) throw new IOException("无法读取已安装模块的版本。");
            if (r.versionCode > meta.optLong("versionCode", 0) && compare(r.version, old) > 0)
                results.add(new Available(r, old));
        }
        return results;
    }

    private static ModuleUpdateFeed read(String url) throws IOException {
        HttpURLConnection h = AppUpdater.open(url, true);
        try (InputStream input = h.getInputStream()) {
            return ModuleUpdateFeed.parse(new String(PersonalModule.read(input, 256 * 1024), StandardCharsets.UTF_8));
        } finally { h.disconnect(); }
    }

    static ModuleUpdates.Pending download(Context c, Available item) throws Exception {
        File dir = new File(c.getCacheDir(), "module-updates/install-" + UUID.randomUUID());
        if (!dir.mkdirs()) throw new IOException("无法准备更新缓存。");
        File file = new File(dir, "module.zip");
        ModuleUpdateFeed.Release release = item.release;
        try {
            HttpURLConnection h = AppUpdater.open(release.url, false);
            try (InputStream in = h.getInputStream(); FileOutputStream out = new FileOutputStream(file)) {
                long total = 0;
                byte[] buffer = new byte[32768];
                for (int n; (n = in.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    if ((total += n) > release.size) throw new IOException("模块包超出清单大小。");
                    out.write(buffer, 0, n);
                }
                if (total != release.size) throw new IOException("模块包下载不完整。");
            } finally { h.disconnect(); }
            if (!release.sha256.equals(MiniPackage.hash(file, release.size)))
                throw new IOException("模块摘要不匹配。");
            ModuleDataStore.Pack pack = ModuleDataStore.header(c, file);
            if (!pack.id.equals(release.id) || !pack.version.equals(release.version)
                    || pack.meta.getLong("versionCode") != release.versionCode
                    || pack.meta.getLong("minHost") != release.minHost)
                throw new IOException("模块版本与清单不一致。");
            if (c.getFilesDir().getUsableSpace() < pack.bytes + ModuleBatchLimits.RESERVE)
                throw new IOException("可用空间不足。");
            return new ModuleUpdates.Pending() {
                public String message() { return "已核对官方签名和文件摘要。安装后可能需要重启简应用。"; }
                public void install() throws Exception { ModuleDataStore.installIfCurrent(c, pack, item.installed); }
                public void close() { ModuleDataStore.erase(dir); }
            };
        } catch (Exception failure) { ModuleDataStore.erase(dir); throw failure; }
    }

    private static int compare(String a, String b) throws IOException {
        if (!a.matches("[0-9]{1,9}(\\.[0-9]{1,9}){2}") || !b.matches("[0-9]{1,9}(\\.[0-9]{1,9}){2}"))
            throw new IOException("模块版本无效。");
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < 3; i++) {
            int result = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (result != 0) return result;
        }
        return 0;
    }
}

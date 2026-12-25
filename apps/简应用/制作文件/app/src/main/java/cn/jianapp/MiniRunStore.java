// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Provider-process journal for cross-process schema-3 execution receipts. */
final class MiniRunStore {
    private static final Object LOCK = new Object();
    private static final int MAX_RUNS = 256, MAX_BYTES = 512 * 1024;
    private final AtomicFile file;

    MiniRunStore(Context context) {
        file = new AtomicFile(new File(context.getNoBackupFilesDir(), "mini-v3/runs.json"));
    }

    JSONObject get(String runId) throws IOException {
        if (!uuid(runId)) throw new MiniPackage.Failure("invalid_request", "运行编号无效");
        synchronized (LOCK) {
            JSONArray all = read();
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.optJSONObject(i);
                if (item != null && runId.equals(item.optString("runId"))) return item;
            }
            return null;
        }
    }

    void create(String runId, String id, int version, boolean preview) throws IOException {
        save(runId, id, version, preview, "pending", "等待打开");
    }

    void update(String runId, String id, int version, boolean preview, String state, String detail) throws IOException {
        if (!("starting".equals(state) || "ready".equals(state) || "error".equals(state) || "closed".equals(state)))
            throw new MiniPackage.Failure("invalid_request", "运行状态无效");
        save(runId, id, version, preview, state, detail);
    }

    private void save(String runId, String id, int version, boolean preview, String state, String detail) throws IOException {
        if (!uuid(runId) || !PersonalModule.validId(id) || version < 1)
            throw new MiniPackage.Failure("invalid_request", "运行回执格式无效");
        synchronized (LOCK) {
            JSONArray old = read(), updated = new JSONArray();
            long now = System.currentTimeMillis();
            JSONObject replacement = null;
            boolean found = false;
            try {
                for (int i = 0; i < old.length(); i++) {
                    JSONObject item = old.optJSONObject(i);
                    if (item == null || !uuid(item.optString("runId")))
                        throw new IOException("小应用运行记录损坏，已停止修改");
                    if (runId.equals(item.optString("runId"))) {
                        found = true;
                        if (!id.equals(item.optString("id")) || version != item.optInt("version")
                                || preview != item.optBoolean("preview")) throw new IOException("运行记录信息不一致");
                        String previous = item.optString("state");
                        if ("error".equals(previous) || "closed".equals(previous) || state.equals(previous)
                                || "pending".equals(state) || ("starting".equals(state) && !"pending".equals(previous))) return;
                        replacement = item.put("state", state)
                                .put("detail", safeDetail(detail)).put("updatedAt", now);
                        continue;
                    }
                    updated.put(item);
                }
                if (!found && !"pending".equals(state)) throw new MiniPackage.Failure("not_found", "运行记录已过期");
                if (!found) replacement = new JSONObject().put("runId", runId).put("id", id)
                        .put("version", version).put("preview", preview).put("state", state)
                        .put("detail", safeDetail(detail)).put("updatedAt", now);
                updated.put(replacement);
            } catch (org.json.JSONException invalid) { throw new IOException("无法保存小应用运行记录", invalid); }

            // Every changed receipt is appended. Eviction is independent of wall-clock changes.
            while (updated.length() > MAX_RUNS) updated.remove(0);
            try { write(updated); }
            catch (org.json.JSONException invalid) { throw new IOException("无法编码小应用运行记录", invalid); }
        }
    }

    private JSONArray read() throws IOException {
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile().getPath() + ".bak").exists()) return new JSONArray();
        try (FileInputStream input = file.openRead()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1;) {
                if (n > MAX_BYTES - bytes.size()) throw new IOException("小应用运行记录超出容量，已停止修改");
                bytes.write(buffer, 0, n);
            }
            JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            if (root.optInt("schemaVersion") != 1 || !(root.opt("items") instanceof JSONArray)) throw new IOException();
            return root.getJSONArray("items");
        } catch (FileNotFoundException missing) {
            throw new IOException("小应用运行记录暂不可读，已停止修改", missing);
        } catch (org.json.JSONException corrupt) {
            throw new IOException("小应用运行记录损坏，已停止修改", corrupt);
        }
    }

    private void write(JSONArray items) throws IOException, org.json.JSONException {
        byte[] data = new JSONObject().put("schemaVersion", 1).put("items", items)
                .toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IOException("小应用运行记录超出容量");
        File parent = file.getBaseFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) throw new IOException("无法建立运行记录目录");
        FileOutputStream output = file.startWrite();
        try {
            output.write(data);
            output.getFD().sync();
            file.finishWrite(output);
        } catch (IOException failure) {
            file.failWrite(output);
            throw failure;
        }
    }

    private static boolean uuid(String value) {
        try { return value != null && UUID.fromString(value).toString().equals(value); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    private static String safeDetail(String detail) {
        if (detail == null) return "";
        StringBuilder safe = new StringBuilder(Math.min(160, detail.length()));
        for (int i = 0; i < detail.length() && safe.length() < 160; i++) {
            char c = detail.charAt(i);
            if (!Character.isISOControl(c)) safe.append(c);
        }
        return safe.toString();
    }
}

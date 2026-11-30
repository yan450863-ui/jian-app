// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.content.Context;
import android.net.Uri;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Small journal. No source credentials/passwords, no automatic replay of interrupted writes. */
final class ArchiveTaskStore {
    private final AtomicFile file;
    ArchiveTaskStore(Context context) { file = new AtomicFile(new File(context.getFilesDir(), "archive-tasks.json")); }

    List<ArchiveTasks.Task> read() throws IOException {
        ArrayList<ArchiveTasks.Task> tasks = new ArrayList<>();
        if (!file.getBaseFile().exists() && !new File(file.getBaseFile() + ".bak").exists()) return tasks;
        try (FileInputStream in = file.openRead()) {
            if (in.getChannel().size() > 512 * 1024) throw new IOException("任务记录过大，未读取旧记录");
            byte[] bytes = new byte[(int) in.getChannel().size()];
            int offset = 0, n;
            while (offset < bytes.length && (n = in.read(bytes, offset, bytes.length - offset)) > 0) offset += n;
            if (offset != bytes.length) throw new IOException("任务记录未完整读取");
            JSONArray entries = new JSONObject(new String(bytes, StandardCharsets.UTF_8)).getJSONArray("tasks");
            for (int i = 0; i < entries.length() && i < 24; i++) {
                JSONObject item = entries.getJSONObject(i);
                String id = item.getString("id");
                if (!id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) continue;
                ArchiveTasks.Task task = new ArchiveTasks.Task(id, ArchiveTasks.Operation.valueOf(item.getString("operation")),
                        item.optString("name", "压缩任务"), item.optLong("created"));
                task.state = ArchiveTasks.State.valueOf(item.getString("state"));
                task.centerOwned = item.optBoolean("centerOwned", false);
                task.message = item.optString("message");
                task.output = item.has("output") ? Uri.parse(item.getString("output")) : null;
                task.outputMime = item.optString("mime", "application/octet-stream");
                task.recoveryTree = item.has("targetTree") ? Uri.parse(item.getString("targetTree")) : null;
                task.bytes = item.optLong("bytes"); task.total = item.optLong("total", -1);
                task.entries = item.optInt("entries");
                if (task.active()) {
                    task.state = ArchiveTasks.State.INTERRUPTED;
                    if (task.output == null && task.recoveryTree != null) {
                        task.output = task.recoveryTree;
                        task.outputMime = android.provider.DocumentsContract.Document.MIME_TYPE_DIR;
                    }
                    task.message = "上次任务已中断，未自动重试。" + (task.output == null ? "请重新选择来源。"
                            : task.operation == ArchiveTasks.Operation.EXTRACT
                            ? "请检查目标中的不完整输出（解压目录：解压-" + task.id + "），再重新操作。"
                            : "未自动删除目标；目标中可能留有空文件或不完整归档，请检查后重新操作。");
                }
                tasks.add(task);
            }
        } catch (org.json.JSONException | IllegalArgumentException e) {
            throw new IOException("无法读取旧任务记录；原文件和输出均未删除", e);
        }
        return tasks;
    }

    void write(List<ArchiveTasks.Task> tasks) throws IOException {
        FileOutputStream out = null;
        try {
            JSONArray entries = new JSONArray();
            for (ArchiveTasks.Task task : tasks) {
                JSONObject item = new JSONObject().put("id", task.id).put("operation", task.operation.name())
                        .put("name", task.name).put("created", task.created).put("state", task.state.name())
                        .put("message", task.message).put("bytes", task.bytes).put("total", task.total)
                        .put("entries", task.entries).put("mime", task.outputMime).put("centerOwned", task.centerOwned);
                if (task.output != null) item.put("output", task.output.toString());
                if (task.recoveryTree != null) item.put("targetTree", task.recoveryTree.toString());
                entries.put(item);
            }
            byte[] bytes = new JSONObject().put("version", 1).put("tasks", entries).toString().getBytes(StandardCharsets.UTF_8);
            out = file.startWrite(); out.write(bytes); file.finishWrite(out);
        } catch (org.json.JSONException | IOException | RuntimeException error) {
            if (out != null) file.failWrite(out);
            throw new IOException("无法保存任务记录，请检查可用空间", error);
        }
    }
}

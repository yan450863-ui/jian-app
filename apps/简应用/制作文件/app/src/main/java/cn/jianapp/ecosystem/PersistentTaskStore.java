package cn.jianapp.ecosystem;

import android.content.Context;
import android.util.AtomicFile;

import cn.jianapp.contract.CallerIdentity;
import cn.jianapp.contract.ErrorCode;
import cn.jianapp.contract.RequestValidator;
import cn.jianapp.contract.TaskSnapshot;
import cn.jianapp.contract.TaskState;
import cn.jianapp.contract.TaskStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Atomic, private task metadata only. Never persists source URLs, headers, cookies or input URIs. */
final class PersistentTaskStore implements TaskStore {
    private static final int MAX_RECORD_BYTES = 128 * 1024;
    private static final int MAX_TASKS = 4096;
    private final File directory;
    private final Map<String, TaskSnapshot> records = new LinkedHashMap<>();

    PersistentTaskStore(Context context) {
        directory = new File(context.getNoBackupFilesDir(), "ecosystem-tasks-v1");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Task directory unavailable");
        File[] files = directory.listFiles();
        if (files == null) throw new IllegalStateException("Task directory unreadable");
        java.util.Set<String> names = new java.util.HashSet<>();
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".bak")) name = name.substring(0, name.length() - 4);
            if (name.matches("[a-f0-9-]{36}\\.json")) names.add(name);
        }
        if (names.size() > MAX_TASKS) throw new IllegalStateException("Task store full");
        for (String name : names) {
            AtomicFile file = new AtomicFile(new File(directory, name));
            try (FileInputStream input = file.openRead()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] block = new byte[8192];
                int read;
                while ((read = input.read(block)) != -1) {
                    if (buffer.size() + read > MAX_RECORD_BYTES) throw new IllegalStateException("Oversized task record");
                    buffer.write(block, 0, read);
                }
                byte[] bytes = buffer.toByteArray();
                TaskSnapshot task = decode(new JSONObject(new String(bytes, StandardCharsets.UTF_8)));
                if (!name.equals(task.taskId + ".json")) throw new IllegalStateException("Task record mismatch");
                records.put(task.taskId, task);
            } catch (Exception invalid) {
                // Fail closed: skipping a damaged record could replay an accepted request.
                throw new IllegalStateException("Task metadata needs recovery");
            }
        }
    }

    @Override public synchronized TaskSnapshot get(String taskId) { return records.get(taskId); }

    @Override public synchronized TaskSnapshot find(CallerIdentity owner, String requestId) {
        for (TaskSnapshot task : records.values()) {
            if (owner.equals(task.owner) && requestId.equals(task.requestId)) return task;
        }
        return null;
    }

    @Override public synchronized List<TaskSnapshot> all() { return new ArrayList<>(records.values()); }

    @Override public synchronized void save(TaskSnapshot task) {
        if (task.taskId == null || !task.taskId.matches("[a-f0-9-]{36}") || task.owner == null
                || task.fingerprint == null || !RequestValidator.validResult(task.result)) {
            throw new IllegalArgumentException("Invalid task metadata");
        }
        if (!records.containsKey(task.taskId) && records.size() >= MAX_TASKS) {
            throw new IllegalStateException("Task store full");
        }
        AtomicFile file = new AtomicFile(new File(directory, task.taskId + ".json"));
        FileOutputStream stream = null;
        try {
            byte[] bytes = encode(task).toString().getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_RECORD_BYTES) throw new IllegalStateException("Task record too large");
            stream = file.startWrite();
            stream.write(bytes);
            file.finishWrite(stream);
            records.put(task.taskId, task);
        } catch (Exception failure) {
            if (stream != null) file.failWrite(stream);
            throw new IllegalStateException("Task metadata could not be saved");
        }
    }

    private static JSONObject encode(TaskSnapshot task) throws Exception {
        return new JSONObject().put("format", 1).put("taskId", task.taskId)
                .put("requestId", task.requestId).put("capabilityId", task.capabilityId)
                .put("ownerPackage", task.owner.packageName).put("ownerUid", task.owner.uid)
                .put("fingerprint", task.fingerprint).put("state", task.state.name())
                .put("progress", task.progress).put("errorCode", task.errorCode.name())
                .put("message", task.message).put("backendTaskId", task.backendTaskId)
                .put("result", new JSONObject(task.result)).put("createdAt", task.createdAt)
                .put("updatedAt", task.updatedAt)
                .put("retainsInputUntilConsumerRelease", task.retainsInputUntilConsumerRelease);
    }

    private static TaskSnapshot decode(JSONObject json) throws Exception {
        if (json.getInt("format") != 1) throw new IllegalArgumentException("Unknown task format");
        JSONObject result = json.getJSONObject("result");
        Map<String, String> fields = new LinkedHashMap<>();
        java.util.Iterator<String> keys = result.keys();
        while (keys.hasNext()) {
            String key = keys.next(); fields.put(key, result.getString(key));
        }
        if (!RequestValidator.validResult(fields)) throw new IllegalArgumentException("Invalid result");
        TaskState state = TaskState.valueOf(json.getString("state"));
        ErrorCode error = ErrorCode.valueOf(json.getString("errorCode"));
        int progress = json.getInt("progress");
        if (progress < -1 || progress > 100 || ((state == TaskState.FAILED) == (error == ErrorCode.OK))) {
            throw new IllegalArgumentException("Invalid state");
        }
        boolean retained = TaskSnapshot.legacyInputRetention(json.getString("capabilityId"));
        if (json.has("retainsInputUntilConsumerRelease")) {
            Object value = json.get("retainsInputUntilConsumerRelease");
            if (!(value instanceof Boolean)) throw new IllegalArgumentException("Invalid input lifecycle");
            retained = (Boolean) value;
        }
        return new TaskSnapshot(json.getString("taskId"), json.getString("requestId"),
                json.getString("capabilityId"), new CallerIdentity(json.getString("ownerPackage"),
                json.getInt("ownerUid")), json.getString("fingerprint"), state,
                progress, error, json.getString("message"),
                json.has("backendTaskId") ? json.getString("backendTaskId") : null,
                fields, json.getLong("createdAt"), json.getLong("updatedAt"), retained);
    }
}

// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import cn.jianapp.archive.core.ArchiveEngine;
import cn.jianapp.contract.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Real archive jobs; resources come from host UI or individually authorized automation references. */
public final class ArchiveCapabilityHandler implements CapabilityHandler {
    public static final String CREATE = "archive.create", EXTRACT = "archive.extract";
    private final ArchiveTasks tasks;
    private final String capabilityId;

    public ArchiveCapabilityHandler(Context context, String capabilityId) {
        if (!CREATE.equals(capabilityId) && !EXTRACT.equals(capabilityId)) throw new IllegalArgumentException();
        tasks = ArchiveTasks.get(context); this.capabilityId = capabilityId;
    }

    public static Capability capability(String id, boolean ready) {
        boolean create = CREATE.equals(id);
        if (!create && !EXTRACT.equals(id)) throw new IllegalArgumentException();
        CapabilitySpec spec = new CapabilitySpec(id, create ? "创建归档" : "解压归档",
                create ? "把已授权来源压缩到所选目录的新文件，保留来源。加密归档请使用原页面。"
                        : "把未加密归档提取到所选目录的新子目录，保留来源与失败时已产生的输出。",
                CapabilitySpec.Completion.BACKGROUND_RESULT,
                Arrays.asList(CapabilitySpec.Effect.READ_INPUT, CapabilitySpec.Effect.CREATE_OUTPUT),
                new ResourceSpec(create ? 256 : 1, create, true, true),
                create ? new ParameterSpec[]{ParameterSpec.choice("format", "归档格式", true, Arrays.asList("zip", "7z")),
                        ParameterSpec.fileName("fileName", "新归档名称", true)} : new ParameterSpec[0]);
        return new Capability(id, "module.archive", 1, 1, 1, ready,
                ready ? "" : "归档任务记录恢复中", Collections.singletonList("content"),
                Collections.singletonList("*/*"), true, spec);
    }

    @Override public TaskUpdate start(String taskId, Request request) {
        if (!capabilityId.equals(request.capabilityId) || !RequestValidator.validInput(request, capability(capabilityId, true)))
            return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "归档资源或参数无效。");
        try {
            ResourceSet refs = request.resources;
            Uri target = Uri.parse(refs.targetTree);
            if (!DocumentsContract.isTreeUri(target)) return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "请选择目标文件夹。");
            Uri tree = refs.sourceTree == null ? null : Uri.parse(refs.sourceTree);
            if (tree != null && !DocumentsContract.isTreeUri(tree)) return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "来源目录无效。");
            List<Uri> sources = new ArrayList<>();
            for (String source : refs.sources) sources.add(Uri.parse(source));
            boolean create = CREATE.equals(capabilityId);
            ArchiveEngine.Format format = "7z".equals(request.parameters.get("format")) ? ArchiveEngine.Format.SEVEN_Z : ArchiveEngine.Format.ZIP;
            String id = tasks.submitAuthorized(taskId, create ? ArchiveTasks.Operation.CREATE : ArchiveTasks.Operation.EXTRACT,
                    sources, tree, target, request.parameters.get("fileName"), format);
            return update(tasks.get(id));
        } catch (IllegalArgumentException invalid) {
            return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "归档名称、来源或目标无效，尚未写入。");
        } catch (IllegalStateException busy) {
            return TaskUpdate.failed(ErrorCode.CAPABILITY_UNAVAILABLE, "归档任务正在运行或记录不可用，尚未写入。");
        }
    }

    @Override public TaskUpdate status(TaskSnapshot previous) { return update(resolve(previous)); }
    @Override public TaskUpdate cancel(TaskSnapshot previous) {
        ArchiveTasks.Snapshot task = resolve(previous);
        if (task != null && task.active() && !tasks.requestCancel(task.id)) {
            task = tasks.get(task.id);
            if (task != null && task.active()) throw new UnsupportedOperationException("Archive is finishing its commit");
        }
        return update(task == null ? null : tasks.get(task.id)); // Only worker confirmation becomes CANCELLED.
    }
    private ArchiveTasks.Snapshot resolve(TaskSnapshot previous) {
        ArchiveTasks.Snapshot task = tasks.get(previous.taskId);
        return task != null && task.centerOwned ? task : null;
    }

    public static TaskUpdate update(ArchiveTasks.Snapshot task) {
        if (task == null) return TaskUpdate.failed(ErrorCode.TASK_NOT_FOUND, "归档记录不可用；未自动重做，请检查目标。");
        TaskState state = switch (task.state) {
            case QUEUED -> TaskState.ACCEPTED;
            case RUNNING -> TaskState.RUNNING;
            case SUCCEEDED -> TaskState.COMPLETED;
            case CANCELLED -> TaskState.CANCELLED;
            case FAILED, INTERRUPTED -> TaskState.FAILED;
        };
        Map<String, String> result = new LinkedHashMap<>();
        if (state == TaskState.COMPLETED && task.output != null) {
            result.put("uri", task.output.toString()); result.put("mimeType", task.outputMime);
        }
        // Failed/partial target locations remain in the archive UI; never present them as completed files.
        int progress = state == TaskState.COMPLETED ? 100 : -1;
        return new TaskUpdate(state, progress, state == TaskState.FAILED ? ErrorCode.TASK_FAILED : ErrorCode.OK,
                task.message.length() > 256 ? task.message.substring(0, 256) : task.message, task.id, result);
    }
}

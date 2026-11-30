package cn.jianapp.contract;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Single host instance serializes enqueue/query/cancel; handlers must not block on work. */
public final class CapabilityDispatcher {
    private final CapabilityRegistry registry;
    private final TaskStore store;

    public CapabilityDispatcher(CapabilityRegistry registry, TaskStore store) {
        this.registry = registry;
        this.store = store;
    }

    public synchronized Response dispatch(CallerIdentity caller, Request request) {
        String requestId = request == null ? null : request.requestId;
        if (caller == null) return Response.error(0, requestId, ErrorCode.UNAUTHORIZED, "需要可信调用方");
        if (!RequestValidator.validEnvelope(request)) {
            return Response.error(0, null, ErrorCode.INVALID_REQUEST, "请求格式无效");
        }
        int version = Protocol.negotiate(request.protocolMin, request.protocolMax);
        if (version == 0) return Response.error(0, requestId, ErrorCode.INCOMPATIBLE_VERSION, "协议版本不兼容");
        try {
            if (Protocol.LIST.equals(request.method)) {
                return new Response(version, requestId, ErrorCode.OK, "", registry.list(), null);
            }
            if (Protocol.STATUS.equals(request.method) || Protocol.CANCEL.equals(request.method)) {
                return existing(caller, request, version);
            }
            if (Protocol.START.equals(request.method)) {
                TaskSnapshot prior = store.find(caller, requestId);
                if (prior != null) {
                    if (!fingerprint(request).equals(prior.fingerprint)) {
                        return Response.error(version, requestId, ErrorCode.REQUEST_CONFLICT, "请求编号已用于不同任务");
                    }
                    return ok(version, requestId, prior);
                }
            }
            CapabilityRegistry.Entry entry = registry.get(request.capabilityId);
            if (entry == null) return Response.error(version, requestId, ErrorCode.MODULE_NOT_INSTALLED, "能力尚未安装或接入");
            if (Protocol.GET.equals(request.method)) {
                return new Response(version, requestId, ErrorCode.OK, "", Collections.singletonList(entry.capability), null);
            }
            Response blocked = checkAvailable(entry, request, version, null);
            if (blocked != null) return blocked;
            if (!RequestValidator.validInput(request, entry.capability)) {
                return Response.error(version, requestId, ErrorCode.INVALID_INPUT, "输入或参数无效");
            }
            String fingerprint = fingerprint(request);
            long now = System.currentTimeMillis();
            TaskSnapshot accepted = new TaskSnapshot(UUID.randomUUID().toString(), requestId,
                    request.capabilityId, caller, fingerprint, TaskState.ACCEPTED, -1,
                    ErrorCode.OK, "", null, null, now, now,
                    entry.capability.specification.requiresInput
                            && entry.capability.specification.completion == CapabilitySpec.Completion.INTERACTIVE_HANDOFF);
            store.save(accepted); // Must be durable BEFORE invoking the backend.
            TaskUpdate update;
            try {
                update = checked(entry.handler.start(accepted.taskId, request));
            } catch (Exception failure) {
                // Enqueue may already have happened. Keep ACCEPTED and recover via status(taskId).
                return new Response(version, requestId, ErrorCode.INTERNAL_ERROR,
                        "启动结果尚未确认，请查询任务状态", null, accepted);
            }
            return saveUpdate(version, requestId, accepted, update);
        } catch (RuntimeException storageOrAdapterFailure) {
            // Never return exception messages: they may contain a URL, credentials or private paths.
            return Response.error(version, requestId, ErrorCode.INTERNAL_ERROR, "能力中心暂时无法完成请求");
        }
    }

    private Response existing(CallerIdentity caller, Request request, int version) {
        TaskSnapshot task = store.get(request.taskId);
        if (task == null) return Response.error(version, request.requestId, ErrorCode.TASK_NOT_FOUND, "任务不存在");
        if (!caller.equals(task.owner)) return Response.error(version, request.requestId, ErrorCode.TASK_NOT_OWNED, "无权访问该任务");
        if (!request.capabilityId.equals(task.capabilityId)) {
            return Response.error(version, request.requestId, ErrorCode.INVALID_REQUEST, "任务能力不匹配");
        }
        CapabilityRegistry.Entry entry = registry.get(task.capabilityId);
        if (entry == null) {
            return new Response(version, request.requestId, ErrorCode.MODULE_NOT_INSTALLED,
                    "模块已卸载，保留最后任务状态", null, task);
        }
        if (task.state.terminal()) return ok(version, request.requestId, task);
        Response blocked = checkAvailable(entry, request, version, task);
        if (blocked != null) return blocked;
        if (Protocol.CANCEL.equals(request.method) && !entry.capability.supportsCancellation) {
            return new Response(version, request.requestId, ErrorCode.CANCEL_NOT_SUPPORTED, "该能力不支持取消", null, task);
        }
        try {
            TaskUpdate update = checked(Protocol.CANCEL.equals(request.method)
                    ? entry.handler.cancel(task) : entry.handler.status(task));
            return saveUpdate(version, request.requestId, task, update);
        } catch (UnsupportedOperationException unsupported) {
            return new Response(version, request.requestId,
                    Protocol.CANCEL.equals(request.method) ? ErrorCode.CANCEL_NOT_SUPPORTED : ErrorCode.INTERNAL_ERROR,
                    Protocol.CANCEL.equals(request.method) ? "当前任务阶段不支持取消" : "模块尚未确认任务状态，请稍后查询",
                    null, task);
        } catch (Exception failure) {
            return new Response(version, request.requestId, ErrorCode.INTERNAL_ERROR,
                    "模块尚未确认任务状态，请稍后查询", null, task);
        }
    }

    private Response checkAvailable(CapabilityRegistry.Entry entry, Request request, int version, TaskSnapshot task) {
        int min = Math.max(request.protocolMin, Math.max(Protocol.MIN_VERSION, entry.capability.protocolMin));
        int max = Math.min(request.protocolMax, Math.min(Protocol.MAX_VERSION, entry.capability.protocolMax));
        if (min > max) return new Response(version, request.requestId, ErrorCode.INCOMPATIBLE_VERSION,
                "模块协议版本不兼容", null, task);
        if (!entry.capability.available) return new Response(version, request.requestId,
                ErrorCode.CAPABILITY_UNAVAILABLE, "能力暂不可用", null, task);
        return null;
    }

    private Response saveUpdate(int version, String requestId, TaskSnapshot task, TaskUpdate update) {
        TaskSnapshot next = task.update(update, System.currentTimeMillis());
        try { store.save(next); }
        catch (RuntimeException storageFailure) {
            return new Response(version, requestId, ErrorCode.INTERNAL_ERROR,
                    "任务状态未保存，请稍后查询", null, task);
        }
        return ok(version, requestId, next);
    }

    private static TaskUpdate checked(TaskUpdate update) {
        if (update == null || !RequestValidator.validResult(update.result)
                || update.message.length() > 256
                || (update.backendTaskId != null && update.backendTaskId.length() > 256)) {
            throw new IllegalArgumentException("Invalid backend update");
        }
        return update;
    }

    private static Response ok(int version, String requestId, TaskSnapshot task) {
        return new Response(version, requestId, ErrorCode.OK, "", null, task);
    }

    /** Current task leases for the module install/uninstall bridge. Does not mutate module resources. */
    public synchronized boolean hasActiveTasks(String capabilityId) {
        for (TaskSnapshot task : store.all()) {
            if (task.capabilityId.equals(capabilityId) && !task.state.terminal()) return true;
        }
        return false;
    }

    public synchronized List<TaskSnapshot> activeTasks() {
        List<TaskSnapshot> values = new ArrayList<>();
        for (TaskSnapshot task : store.all()) if (!task.state.terminal()) values.add(task);
        return Collections.unmodifiableList(values);
    }

    private static String fingerprint(Request request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            add(digest, request.capabilityId);
            add(digest, request.input);
            add(digest, request.mimeType);
            for (Map.Entry<String, String> entry : new TreeMap<>(request.parameters).entrySet()) {
                add(digest, entry.getKey()); add(digest, entry.getValue());
            }
            // Do not change fingerprints of existing single-input tasks during upgrades.
            if (request.resources != null) {
                add(digest, "resources:v1");
                add(digest, Integer.toString(request.resources.sources.size()));
                for (String source : request.resources.sources) add(digest, source);
                add(digest, request.resources.sourceTree);
                add(digest, request.resources.targetTree);
            }
            StringBuilder hex = new StringBuilder();
            for (byte value : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static void add(MessageDigest digest, String value) {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        int length = value == null ? -1 : bytes.length;
        digest.update(new byte[]{(byte)(length >>> 24), (byte)(length >>> 16), (byte)(length >>> 8), (byte)length});
        digest.update(bytes);
    }
}

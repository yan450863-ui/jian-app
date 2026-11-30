package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Response {
    public final int protocolVersion;
    public final String requestId;
    public final ErrorCode errorCode;
    public final String message;
    public final List<Capability> capabilities;
    public final TaskSnapshot task;

    public Response(int protocolVersion, String requestId, ErrorCode errorCode, String message,
                    List<Capability> capabilities, TaskSnapshot task) {
        this.protocolVersion = protocolVersion;
        this.requestId = requestId;
        this.errorCode = errorCode;
        this.message = message == null ? "" : message;
        this.capabilities = Collections.unmodifiableList(capabilities == null
                ? new ArrayList<>() : new ArrayList<>(capabilities));
        // Response is also used in-process: strip private metadata before any caller sees it.
        this.task = task == null ? null : new TaskSnapshot(task.taskId, task.requestId,
                task.capabilityId, null, null, task.state, task.progress, task.errorCode,
                task.message, null, task.result, task.createdAt, task.updatedAt, false);
    }

    public static Response error(int version, String requestId, ErrorCode error, String message) {
        return new Response(version, requestId, error, message, null, null);
    }
}

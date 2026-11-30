package cn.jianapp.contract;

import java.util.Map;

/** Handler output. backendTaskId is private metadata and is never sent to the caller. */
public final class TaskUpdate {
    public final TaskState state;
    public final int progress;
    public final ErrorCode errorCode;
    public final String message;
    public final String backendTaskId;
    public final Map<String, String> result;

    public TaskUpdate(TaskState state, int progress, ErrorCode errorCode, String message,
                      String backendTaskId, Map<String, String> result) {
        if (state == null || progress < -1 || progress > 100 || errorCode == null
                || (state == TaskState.FAILED && errorCode == ErrorCode.OK)
                || (state != TaskState.FAILED && errorCode != ErrorCode.OK)) {
            throw new IllegalArgumentException("Invalid task update");
        }
        this.state = state;
        this.progress = progress;
        this.errorCode = errorCode;
        this.message = message == null ? "" : message;
        this.backendTaskId = backendTaskId;
        this.result = Request.immutable(result);
    }

    public static TaskUpdate running(String backendTaskId, int progress) {
        return new TaskUpdate(TaskState.RUNNING, progress, ErrorCode.OK, "", backendTaskId, null);
    }

    public static TaskUpdate completed(Map<String, String> result) {
        return new TaskUpdate(TaskState.COMPLETED, 100, ErrorCode.OK, "", null, result);
    }

    public static TaskUpdate failed(ErrorCode error, String message) {
        return new TaskUpdate(TaskState.FAILED, -1, error, message, null, null);
    }

    public static TaskUpdate cancelled() {
        return new TaskUpdate(TaskState.CANCELLED, -1, ErrorCode.OK, "", null, null);
    }
}

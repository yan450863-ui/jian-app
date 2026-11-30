package cn.jianapp;

import android.content.Context;
import cn.jianapp.contract.*;

/** Register only behind A's authenticated gateway / explicit host user confirmation. */
public final class VideoConvertHandler implements CapabilityHandler {
    private final VideoConversions tasks;
    public VideoConvertHandler(Context context) { tasks = VideoConversions.get(context); }
    @Override public TaskUpdate start(String taskId, Request request) { return tasks.start(taskId, request); }
    @Override public TaskUpdate status(TaskSnapshot previous) {
        // RUNNING must not regress to ACCEPTED while this process restores its own records.
        return tasks.isRestored() ? tasks.status(previous.taskId) : unchanged(previous);
    }
    @Override public TaskUpdate cancel(TaskSnapshot previous) {
        tasks.cancel(previous.taskId);
        // Cancellation is acknowledged only after the worker and native sessions stop.
        return status(previous);
    }
    private static TaskUpdate unchanged(TaskSnapshot previous) {
        return new TaskUpdate(previous.state, previous.progress, previous.errorCode, previous.message,
                previous.backendTaskId, previous.result);
    }
}

package cn.jianapp;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import cn.jianapp.contract.Capability;
import cn.jianapp.contract.CapabilityHandler;
import cn.jianapp.contract.ErrorCode;
import cn.jianapp.contract.Protocol;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.RequestValidator;
import cn.jianapp.contract.TaskSnapshot;
import cn.jianapp.contract.TaskUpdate;

/**
 * Adapter for {@code file.view}. It records the handoff before opening the UI,
 * so process death in the small side-effect window is reported as uncertain
 * instead of replaying or claiming a successful launch.
 */
public final class ViewerCapabilityHandler implements CapabilityHandler {
    private static final String PREFS = "module-viewer-handoffs-v1";
    private static final String PREFIX = "task.";
    private static final String STATE = ".state";
    private static final String TIME = ".time";
    private static final String ERROR = ".error";
    private static final String PREPARED = "PREPARED";
    private static final String COMPLETED = "COMPLETED";
    private static final String FAILED = "FAILED";
    private static final int MAX_HISTORY = 128;

    private static final String UNCERTAIN =
            "查看器交接状态无法确认，请返回来源应用重新打开文件。";
    private static final String OPEN_FAILED =
            "无法打开文件查看界面，请检查文件读取授权后重试。";

    private final Activity activity;

    public ViewerCapabilityHandler(Activity activity) {
        if (activity == null) throw new IllegalArgumentException("Activity required");
        this.activity = activity;
    }

    public static Capability capability() {
        return new Capability(
                Protocol.FILE_VIEW,
                "module.viewer",
                1,
                Protocol.MIN_VERSION,
                Protocol.MAX_VERSION,
                true,
                "",
                Collections.singletonList("content"),
                Arrays.asList(
                        "text/*",
                        "image/*",
                        "application/pdf",
                        "application/json",
                        "application/xml",
                        "application/xhtml+xml",
                        "application/*+json",
                        "application/*+xml",
                        "application/javascript",
                        "application/x-javascript",
                        "application/x-yaml",
                        "application/zip",
                        "application/x-zip-compressed",
                        "application/java-archive",
                        "application/vnd.android.package-archive",
                        "application/x-tar",
                        "application/gzip",
                        "application/x-gzip",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                        "application/vnd.oasis.opendocument.text",
                        "application/vnd.oasis.opendocument.spreadsheet",
                        "application/vnd.oasis.opendocument.presentation",
                        "application/octet-stream"),
                false);
    }

    @Override
    public TaskUpdate start(String taskId, Request request) throws Exception {
        requireTaskId(taskId);
        if (request == null || !Protocol.START.equals(request.method)
                || !Protocol.FILE_VIEW.equals(request.capabilityId)
                || !RequestValidator.validInput(request, capability())) {
            throw new IllegalArgumentException("Invalid file.view request");
        }
        Uri uri = Uri.parse(request.input);
        if (!"content".equalsIgnoreCase(uri.getScheme())
                || uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
            throw new IllegalArgumentException("Only content URIs are accepted");
        }

        SharedPreferences preferences = preferences();
        String prior = preferences.getString(stateKey(taskId), null);
        if (COMPLETED.equals(prior)) return completed();
        if (FAILED.equals(prior)) return storedFailure(preferences, taskId);
        if (PREPARED.equals(prior)) return TaskUpdate.failed(ErrorCode.INTERNAL_ERROR, UNCERTAIN);
        if (prior != null) return TaskUpdate.failed(ErrorCode.INTERNAL_ERROR, UNCERTAIN);

        SharedPreferences.Editor prepare = preferences.edit();
        pruneOldest(prepare, preferences);
        writeState(prepare, taskId, PREPARED, ErrorCode.OK, System.currentTimeMillis());
        commitOrThrow(prepare);

        try {
            activity.startActivity(ViewerEntry.intent(activity, uri, request.mimeType, taskId));
        } catch (RuntimeException launchFailure) {
            SharedPreferences.Editor failed = preferences.edit();
            writeState(failed, taskId, FAILED, ErrorCode.TASK_FAILED, System.currentTimeMillis());
            // The host will persist the returned terminal state even if this local
            // best-effort record cannot be written. Never retry the side effect.
            failed.commit();
            return TaskUpdate.failed(ErrorCode.TASK_FAILED, OPEN_FAILED);
        }

        SharedPreferences.Editor complete = preferences.edit();
        writeState(complete, taskId, COMPLETED, ErrorCode.OK, System.currentTimeMillis());
        // Do not claim completion if the durable post-handoff marker failed.
        // The PREPARED record makes a later status report an uncertain handoff.
        commitOrThrow(complete);
        return completed();
    }

    @Override
    public TaskUpdate status(TaskSnapshot previous) throws Exception {
        if (previous == null) throw new IllegalArgumentException("Task required");
        requireTaskId(previous.taskId);
        if (!Protocol.FILE_VIEW.equals(previous.capabilityId)) {
            throw new IllegalArgumentException("Task is not file.view");
        }

        SharedPreferences preferences = preferences();
        String state = preferences.getString(stateKey(previous.taskId), null);
        if (COMPLETED.equals(state)) return completed();
        if (FAILED.equals(state)) return storedFailure(preferences, previous.taskId);

        ErrorCode error = state == null ? ErrorCode.TASK_FAILED : ErrorCode.INTERNAL_ERROR;
        SharedPreferences.Editor failed = preferences.edit();
        writeState(failed, previous.taskId, FAILED, error, System.currentTimeMillis());
        commitOrThrow(failed);
        return TaskUpdate.failed(error, state == null
                ? "查看器未完成文件交接，请重新打开文件。"
                : UNCERTAIN);
    }

    @Override
    public TaskUpdate cancel(TaskSnapshot previous) {
        // capability() advertises supportsCancellation=false, so the dispatcher
        // rejects cancel before this adapter is called.
        throw new UnsupportedOperationException("file.view handoff is not cancellable");
    }

    private SharedPreferences preferences() {
        return activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
    }

    private static TaskUpdate completed() {
        return TaskUpdate.completed(Collections.<String, String>emptyMap());
    }

    private static TaskUpdate storedFailure(SharedPreferences preferences, String taskId) {
        ErrorCode error;
        try {
            error = ErrorCode.valueOf(preferences.getString(errorKey(taskId),
                    ErrorCode.TASK_FAILED.name()));
        } catch (IllegalArgumentException invalid) {
            error = ErrorCode.TASK_FAILED;
        }
        if (error == ErrorCode.OK) error = ErrorCode.TASK_FAILED;
        return TaskUpdate.failed(error, error == ErrorCode.INTERNAL_ERROR ? UNCERTAIN : OPEN_FAILED);
    }

    private static void writeState(
            SharedPreferences.Editor editor,
            String taskId,
            String state,
            ErrorCode error,
            long now) {
        editor.putString(stateKey(taskId), state);
        editor.putLong(timeKey(taskId), now);
        if (FAILED.equals(state)) editor.putString(errorKey(taskId), error.name());
        else editor.remove(errorKey(taskId));
    }

    private static void pruneOldest(
            SharedPreferences.Editor editor,
            SharedPreferences preferences) {
        ArrayList<String> taskIds = new ArrayList<>();
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(PREFIX) && key.endsWith(STATE)) {
                String taskId = key.substring(PREFIX.length(), key.length() - STATE.length());
                if (!taskId.isEmpty()) taskIds.add(taskId);
            }
        }
        // Leave room for the new record. Terminal task history is bounded because
        // terminal dispatcher entries do not need the backend again.
        int excess = taskIds.size() - (MAX_HISTORY - 1);
        if (excess <= 0) return;
        taskIds.sort(Comparator.comparingLong(
                taskId -> preferences.getLong(timeKey(taskId), 0L)));
        for (int index = 0; index < excess; index++) {
            String taskId = taskIds.get(index);
            editor.remove(stateKey(taskId));
            editor.remove(timeKey(taskId));
            editor.remove(errorKey(taskId));
        }
    }

    private static void commitOrThrow(SharedPreferences.Editor editor) throws IOException {
        if (!editor.commit()) throw new IOException("Unable to persist viewer handoff state");
    }

    private static void requireTaskId(String taskId) {
        if (!ViewerEntry.validTaskId(taskId)) {
            throw new IllegalArgumentException("Invalid task id");
        }
    }

    private static String stateKey(String taskId) {
        return PREFIX + taskId + STATE;
    }

    private static String timeKey(String taskId) {
        return PREFIX + taskId + TIME;
    }

    private static String errorKey(String taskId) {
        return PREFIX + taskId + ERROR;
    }
}

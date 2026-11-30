// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import cn.jianapp.contract.*;

/** Durable UI handoff, preserving legacy state keys and uncertainty until the consumer closes. */
public abstract class PersistentHandoffHandler implements CapabilityHandler {
    private static final String PREPARED = "PREPARED";
    private static final String HANDED_OFF = "HANDED_OFF";
    private static final String CONSUMED = "CONSUMED";
    private static final String LEGACY_COMPLETED = "COMPLETED";
    private static final String FAILED = "FAILED";
    private static final String PREFIX = "task.";
    private static final String STATE = ".state";
    private static final String TIME = ".time";
    private static final String ERROR = ".error";
    private static final int MAX_HISTORY = 128;

    public static final String EXTRA_TASK_ID = "cn.jianapp.ecosystem.TASK_ID";
    protected final ModuleHost host;
    protected final Activity activity;
    protected final Capability capability;
    private final String preferencesName;
    private final String uncertainMessage;
    private final String launchFailureMessage;

    protected PersistentHandoffHandler(
            Activity activity,
            Capability capability,
            ModuleHost host,
            String preferencesName,
            String uncertainMessage,
            String launchFailureMessage) {
        if (host == null) throw new IllegalArgumentException("Host port required");
        this.host = host;
        this.activity = activity;
        this.capability = capability;
        this.preferencesName = preferencesName;
        this.uncertainMessage = uncertainMessage;
        this.launchFailureMessage = launchFailureMessage;
    }

    protected abstract Intent createIntent(String taskId, Request request)
            throws IllegalArgumentException;

    /** Called only after all input readers have stopped. Old preference names/keys remain module-owned. */
    public static boolean consumerReleased(Context context, String taskId, String preferencesName, ModuleHost host) {
        if (context == null || !validTaskId(taskId)) return false;
        SharedPreferences preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        if (!preferences.contains(stateKey(taskId))) return false;
        String prior = preferences.getString(stateKey(taskId), null);
        if (prior == null || FAILED.equals(prior)) return true;
        SharedPreferences.Editor consumed = preferences.edit();
        writeState(consumed, taskId, CONSUMED, ErrorCode.OK);
        consumed.commit();
        // Queue release before completion; the host cannot delete a still-running task's input.
        host.releaseInput(taskId);
        host.recordUpdate(taskId, completed());
        return true;
    }

    public static void recoverConsumerReleases(Context context, String preferencesName, ModuleHost host) {
        SharedPreferences preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        for (String taskId : consumedTaskIds(preferences)) {
            host.releaseInput(taskId);
            host.recordUpdate(taskId, completed());
        }
    }

    @Override
    public final TaskUpdate start(String taskId, Request request) {
        if (!validTaskId(taskId)
                || request == null
                || !Protocol.START.equals(request.method)
                || !capability.id.equals(request.capabilityId)
                || !RequestValidator.validInput(request, capability)) {
            return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "输入或参数无效。");
        }

        Intent launch;
        try {
            launch = createIntent(taskId, request);
        } catch (IllegalArgumentException invalid) {
            return TaskUpdate.failed(ErrorCode.INVALID_INPUT, "输入或参数无效。");
        }

        SharedPreferences preferences = preferences();
        String prior = preferences.getString(stateKey(taskId), null);
        if (HANDED_OFF.equals(prior) || LEGACY_COMPLETED.equals(prior)) return completed();
        if (CONSUMED.equals(prior)) {
            host.releaseInput(taskId);
            return completed();
        }
        if (FAILED.equals(prior)) return storedFailure(preferences, taskId);
        if (prior != null) return uncertainRunning();

        SharedPreferences.Editor prepare = preferences.edit();
        pruneOldest(prepare, preferences);
        writeState(prepare, taskId, PREPARED, ErrorCode.OK);
        try {
            commitOrThrow(prepare);
        } catch (IOException storageFailure) {
            return TaskUpdate.failed(
                    ErrorCode.INTERNAL_ERROR,
                    "无法保存交接状态，目标界面未启动。");
        }

        try {
            activity.startActivity(launch);
        } catch (RuntimeException launchFailure) {
            markFailedBestEffort(preferences, taskId, ErrorCode.TASK_FAILED);
            return TaskUpdate.failed(ErrorCode.TASK_FAILED, launchFailureMessage);
        }

        SharedPreferences.Editor complete = preferences.edit();
        writeState(complete, taskId, HANDED_OFF, ErrorCode.OK);
        try {
            commitOrThrow(complete);
        } catch (IOException storageFailure) {
            // The Activity may already own the input. PREPARED remains durable,
            // so report a recoverable nonterminal state instead of triggering A's
            // terminal FAILED cleanup.
            return uncertainRunning();
        }
        return completed();
    }

    @Override
    public final TaskUpdate status(TaskSnapshot previous) {
        if (previous == null || !validTaskId(previous.taskId)
                || !capability.id.equals(previous.capabilityId)) {
            throw new IllegalArgumentException("Task is not for this handoff");
        }

        SharedPreferences preferences = preferences();
        String state = preferences.getString(stateKey(previous.taskId), null);
        if (HANDED_OFF.equals(state) || LEGACY_COMPLETED.equals(state)) return completed();
        if (CONSUMED.equals(state)) {
            host.releaseInput(previous.taskId);
            return completed();
        }
        if (FAILED.equals(state)) return storedFailure(preferences, previous.taskId);

        // PREPARED, a missing record, or an unknown intermediate value cannot
        // prove that no page owns the input. Keep the task nonterminal and wait
        // for the consumer signal; status alone must never delete the input.
        return uncertainRunning();
    }

    @Override
    public final TaskUpdate cancel(TaskSnapshot previous) {
        throw new UnsupportedOperationException("Handoff is not cancellable");
    }

    private SharedPreferences preferences() {
        return activity.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
    }

    private TaskUpdate storedFailure(SharedPreferences preferences, String taskId) {
        ErrorCode error;
        try {
            error = ErrorCode.valueOf(preferences.getString(
                    errorKey(taskId), ErrorCode.TASK_FAILED.name()));
        } catch (IllegalArgumentException invalid) {
            error = ErrorCode.TASK_FAILED;
        }
        if (error == ErrorCode.OK) error = ErrorCode.TASK_FAILED;
        return TaskUpdate.failed(
                error,
                error == ErrorCode.INTERNAL_ERROR ? uncertainMessage : launchFailureMessage);
    }

    private static TaskUpdate completed() {
        return TaskUpdate.completed(Collections.emptyMap());
    }

    private TaskUpdate uncertainRunning() {
        return new TaskUpdate(
                TaskState.RUNNING,
                -1,
                ErrorCode.OK,
                uncertainMessage,
                null,
                Collections.emptyMap());
    }

    private static void writeState(
            SharedPreferences.Editor editor,
            String taskId,
            String state,
            ErrorCode error) {
        editor.putString(stateKey(taskId), state);
        editor.putLong(timeKey(taskId), System.currentTimeMillis());
        if (FAILED.equals(state)) editor.putString(errorKey(taskId), error.name());
        else editor.remove(errorKey(taskId));
    }

    private static void markFailedBestEffort(
            SharedPreferences preferences,
            String taskId,
            ErrorCode error) {
        SharedPreferences.Editor editor = preferences.edit();
        writeState(editor, taskId, FAILED, error);
        editor.commit();
    }

    private static void pruneOldest(
            SharedPreferences.Editor editor,
            SharedPreferences preferences) {
        ArrayList<String> taskIds = new ArrayList<>();
        for (String key : preferences.getAll().keySet()) {
            if (key.startsWith(PREFIX) && key.endsWith(STATE)) {
                String taskId = key.substring(PREFIX.length(), key.length() - STATE.length());
                if (validTaskId(taskId)) taskIds.add(taskId);
            }
        }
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

    private static List<String> consumedTaskIds(SharedPreferences preferences) {
        ArrayList<String> taskIds = new ArrayList<>();
        for (String key : preferences.getAll().keySet()) {
            if (!key.startsWith(PREFIX) || !key.endsWith(STATE)) continue;
            String taskId = key.substring(PREFIX.length(), key.length() - STATE.length());
            if (validTaskId(taskId)
                    && CONSUMED.equals(preferences.getString(key, null))) {
                taskIds.add(taskId);
            }
        }
        return taskIds;
    }

    private static void commitOrThrow(SharedPreferences.Editor editor) throws IOException {
        if (!editor.commit()) throw new IOException("Unable to persist handoff state");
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

    public static boolean validTaskId(String taskId) {
        return taskId != null && taskId.matches("[A-Za-z0-9-]{1,128}");
    }
}


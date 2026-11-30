package cn.jianapp.contract;

import java.util.Map;

/** Immutable task record. Owner and fingerprint are host-only fields. */
public final class TaskSnapshot {
    public final String taskId;
    public final String requestId;
    public final String capabilityId;
    public final CallerIdentity owner;
    public final String fingerprint;
    public final TaskState state;
    public final int progress;
    public final ErrorCode errorCode;
    public final String message;
    public final String backendTaskId;
    public final Map<String, String> result;
    public final long createdAt;
    public final long updatedAt;
    /** Captured from the trusted declaration at admission, not recomputed from today's registry. */
    public final boolean retainsInputUntilConsumerRelease;

    public TaskSnapshot(String taskId, String requestId, String capabilityId, CallerIdentity owner,
                        String fingerprint, TaskState state, int progress, ErrorCode errorCode,
                        String message, String backendTaskId, Map<String, String> result,
                        long createdAt, long updatedAt) {
        this(taskId, requestId, capabilityId, owner, fingerprint, state, progress, errorCode,
                message, backendTaskId, result, createdAt, updatedAt, legacyInputRetention(capabilityId));
    }

    public TaskSnapshot(String taskId, String requestId, String capabilityId, CallerIdentity owner,
                        String fingerprint, TaskState state, int progress, ErrorCode errorCode,
                        String message, String backendTaskId, Map<String, String> result,
                        long createdAt, long updatedAt, boolean retainsInputUntilConsumerRelease) {
        this.taskId = taskId;
        this.requestId = requestId;
        this.capabilityId = capabilityId;
        this.owner = owner;
        this.fingerprint = fingerprint;
        this.state = state;
        this.progress = progress;
        this.errorCode = errorCode;
        this.message = message == null ? "" : message;
        this.backendTaskId = backendTaskId;
        this.result = Request.immutable(result);
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.retainsInputUntilConsumerRelease = retainsInputUntilConsumerRelease;
    }

    public TaskSnapshot update(TaskUpdate update, long now) {
        if (!state.canTransitionTo(update.state)) throw new IllegalStateException("Terminal task cannot restart");
        return new TaskSnapshot(taskId, requestId, capabilityId, owner, fingerprint,
                update.state, update.progress, update.errorCode, update.message,
                update.backendTaskId == null ? backendTaskId : update.backendTaskId,
                update.result, createdAt, now, retainsInputUntilConsumerRelease);
    }

    /** Compatibility for records written before input lifecycle was persisted. */
    public static boolean legacyInputRetention(String capabilityId) {
        CapabilitySpec spec = StandardCapabilities.find(capabilityId);
        return spec != null && spec.completion == CapabilitySpec.Completion.INTERACTIVE_HANDOFF;
    }
}

package cn.jianapp.contract;

/** Fast adapter only: enqueue long work into the module's own persistent service. */
public interface CapabilityHandler {
    /** taskId is a durable idempotency key: persist it BEFORE performing side effects. */
    TaskUpdate start(String taskId, Request request) throws Exception;
    /** Must also recover a task with null backendTaskId via taskId after a crash during start. */
    TaskUpdate status(TaskSnapshot previous) throws Exception;
    /**
     * A nonterminal return means cancellation was accepted and is still settling; preserve its
     * state/progress/message. Return CANCELLED only once execution and resource consumers stop.
     * Never silently return unchanged state if cancel was not accepted: throw
     * UnsupportedOperationException for an unsupported phase, or another exception on failure.
     */
    TaskUpdate cancel(TaskSnapshot previous) throws Exception;
}

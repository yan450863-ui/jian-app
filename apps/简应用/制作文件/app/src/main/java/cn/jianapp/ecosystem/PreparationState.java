package cn.jianapp.ecosystem;

import java.util.concurrent.CompletableFuture;

/**
 * Short-lived task preparation state shared by the staging and cancellation paths.
 *
 * The future is completed after leaving the state monitor so dependent callbacks
 * cannot run while the state lock is held.
 */
public final class PreparationState {
    public enum Phase {
        COPYING,
        HANDOFF,
        FINISHED,
        CANCELLED
    }

    private final Object lock = new Object();
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private Phase phase = Phase.COPYING;

    /** COPYING → CANCELLED wins; repeated cancellation is idempotently true. */
    public boolean cancel() {
        boolean transitioned = false;
        synchronized (lock) {
            if (phase == Phase.CANCELLED) return true;
            if (phase == Phase.COPYING) {
                phase = Phase.CANCELLED;
                transitioned = true;
            }
        }
        if (transitioned) completion.complete(null);
        return transitioned || phase() == Phase.CANCELLED;
    }

    /** COPYING → HANDOFF wins; all other phases reject the transition. */
    public boolean beginHandoff() {
        synchronized (lock) {
            if (phase != Phase.COPYING) return false;
            phase = Phase.HANDOFF;
            return true;
        }
    }

    /** A non-cancelled preparation can finish from any remaining phase. */
    public void finish() {
        boolean complete = false;
        synchronized (lock) {
            if (phase != Phase.CANCELLED) {
                phase = Phase.FINISHED;
                complete = true;
            }
        }
        if (complete) completion.complete(null);
    }

    public Phase phase() {
        synchronized (lock) {
            return phase;
        }
    }

    /** Always returns the same future; completion callbacks run outside the lock. */
    public CompletableFuture<Void> completion() {
        return completion;
    }
}

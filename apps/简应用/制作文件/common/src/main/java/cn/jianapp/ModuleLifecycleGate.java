package cn.jianapp;

import java.util.HashMap;
import java.util.Map;

/** Non-blocking lifecycle leases. No monitor is held while a lease is in use. */
public final class ModuleLifecycleGate {
    private static final class State { int readers; Thread writer; }
    private final Map<String, State> states = new HashMap<>();

    public final class Lease implements AutoCloseable {
        private final String key;
        private final boolean change;
        private boolean closed;
        private Lease(String key, boolean change) { this.key = key; this.change = change; }
        @Override public void close() {
            synchronized (ModuleLifecycleGate.this) {
                if (closed) return;
                closed = true;
                State state = states.get(key);
                if (change) state.writer = null; else state.readers--;
                if (state.writer == null && state.readers == 0) states.remove(key);
            }
        }
    }

    public synchronized Lease tryAcquire(String moduleId) {
        String key = key(moduleId);
        State state = states.computeIfAbsent(key, ignored -> new State());
        if (state.writer != null) return null;
        state.readers++;
        return new Lease(key, false);
    }

    public Lease tryChange(String moduleId) { return tryChange(moduleId, Thread.currentThread()); }

    /** Admission can be serialized on Android main while ownership belongs to an I/O worker. */
    public synchronized Lease tryChange(String moduleId, Thread operationThread) {
        if (operationThread == null) throw new IllegalArgumentException("Operation thread required");
        String key = key(moduleId);
        State state = states.computeIfAbsent(key, ignored -> new State());
        if (state.writer != null || state.readers != 0) return null;
        state.writer = operationThread;
        return new Lease(key, true);
    }

    public synchronized boolean canRead(String moduleId) {
        State state = states.get(key(moduleId));
        return state == null || state.writer == null || state.writer == Thread.currentThread();
    }

    public synchronized boolean isInUse(String moduleId) {
        State state = states.get(key(moduleId));
        return state != null && state.readers > 0;
    }

    private static String key(String id) {
        if (id == null || !id.matches("[a-z][a-z0-9-]{0,63}")) throw new IllegalArgumentException("Invalid module id");
        return id.equals("video") || id.equals("bili") ? "video-bili-engine" : id;
    }
}

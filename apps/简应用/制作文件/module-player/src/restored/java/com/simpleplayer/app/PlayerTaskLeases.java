package com.simpleplayer.app;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Same-process hook for the host's staged-input owner. Never deletes files itself. */
public final class PlayerTaskLeases {
    private static final Map<String, Integer> references = new HashMap<>();
    private static final Set<String> pendingRelease = new HashSet<>();
    private static final Map<String, String> pages = new HashMap<>();
    private static Consumer<String> releaseListener = cn.jianapp.ModuleRuntime::releaseTaskInput;
    private PlayerTaskLeases() {}
    public static synchronized void setReleaseListener(Consumer<String> listener) {
        releaseListener = listener;
        for (String id : new HashSet<>(pendingRelease)) deliver(id);
    }
    public static synchronized boolean isInUse(String taskId) { return taskId != null && references.containsKey(taskId); }
    static synchronized void acquirePage(String id, String owner) {
        if (id != null && !pages.containsKey(owner)) { pages.put(owner, id); acquire(id); }
    }
    static synchronized void releasePage(String owner) { release(pages.remove(owner)); }
    static synchronized void acquire(String id) {
        if (id == null) return;
        references.put(id, references.getOrDefault(id, 0) + 1);
        pendingRelease.remove(id);
    }
    static synchronized void release(String id) {
        if (id == null || !references.containsKey(id)) return;
        int remaining = references.get(id) - 1;
        if (remaining > 0) { references.put(id, remaining); return; }
        references.remove(id);
        pendingRelease.add(id);
        deliver(id);
    }
    private static void deliver(String id) {
        if (releaseListener == null || references.containsKey(id)) return;
        try { releaseListener.accept(id); pendingRelease.remove(id); }
        catch (RuntimeException ignored) { /* Host may retry registration after storage recovery. */ }
    }
}

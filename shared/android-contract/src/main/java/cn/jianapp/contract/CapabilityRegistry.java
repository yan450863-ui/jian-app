package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Per-dispatch registry, rebuilt from installed resources so uninstall is visible immediately. */
public final class CapabilityRegistry {
    public static final class Entry {
        public final Capability capability;
        public final CapabilityHandler handler;
        private Entry(Capability capability, CapabilityHandler handler) {
            this.capability = capability;
            this.handler = handler;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    public synchronized void register(Capability capability, CapabilityHandler handler) {
        Objects.requireNonNull(capability);
        Objects.requireNonNull(handler);
        if (entries.containsKey(capability.id)) throw new IllegalStateException("Duplicate capability");
        entries.put(capability.id, new Entry(capability, handler));
    }
    public synchronized void unregister(String id) { entries.remove(id); }
    public synchronized Entry get(String id) { return entries.get(id); }
    public synchronized List<Capability> list() {
        List<Capability> values = new ArrayList<>();
        for (Entry entry : entries.values()) values.add(entry.capability);
        return values;
    }
}

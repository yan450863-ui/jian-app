package cn.jianapp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Transient selection owned by one pane; document IDs alone cannot identify its UI state. */
final class FileManagerSelection {
    private final Map<String, FileManagerStore.Entry> items = new LinkedHashMap<>();

    boolean isEmpty() { return items.isEmpty(); }
    int size() { return items.size(); }
    boolean contains(String id) { return items.containsKey(id); }
    void clear() { items.clear(); }
    List<FileManagerStore.Entry> snapshot() { return new ArrayList<>(items.values()); }

    boolean toggle(FileManagerStore.Entry entry) {
        if (items.remove(entry.id) != null) return true;
        if (items.size() >= FileManagerStore.SELECTION_LIMIT) return false;
        items.put(entry.id, entry);
        return true;
    }

    boolean includeAll(List<FileManagerStore.Entry> visible) {
        if (visible.size() > FileManagerStore.SELECTION_LIMIT) return false;
        long count = items.size() + visible.stream().filter(entry -> !items.containsKey(entry.id)).count();
        if (count > FileManagerStore.SELECTION_LIMIT) return false;
        for (FileManagerStore.Entry entry : visible) items.putIfAbsent(entry.id, entry);
        return true;
    }

    void reconcile(boolean sameScope, List<FileManagerStore.Entry> fresh) {
        if (!sameScope) { clear(); return; }
        if (isEmpty()) return;
        Map<String, FileManagerStore.Entry> matching = new LinkedHashMap<>();
        for (FileManagerStore.Entry entry : fresh) {
            FileManagerStore.Entry previous = items.get(entry.id);
            if (previous != null && previous.sameSnapshot(entry)) matching.put(entry.id, entry);
        }
        items.entrySet().removeIf(entry -> !matching.containsKey(entry.getKey()));
        items.replaceAll((id, previous) -> matching.get(id));
    }

    void removeSubmitted(List<FileManagerStore.Entry> submitted) {
        for (FileManagerStore.Entry entry : submitted) {
            FileManagerStore.Entry selected = items.get(entry.id);
            if (selected != null && entry.sameSnapshot(selected)) items.remove(entry.id);
        }
    }
}

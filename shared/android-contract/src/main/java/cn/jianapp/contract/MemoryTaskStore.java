package cn.jianapp.contract;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** For contract tests or explicitly ephemeral demos. Android host uses a persistent store. */
public final class MemoryTaskStore implements TaskStore {
    private final Map<String, TaskSnapshot> tasks = new LinkedHashMap<>();
    public synchronized TaskSnapshot get(String taskId) { return tasks.get(taskId); }
    public synchronized TaskSnapshot find(CallerIdentity owner, String requestId) {
        for (TaskSnapshot task : tasks.values()) {
            if (owner.equals(task.owner) && requestId.equals(task.requestId)) return task;
        }
        return null;
    }
    public synchronized void save(TaskSnapshot task) { tasks.put(task.taskId, task); }
    public synchronized List<TaskSnapshot> all() { return new ArrayList<>(tasks.values()); }
}

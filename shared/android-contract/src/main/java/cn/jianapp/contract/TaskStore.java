package cn.jianapp.contract;

import java.util.List;

/** Implementations must durably save or throw; dispatch never starts side effects after a failed save. */
public interface TaskStore {
    TaskSnapshot get(String taskId);
    TaskSnapshot find(CallerIdentity owner, String requestId);
    void save(TaskSnapshot task);
    List<TaskSnapshot> all();
}

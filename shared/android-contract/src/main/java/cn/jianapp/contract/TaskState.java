package cn.jianapp.contract;

public enum TaskState {
    ACCEPTED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED;

    public boolean terminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public boolean canTransitionTo(TaskState next) {
        if (next == null) return false;
        if (terminal()) return next == this;
        if (next == ACCEPTED) return this == ACCEPTED;
        return true;
    }
}

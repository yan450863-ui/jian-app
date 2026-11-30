package cn.jianapp.contract;

import java.util.Objects;

/** Created only by the trusted platform adapter; never deserialize caller identity from IPC. */
public final class CallerIdentity {
    public final String packageName;
    public final int uid;

    public CallerIdentity(String packageName, int uid) {
        if (packageName == null || packageName.isEmpty() || uid < 0) {
            throw new IllegalArgumentException("Invalid verified identity");
        }
        this.packageName = packageName;
        this.uid = uid;
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof CallerIdentity)) return false;
        CallerIdentity value = (CallerIdentity) other;
        return uid == value.uid && packageName.equals(value.packageName);
    }

    @Override public int hashCode() { return Objects.hash(packageName, uid); }
}

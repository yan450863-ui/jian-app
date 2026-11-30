// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

/** Immutable user consent. This class only evaluates policy; Android verifies the principal. */
public final class AutomationGrant {
    public static final long MAX_DURATION_MS = 24L * 60 * 60 * 1000;
    public final String packageName;
    public final int uid;
    public final String signerDigest;
    public final String capabilityId;
    public final long issuedAt;
    public final long expiresAt;

    public AutomationGrant(String packageName, int uid, String signerDigest, String capabilityId,
                           long issuedAt, long expiresAt) {
        if (packageName == null || !packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
                || packageName.length() > 255 || uid < 0 || signerDigest == null
                || !signerDigest.matches("[a-f0-9]{64}") || !RequestValidator.validId(capabilityId)
                || issuedAt < 0 || expiresAt <= issuedAt || expiresAt - issuedAt > MAX_DURATION_MS) {
            throw new IllegalArgumentException("Invalid automation grant");
        }
        this.packageName = packageName; this.uid = uid; this.signerDigest = signerDigest;
        this.capabilityId = capabilityId; this.issuedAt = issuedAt; this.expiresAt = expiresAt;
    }

    public boolean permits(String packageName, int uid, String signerDigest, String capabilityId, long now) {
        return this.packageName.equals(packageName) && this.uid == uid
                && this.signerDigest.equals(signerDigest) && this.capabilityId.equals(capabilityId)
                && now >= issuedAt && now < expiresAt;
    }

    /** Separate namespace from the legacy gateway, also bound to the verified signing identity. */
    public static CallerIdentity taskOwner(String packageName, int uid, String signerDigest) {
        AutomationGrant checked = new AutomationGrant(packageName, uid, signerDigest,
                AutomationProtocol.CATALOG_SCOPE, 0, 1);
        return new CallerIdentity("automation:" + checked.packageName + ":" + checked.signerDigest, uid);
    }
}

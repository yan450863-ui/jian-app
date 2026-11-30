// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

/** Host-reviewed resource shape. Android tree identity and real permissions are checked separately. */
public final class ResourceSpec {
    public final int maxSources;
    public final boolean allowsSourceTree;
    public final boolean requiresTargetTree;
    public final boolean automationReferences;

    public ResourceSpec(int maxSources, boolean allowsSourceTree, boolean requiresTargetTree) {
        this(maxSources, allowsSourceTree, requiresTargetTree, false);
    }
    public ResourceSpec(int maxSources, boolean allowsSourceTree, boolean requiresTargetTree, boolean automationReferences) {
        if (maxSources < 1 || maxSources > 256) throw new IllegalArgumentException("Invalid source limit");
        this.maxSources = maxSources;
        this.allowsSourceTree = allowsSourceTree;
        this.requiresTargetTree = requiresTargetTree;
        this.automationReferences = automationReferences;
    }

    public boolean accepts(ResourceSet resources) {
        return resources != null && resources.sources.size() <= maxSources
                && (allowsSourceTree || resources.sourceTree == null)
                && (requiresTargetTree ? resources.targetTree != null : resources.targetTree == null);
    }
}

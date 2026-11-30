// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

/** Typed file references, never proof of an Android URI permission. No credentials or paths. */
public final class ResourceSet {
    public final List<String> sources;
    public final String sourceTree;
    public final String targetTree;

    public ResourceSet(List<String> sources, String sourceTree, String targetTree) {
        if (sources == null || sources.isEmpty() || sources.size() > 256) throw invalid();
        List<String> copy = new ArrayList<>(sources);
        int characters = 0;
        for (String source : copy) { requireContent(source); characters += source.length(); }
        if (new HashSet<>(copy).size() != copy.size()) throw invalid();
        if (sourceTree != null) { requireContent(sourceTree); characters += sourceTree.length(); }
        if (targetTree != null) { requireContent(targetTree); characters += targetTree.length(); }
        if (characters > 65536) throw invalid();
        this.sources = Collections.unmodifiableList(copy);
        this.sourceTree = sourceTree;
        this.targetTree = targetTree;
    }

    private static void requireContent(String value) {
        if (value == null || value.isEmpty() || value.length() > 8192 || RequestValidator.hasControl(value)) throw invalid();
        try {
            URI uri = URI.create(value);
            if (!"content".equals(uri.getScheme()) || uri.getRawAuthority() == null || uri.getRawAuthority().isEmpty()
                    || uri.getRawUserInfo() != null || uri.getFragment() != null) throw invalid();
        } catch (IllegalArgumentException failure) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid resource references"); }
}

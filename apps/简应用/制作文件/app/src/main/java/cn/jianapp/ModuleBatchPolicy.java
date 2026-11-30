package cn.jianapp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pure version selection rules shared by folder scanning and batch installation. */
public final class ModuleBatchPolicy {
    private ModuleBatchPolicy() {}

    public static final class Candidate {
        public final String id;
        public final String version;
        public final String installedVersion;
        public final boolean compatible;

        public Candidate(
                String id,
                String version,
                String installedVersion,
                boolean compatible) {
            this.id = id;
            this.version = version;
            this.installedVersion = installedVersion;
            this.compatible = compatible;
        }
    }

    /**
     * Compares the three-part numeric versions accepted by ModuleDataStore.
     * Numeric components are compared as arbitrary-length decimal values.
     */
    public static int compareVersions(String left, String right) {
        String[] a = parts(left);
        String[] b = parts(right);
        for (int i = 0; i < 3; i++) {
            String x = withoutLeadingZeros(a[i]);
            String y = withoutLeadingZeros(b[i]);
            int length = Integer.compare(x.length(), y.length());
            if (length != 0) return length;
            int digit = x.compareTo(y);
            if (digit != 0) return Integer.signum(digit);
        }
        return 0;
    }

    /**
     * Returns one candidate index per module ID in first-seen order. A module
     * is recommended only when its highest compatible version is newer than
     * the installed version. Equal versions retain the first candidate.
     */
    public static List<Integer> recommended(List<Candidate> candidates) {
        Map<String, Integer> selected = new LinkedHashMap<>();
        if (candidates == null) return new ArrayList<>();

        for (int index = 0; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            if (candidate == null
                    || candidate.id == null
                    || candidate.id.isEmpty()
                    || !candidate.compatible
                    || !validVersion(candidate.version)) {
                continue;
            }

            String installed = candidate.installedVersion;
            if (installed == null) installed = "";
            if (!installed.isEmpty() && !validVersion(installed)) continue;
            if (!installed.isEmpty()
                    && compareVersions(candidate.version, installed) <= 0) {
                continue;
            }

            Integer previous = selected.get(candidate.id);
            if (previous == null
                    || compareVersions(
                            candidate.version,
                            candidates.get(previous).version) > 0) {
                selected.put(candidate.id, index);
            }
        }
        return new ArrayList<>(selected.values());
    }

    /** Returns "new", "same" or "downgrade" for display next to a candidate. */
    public static String relation(String version, String installedVersion) {
        if (installedVersion == null || installedVersion.isEmpty()) return "new";
        int compared = compareVersions(version, installedVersion);
        if (compared > 0) return "new";
        if (compared == 0) return "same";
        return "downgrade";
    }

    private static String[] parts(String value) {
        if (value == null) throw new IllegalArgumentException("版本号为空");
        String[] parts = value.split("\\.", -1);
        if (parts.length != 3) throw new IllegalArgumentException("版本号格式无效");
        for (String part : parts) {
            if (part.isEmpty()) throw new IllegalArgumentException("版本号格式无效");
            for (int i = 0; i < part.length(); i++) {
                char ch = part.charAt(i);
                if (ch < '0' || ch > '9') {
                    throw new IllegalArgumentException("版本号格式无效");
                }
            }
        }
        return parts;
    }

    private static boolean validVersion(String value) {
        try {
            parts(value);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static String withoutLeadingZeros(String value) {
        int first = 0;
        while (first < value.length() - 1 && value.charAt(first) == '0') first++;
        return value.substring(first);
    }
}

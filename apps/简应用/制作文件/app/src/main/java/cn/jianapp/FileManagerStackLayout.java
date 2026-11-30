package cn.jianapp;

/** Pixel bounds for the fixed upper/lower panes; independent of Android view measurement. */
final class FileManagerStackLayout {
    static final int VERSION = 1;
    static final float DEFAULT_EXPANDED_SHARE = 1f / 3f;

    private FileManagerStackLayout() { }

    static float restoreShare(int version, float stored) {
        return version == VERSION && Float.isFinite(stored) && stored >= 0 && stored <= 1 ? stored : 0;
    }

    static final class Bounds {
        final int upper, lower, lowerList, flexible;
        final boolean canExpand;
        Bounds(int upper, int lower, int lowerList, int flexible, boolean canExpand) {
            this.upper = upper; this.lower = lower; this.lowerList = lowerList;
            this.flexible = flexible; this.canExpand = canExpand;
        }
    }

    static Bounds measure(int available, int divider, int upperHeader, int lowerHeader, int row, float share) {
        int panes = Math.max(0, available - divider);
        int lowerBar = Math.min(lowerHeader, panes);
        int upperBar = Math.min(upperHeader, panes - lowerBar);
        int flexible = Math.max(0, panes - lowerBar - upperBar);
        boolean canExpand = flexible >= row * 2;
        int lowerList = share > 0 && canExpand
                ? Math.max(row, Math.min(flexible - row, Math.round(flexible * share))) : 0;
        return new Bounds(panes - lowerBar - lowerList, lowerBar + lowerList, lowerList, flexible, canExpand);
    }

    static float draggedShare(float lowerPixels, int flexible, int row) {
        if (flexible < row * 2 || lowerPixels < row / 2f) return 0;
        return Math.max(row, Math.min(flexible - row, lowerPixels)) / flexible;
    }
}

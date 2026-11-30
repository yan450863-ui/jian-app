package com.simpleplayer.app;

/** Pure calculations shared by playback UI and regression checks. */
public final class PlaybackRules {
    private PlaybackRules() {}
    public static final int LEFT = -1, CENTER = 0, RIGHT = 1;
    public static int zone(float x, int width) {
        if (width <= 0) return CENTER;
        if (x < width / 3f) return LEFT;
        if (x >= width * 2f / 3f) return RIGHT;
        return CENTER;
    }
    public static int tapZone(float x, int width) {
        if (width <= 0) return CENTER;
        return zone(x, width);
    }
    public static float slideLevel(float start, float deltaY, int height) {
        if(height<=0) return Math.max(0,Math.min(1,start));
        return Math.max(0,Math.min(1,start-deltaY/(height*.65f)));
    }
    public static int validJump(int seconds) {
        return seconds == 20 || seconds == 30 || seconds == 60 ? seconds : 10;
    }
    public static int jumpPosition(int start, int direction, int seconds, int duration) {
        return (int) Math.max(0L, Math.min((long) duration, start + direction * validJump(seconds) * 1000L));
    }
    public static int scrubPosition(int start, float dx, int width, int duration) {
        if (width <= 0 || duration <= 0) return start;
        double span = Math.min(duration * .2, 120000);
        return (int) Math.max(0, Math.min(duration, Math.round(start + dx / width * span)));
    }
    public static boolean landscape(int width, int height, int rotation) {
        int angle = ((rotation % 360) + 360) % 360;
        return angle == 90 || angle == 270 ? height > width : width > height;
    }
    public static int rewindPosition(int start, long elapsedMillis, float speed) {
        return (int) Math.max(0, start - Math.max(0, elapsedMillis) * (double) speed);
    }
    public static String time(long milliseconds) {
        long seconds = Math.max(0, milliseconds) / 1000;
        return seconds >= 3600
                ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }
}

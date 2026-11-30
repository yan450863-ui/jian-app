package com.simpleplayer.app;

final class LyricsDuration {
    private LyricsDuration() {}
    static boolean accepts(long songMillis,double candidateSeconds) {
        return songMillis>0 && candidateSeconds>0 && !Double.isNaN(candidateSeconds)
            && !Double.isInfinite(candidateSeconds)
            && Math.abs(candidateSeconds*1000.0-songMillis)<=5000.0;
    }
}

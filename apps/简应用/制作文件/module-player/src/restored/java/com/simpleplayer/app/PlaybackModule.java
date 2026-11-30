package com.simpleplayer.app;

/** Mode-specific UI and menu policy; playback transport remains in MediaView/PlaybackService. */
interface PlaybackModule {
    int ASPECT=0, SPEED=1, HOLD=2, JUMP=3, INFO=4, FOLDER=5, ORIENTATION=6, BACKGROUND=7, LYRICS=8;
    boolean music();
    int[] menuActions();
}

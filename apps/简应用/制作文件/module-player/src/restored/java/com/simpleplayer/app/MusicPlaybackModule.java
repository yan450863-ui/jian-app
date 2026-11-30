package com.simpleplayer.app;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

/** Owns music-only presentation and metadata work. No video gestures are installed here. */
final class MusicPlaybackModule implements PlaybackModule {
    final MusicPanel panel;
    private final Context context;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private int generation;
    private boolean disposed;
    private String report="正在检测歌词…";
    interface Listener { void loaded(String report); }
    MusicPlaybackModule(Context context) {
        this.context=context.getApplicationContext();
        panel=new MusicPanel(context);
    }
    @Override public boolean music() { return true; }
    @Override public int[] menuActions() { return new int[]{SPEED,BACKGROUND,LYRICS,INFO,FOLDER}; }
    String report() { return report; }
    void load(Uri uri, VideoInfo info, String taskId, Listener listener) {
        int request=++generation;
        panel.setInfo(info.cover,info.title.isEmpty()?info.name:info.title,info.artist);
        report="正在检测歌词…";
        if("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
            report="网络音频可按需匹配歌词";panel.setLyrics(report);listener.loaded(report);return;
        }
        PlayerTaskLeases.acquire(taskId);
        new Thread(() -> {
          try {
            LyricsDetector.Result result=LyricsDetector.inspect(context,uri,info.name);
            String cached=result.text.trim().isEmpty()?LyricsMatcher.load(context,uri):"";
            handler.post(() -> {
                if(disposed || generation!=request) return;
                report=result.report+(cached.isEmpty()?"":"\n已使用此前选择的在线歌词")
                        +"\n内嵌封面："+(info.cover!=null?"已找到":"未找到");
                panel.setLyrics(!result.text.trim().isEmpty()?result.text:cached.isEmpty()?result.report:cached);
                listener.loaded(report);
            });
          } finally { PlayerTaskLeases.release(taskId); }
        },"music-lyrics").start();
    }
    void update(long position) { panel.update(position); }
    void useLyrics(String lyrics) { panel.setLyrics(lyrics); }
    void dispose() { disposed=true; generation++; handler.removeCallbacksAndMessages(null); }
}

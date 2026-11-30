package com.simpleplayer.app;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import androidx.media3.common.*;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.session.*;

@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public final class PlaybackService extends MediaSessionService {
    private static volatile PlaybackService running;
    private static int visiblePlayers;
    private final Handler cleanup = new Handler(Looper.getMainLooper());
    private String taskId;
    private final java.util.Set<String> retiredTasks = new java.util.HashSet<>();
    private final java.util.Set<String> submittedTasks = new java.util.HashSet<>();
    private boolean released;
    private MediaSession session;
    private ExoPlayer player;
    private cn.jianapp.ModuleLifecycleGate.Lease moduleLease;
    public static boolean hasSession() { return running != null && !running.released && running.player != null && running.player.getMediaItemCount() > 0; }
    public static String activeTaskId() { return running == null ? null : running.taskId; }
    static void retainSubmission(String id) {
        if(id==null)return;
        PlaybackService service=running;
        if(service==null || service.released) throw new IllegalStateException("播放服务已停止");
        if(!id.equals(service.taskId) && !service.retiredTasks.contains(id) && service.submittedTasks.add(id)) PlayerTaskLeases.acquire(id);
    }
    static void cancelSubmission(String id) {
        if(running!=null && running.submittedTasks.remove(id)) PlayerTaskLeases.release(id);
    }
    public static void stop(Context context) {
        PlaybackService service = running;
        if (service != null) service.cleanup.post(service::stopNow);
        else context.stopService(new Intent(context, PlaybackService.class));
    }
    public static void pageVisible() { visiblePlayers++; if (running != null) running.cleanup.removeCallbacks(running.idleStop); }
    public static void pageHidden() { visiblePlayers = Math.max(0, visiblePlayers - 1); if (running != null) running.scheduleIdleStop(); }
    private final Runnable idleStop = () -> {
        if (visiblePlayers == 0 && player != null && !(player.getPlayWhenReady()
                && (player.getPlaybackState() == Player.STATE_BUFFERING || player.getPlaybackState() == Player.STATE_READY))) stopNow();
    };
    private void scheduleIdleStop() {
        cleanup.removeCallbacks(idleStop);
        if (!released && visiblePlayers == 0) cleanup.postDelayed(idleStop, 1500); // Allow rotation/reconnection and queued controller commands.
    }
    private void changeTask(String next) {
        if (java.util.Objects.equals(taskId, next)) return;
        String previous = taskId;
        if (next != null && !retiredTasks.remove(next) && !submittedTasks.remove(next)) PlayerTaskLeases.acquire(next);
        taskId = next;
        // Media item changes are asynchronous. Keep previous input until decoder release is confirmed.
        if (previous != null) retiredTasks.add(previous);
    }
    private void releaseRetiredAfterTransition() {
        if(player==null || retiredTasks.isEmpty())return;
        java.util.Set<String> retired=new java.util.HashSet<>(retiredTasks);
        // Fence the playback thread after its queued source replacement, then release removed inputs.
        player.createMessage((type,payload)->cleanup.post(()->{
            for(String id:retired) if(!id.equals(taskId) && retiredTasks.remove(id)) PlayerTaskLeases.release(id);
        })).send();
    }
    private void stopNow() {
        if (released) return;
        released = true;
        cleanup.removeCallbacksAndMessages(null);
        if (player != null) { player.stop(); player.clearMediaItems(); }
        if (session != null) { session.release(); session = null; }
        if (player != null) { player.release(); player = null; }
        changeTask(null);
        for(String id:retiredTasks) PlayerTaskLeases.release(id);
        retiredTasks.clear();
        for(String id:submittedTasks) PlayerTaskLeases.release(id);
        submittedTasks.clear();
        if(moduleLease!=null){moduleLease.close();moduleLease=null;}
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onCreate() {
        super.onCreate();
        running = this;
        moduleLease=cn.jianapp.ModuleRuntime.tryUseModule("player");
        if(moduleLease==null){stopNow();return;}
        if(!cn.jianapp.ModuleDataStore.installed(this,"player")){stopNow();return;}
        try {
        player = new ExoPlayer.Builder(this, new DefaultRenderersFactory(this).setEnableDecoderFallback(true))
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this,
                        new DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
                .setWakeMode(C.WAKE_MODE_NETWORK).build();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true);
        player.setHandleAudioBecomingNoisy(true);
        session = new MediaSession.Builder(this, player).build();
        player.addListener(new Player.Listener() {
            @Override public void onEvents(Player player, Player.Events events) { scheduleIdleStop(); }
            @Override public void onMediaItemTransition(MediaItem item, int reason) {
                if(released) return;
                String next = item == null || item.mediaMetadata.extras == null ? null : item.mediaMetadata.extras.getString(PlayerInput.EXTRA_TASK_ID);
                changeTask(next);
                releaseRetiredAfterTransition();
                if (item == null || item.mediaId.isEmpty()) return;
                Intent open = new Intent(PlaybackService.this, PlayerActivity.class)
                        .setData(Uri.parse(item.mediaId))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        .putExtra("resumeSession", true);
                if (taskId != null) open.putExtra(PlayerInput.EXTRA_TASK_ID, taskId);
                if (item.localConfiguration != null) open.setDataAndType(Uri.parse(item.mediaId), item.localConfiguration.mimeType);
                session.setSessionActivity(PendingIntent.getActivity(PlaybackService.this, 1, open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            }
        });
        scheduleIdleStop();
        } catch(RuntimeException initializationFailure) { stopNow(); }
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(released || player==null || session==null){stopSelf(startId);return START_NOT_STICKY;}
        return super.onStartCommand(intent,flags,startId);
    }
    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controller) { return session; }
    @Override public void onTaskRemoved(Intent rootIntent) {
        stopNow();
    }
    @Override public void onDestroy() {
        stopNow();
        if (running == this) running = null;
        super.onDestroy();
    }
}

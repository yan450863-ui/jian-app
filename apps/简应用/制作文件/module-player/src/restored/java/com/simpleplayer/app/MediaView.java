package com.simpleplayer.app;

import android.content.Context;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.Gravity;
import androidx.media3.ui.AspectRatioFrameLayout;
import android.widget.FrameLayout;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.ui.PlayerView;

@UnstableApi
final class MediaView extends FrameLayout {
    interface Events {
        void prepared();
        void completed();
        void itemChanged(Uri uri);
        void error(String reason);
    }
    private final PlayerView view;
    private int aspectMode;
    private androidx.media3.session.MediaController engine;
    private com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController> connection;
    private boolean resumedSession;
    private boolean requestedPlay;
    private boolean playbackCommandPending;
    private long playbackCommandAt;
    private String title = "";
    private String mimeType, taskId;
    void setInputMetadata(String mime, String task) { mimeType=PlayerInputRules.mime(mime); taskId=task; }
    private long[] playlistIds;
    private String[] playlistUris;
    private int playlistIndex;
    private int startPosition;
    void setStartPosition(int position) { startPosition=Math.max(0,position); }
    void setPlaylist(String[] uris, int index) {
        playlistUris=uris!=null && uris.length>0 && uris.length<=10000 ? uris : null;
        playlistIds=null;
        playlistIndex=playlistUris==null?0:Math.max(0,Math.min(index,playlistUris.length-1));
    }
    void setPlaylist(long[] ids, int index) {
        playlistUris=null;
        playlistIds = ids != null && ids.length > 0 && ids.length <= 10000 ? ids : null;
        playlistIndex = playlistIds == null ? 0 : Math.max(0, Math.min(index, playlistIds.length - 1));
    }
    private boolean reconnect;
    boolean resumedSession() { return resumedSession; }
    boolean wantsPlay() {
        if (engine == null) return false;
        // MediaController updates across the service connection asynchronously.
        // Keep the local intent until the service acknowledges it (with a time limit).
        if(playbackCommandPending) {
            if(engine.getPlayWhenReady()==requestedPlay ||
                    android.os.SystemClock.uptimeMillis()-playbackCommandAt>=3000)
                playbackCommandPending=false;
            else return requestedPlay;
        }
        return engine.getPlayWhenReady();
    }
    void setTitle(String value) {
        title = value;
        if (engine != null && engine.getCurrentMediaItem() != null) {
            MediaItem item = engine.getCurrentMediaItem();
            engine.replaceMediaItem(engine.getCurrentMediaItemIndex(), item.buildUpon()
                    .setMediaMetadata(item.mediaMetadata.buildUpon().setTitle(value).build()).build());
        }
    }
    void resumeSession(boolean value) { reconnect = value; }
    private boolean prepared;
    private Events events;
    MediaView(Context context) {
        super(context);
        view = (PlayerView) LayoutInflater.from(context).inflate(R.layout.media_surface, this, false);
        addView(view);
        updateAspectLayout();
    }
    void setAspectMode(int mode) {
        aspectMode = Math.max(0, Math.min(4, mode));
        updateAspectLayout();
    }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateAspectLayout();
    }
    private void updateAspectLayout() {
        int width = -1, height = -1;
        if ((aspectMode == 2 || aspectMode == 3) && getWidth() > 0 && getHeight() > 0) {
            float ratio = aspectMode == 2 ? 16f / 9 : 4f / 3;
            width = Math.min(getWidth(), Math.round(getHeight() * ratio));
            height = Math.min(getHeight(), Math.round(width / ratio));
        }
        view.setResizeMode(aspectMode == 0 ? AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                : aspectMode == 1 ? AspectRatioFrameLayout.RESIZE_MODE_FIT : AspectRatioFrameLayout.RESIZE_MODE_FILL);
        FrameLayout.LayoutParams previous = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (previous == null || previous.width != width || previous.height != height || previous.gravity != Gravity.CENTER)
            view.setLayoutParams(new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
    }
    void setEvents(Events events) { this.events = events; }
    void setVideoURI(Uri uri, boolean playWhenReady) {
        stopPlayback();
        prepared = false;
        resumedSession = false;
        playbackCommandAt = 0;
        playbackCommandPending = false;
        requestedPlay = playWhenReady;
        Context context = getContext().getApplicationContext();
        context.startService(new android.content.Intent(context, PlaybackService.class).setData(uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION));
        androidx.media3.session.SessionToken token = new androidx.media3.session.SessionToken(context,
                new android.content.ComponentName(context, PlaybackService.class));
        com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController> pending =
                new androidx.media3.session.MediaController.Builder(context, token).buildAsync();
        connection = pending;
        pending.addListener(() -> {
            if (connection != pending) return;
            try {
                engine = pending.get();
                Player.Listener listener = new Player.Listener() {
                    @Override public void onPlaybackStateChanged(int state) {
                        if (state == Player.STATE_READY && !prepared) {
                            prepared = true;
                            if (events != null) events.prepared();
                        } else if (state == Player.STATE_ENDED && events != null) {
                            if (!prepared) { prepared=true; events.prepared(); }
                            events.completed();
                        }
                    }
                    @Override public void onMediaItemTransition(MediaItem item, int reason) {
                        if (events != null && item != null && !item.mediaId.isEmpty())
                            events.itemChanged(Uri.parse(item.mediaId));
                    }
                    @Override public void onPlayerError(PlaybackException error) {
                        if (events != null) events.error(error.getErrorCodeName());
                    }
                };
                engine.addListener(listener);
                view.setPlayer(engine);
                MediaItem current = engine.getCurrentMediaItem();
                String currentTask = current == null || current.mediaMetadata.extras == null ? null : current.mediaMetadata.extras.getString(PlayerInput.EXTRA_TASK_ID);
                resumedSession = reconnect && current != null && java.util.Objects.equals(taskId, currentTask) && (uri.toString().equals(current.mediaId) || inPlaylist(current.mediaId))
                        && engine.getPlaybackState() != Player.STATE_IDLE;
                reconnect = true;
                if (!resumedSession) {
                    engine.pause();
                    if (playlistUris != null || playlistIds != null) {
                        java.util.ArrayList<MediaItem> songs = new java.util.ArrayList<>(
                                playlistUris != null ? playlistUris.length : playlistIds.length);
                        if (playlistUris != null) for (String address : playlistUris) {
                            Uri song=Uri.parse(address);
                            songs.add(new MediaItem.Builder().setUri(song).setMediaId(song.toString()).build());
                        }
                        else for (long id : playlistIds) {
                            Uri song=android.content.ContentUris.withAppendedId(
                                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,id);
                            songs.add(new MediaItem.Builder().setUri(song).setMediaId(song.toString()).build());
                        }
                        engine.setMediaItems(songs, playlistIndex, startPosition);
                    } else {
                        PlaybackService.retainSubmission(taskId);
                        android.os.Bundle metadataExtras = new android.os.Bundle();
                        if (taskId != null) metadataExtras.putString(PlayerInput.EXTRA_TASK_ID, taskId);
                        engine.setMediaItem(new MediaItem.Builder().setUri(uri).setMediaId(uri.toString())
                                .setMimeType(mimeType)
                                .setMediaMetadata(new androidx.media3.common.MediaMetadata.Builder()
                                        .setExtras(metadataExtras).setTitle(title.isEmpty() ? uri.getLastPathSegment() : title).build()).build(),startPosition);
                    }
                    // New media carries the user's intent before READY/rotation can observe it.
                    // A lifecycle pause while the controller was connecting updates requestedPlay.
                    if (requestedPlay) start(); else pause();
                    engine.prepare();
                } else {
                    // Initial autoplay applies only to a newly submitted item. Reconnecting to
                    // an existing session preserves its current pause state, unless this page
                    // issued an explicit/lifecycle command while the controller was connecting.
                    if (playbackCommandPending) { if (requestedPlay) start(); else pause(); }
                    if (events != null && current != null) events.itemChanged(Uri.parse(current.mediaId));
                    listener.onPlaybackStateChanged(engine.getPlaybackState());
                }
            } catch (Exception error) {
                PlaybackService.cancelSubmission(taskId);
                if (events != null) events.error("无法连接播放服务");
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(context));
    }
    private boolean inPlaylist(String id) {
        if(playlistUris!=null) for(String address:playlistUris) if(address.equals(id)) return true;
        if (playlistIds == null) return false;
        try {
            long value = Long.parseLong(Uri.parse(id).getLastPathSegment());
            for (long item : playlistIds) if (item == value) return true;
        } catch (RuntimeException ignored) {}
        return false;
    }
    void setRepeatMode(int mode) { if (engine != null) engine.setRepeatMode(mode); }
    int getRepeatMode() { return engine == null ? Player.REPEAT_MODE_OFF : engine.getRepeatMode(); }
    int playlistSize() { return engine == null ? (playlistUris != null ? playlistUris.length : playlistIds == null ? 1 : playlistIds.length) : engine.getMediaItemCount(); }
    void skipPrevious() { if (engine != null && engine.hasPreviousMediaItem()) engine.seekToPreviousMediaItem(); else seekTo(0); }
    void skipNext() { if (engine != null && engine.hasNextMediaItem()) engine.seekToNextMediaItem(); }
    boolean hasNext() { return engine != null && engine.hasNextMediaItem(); }
    void start() {
        requestedPlay = true; playbackCommandAt = android.os.SystemClock.uptimeMillis();
        playbackCommandPending = true;
        if (engine != null) {
            engine.play();
        }
    }
    void pause() {
        requestedPlay = false; playbackCommandAt = android.os.SystemClock.uptimeMillis();
        playbackCommandPending = true;
        if (engine != null) {
            engine.pause();
        }
    }
    boolean isPlaying() { return engine != null && engine.isPlaying(); }
    int getCurrentPosition() { return engine == null ? 0 : (int) Math.min(Integer.MAX_VALUE, Math.max(0, engine.getCurrentPosition())); }
    int getDuration() { return engine == null ? 0 : (int) Math.min(Integer.MAX_VALUE, Math.max(0, engine.getDuration())); }
    void seekTo(int target) { if (engine != null) engine.seekTo(target); }
    boolean canSeek() { return engine != null && engine.isCurrentMediaItemSeekable(); }
    void setSpeed(float speed) { if (engine != null) engine.setPlaybackSpeed(speed); }
    boolean isAudioOnly() {
        return engine != null && engine.getCurrentTracks().containsType(C.TRACK_TYPE_AUDIO)
                && !engine.getCurrentTracks().containsType(C.TRACK_TYPE_VIDEO);
    }
    int getVideoWidth() { return engine == null ? 0 : engine.getVideoSize().width; }
    int getVideoHeight() { return engine == null ? 0 : engine.getVideoSize().height; }
    float contentWidth() {
        if (aspectMode == 0 || aspectMode == 4) return getWidth();
        if (aspectMode == 2 || aspectMode == 3) return view.getWidth();
        VideoSize size = engine == null ? VideoSize.UNKNOWN : engine.getVideoSize();
        if (size.width == 0 || size.height == 0) return getWidth();
        return Math.min(getWidth(), getHeight() * size.width * size.pixelWidthHeightRatio / size.height);
    }
    float contentHeight() {
        if (aspectMode == 0 || aspectMode == 4) return getHeight();
        if (aspectMode == 2 || aspectMode == 3) return view.getHeight();
        VideoSize size = engine == null ? VideoSize.UNKNOWN : engine.getVideoSize();
        if (size.width == 0 || size.height == 0) return getHeight();
        return Math.min(getHeight(), getWidth() * size.height / (size.width * size.pixelWidthHeightRatio));
    }
    void stopPlayback() {
        view.setPlayer(null);
        if (connection != null) {
            androidx.media3.session.MediaController.releaseFuture(connection); connection = null;
        }
        engine = null;
        prepared = false;
    }
}


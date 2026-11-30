package cn.jianapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.common.util.concurrent.ListenableFuture;
import com.simpleplayer.app.MusicLibraryActivity;
import com.simpleplayer.app.PlaybackRules;
import com.simpleplayer.app.PlaybackService;
import com.simpleplayer.app.PlayerBackupActivity;
import com.simpleplayer.app.PlayerBackupStore;
import com.simpleplayer.app.PlayerChrome;
import com.simpleplayer.app.PlayerInput;
import com.simpleplayer.app.PlayerSettingsActivity;
import cn.jianui.JianUi;

/** Playback home: local media, restored music library and an existing-session mini player. */
public final class PlayerEntryActivity extends Activity {
    private static final int OPEN_VIDEO = 41;
    private static final int OPEN_AUDIO = 42;
    private static final int OPEN_LIBRARY = 43;

    private TextView resume;
    private LinearLayout mini;
    private TextView miniTitle;
    private TextView miniStatus;
    private MaterialButton miniToggle;
    private LinearProgressIndicator miniProgress;
    private final Runnable refreshMini = this::updateMini;
    private MediaController controller;
    private ListenableFuture<MediaController> connection;
    private boolean miniVisibleLease;
    private final Player.Listener listener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) { updateMini(); }
    };
    private final MediaController.Listener controllerListener = new MediaController.Listener() {
        @Override public void onDisconnected(MediaController disconnected) {
            if (controller != disconnected) return;
            controller = null;
            connection = null;
            releaseMiniVisible();
            updateMini();
        }
    };

    @Override public void onCreate(Bundle state) {
        setTheme(cn.jianapp.common.R.style.Theme_JianHostMaterial);
        super.onCreate(state);
        if (!ModuleDataStore.installed(this, "player")) { finish(); return; }
        PlayerBackupStore.recoverPending(this);
        if (openIncoming(getIntent())) return;

        LinearLayout page = ToolUi.page(this, "播放器");
        mini = ToolUi.groupCard(this);
        mini.setBackground(ToolUi.shape(this, ToolUi.SURFACE, JianUi.GROUP_RADIUS, JianV3.VIDEO_FILL));
        miniTitle = ToolUi.text(this, "", 16);
        miniTitle.setMaxLines(1);
        miniTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ToolUi.add(this, mini, miniTitle, 0);
        miniStatus = ToolUi.subtitle(this, "");
        ToolUi.add(this, mini, miniStatus, 4);
        miniProgress = new LinearProgressIndicator(this);
        miniProgress.setTrackThickness(ToolUi.dp(this, 4));
        miniProgress.setTrackCornerRadius(ToolUi.dp(this, 2));
        miniProgress.setIndicatorColor(JianV3.VIDEO_INK);
        miniProgress.setTrackColor(JianV3.VIDEO_FILL);
        miniProgress.setMax(1000);
        miniProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ToolUi.add(this, mini, miniProgress, 8);
        miniToggle = MaterialUi.iconAction(this, AppIcons.resource("play"), "继续", this::toggleMini);
        PlayerChrome.tintAction(miniToggle);
        miniToggle.setBackgroundTintList(actionTint(JianV3.VIDEO_FILL));
        LinearLayout miniActions = new LinearLayout(this);
        miniActions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        miniActions.addView(miniToggle);
        MaterialButton openCurrent = MaterialUi.iconAction(this, AppIcons.resource("expand"), "返回播放", this::openCurrent);
        PlayerChrome.tintAction(openCurrent);
        miniActions.addView(openCurrent);
        MaterialButton stop = MaterialUi.groupRow(this, 0, "停止", this::stopMini);
        PlayerChrome.tintAction(stop);
        stop.setGravity(Gravity.CENTER);
        miniActions.addView(stop);
        ToolUi.add(this, mini, miniActions, 8);
        mini.setVisibility(View.GONE);
        ToolUi.add(this, page, mini, 0);

        resume = mediaRow(AppIcons.resource("clock"), "继续上次播放", this::resumeRecent);
        ToolUi.add(this, page, resume, 4);

        ToolUi.add(this, page, mediaTile(cn.jianapp.common.R.drawable.ic_m3_video_file,
                "选择视频", true, this::chooseVideo), 12);
        JianUi.row(this, page,
                mediaTile(AppIcons.resource("list"), "本机音乐", false, this::openLibrary),
                mediaTile(AppIcons.resource("volume"), "选择音频", false, this::chooseAudio),
                mediaTile(AppIcons.resource("globe"), "打开网址", false, this::askUrl));

        addActionGroup(page,
                mediaRow(AppIcons.resource("settings"), "播放设置",
                        () -> startActivity(new Intent(this, PlayerSettingsActivity.class))),
                mediaRow(AppIcons.resource("save"), "备份与迁移",
                        () -> startActivity(new Intent(this, PlayerBackupActivity.class))));
    }

    private MaterialButton mediaRow(int icon, String label, Runnable action) {
        MaterialButton row = MaterialUi.groupRow(this, icon, label, action);
        PlayerChrome.tintAction(row);
        return row;
    }

    private MaterialButton mediaTile(int icon, String label, boolean primary, Runnable action) {
        MaterialButton tile = mediaRow(icon, label, action);
        int container = primary ? JianV3.VIDEO_FILL : ToolUi.SURFACE;
        int foreground = primary ? JianV3.VIDEO_INK : ToolUi.TEXT_PRIMARY;
        tile.setBackgroundTintList(actionTint(container));
        tile.setTextColor(JianUi.stateColors(foreground, JianV3.VIDEO_INK));
        tile.setCornerRadius(ToolUi.dp(this, primary ? JianUi.GROUP_RADIUS : JianUi.CONTROL_RADIUS));
        tile.setGravity(Gravity.CENTER);
        tile.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_TOP);
        tile.setIconSize(ToolUi.dp(this, primary ? 36 : 24));
        tile.setIconPadding(ToolUi.dp(this, primary ? 8 : 4));
        tile.setTextSize(primary ? 18 : 14);
        tile.setMinHeight(ToolUi.dp(this, primary ? 104 : 76));
        tile.setMinimumHeight(ToolUi.dp(this, primary ? 104 : 76));
        tile.setSingleLine(false);
        int horizontal = ToolUi.dp(this, primary ? 16 : 6);
        int vertical = ToolUi.dp(this, primary ? 16 : 12);
        tile.setPaddingRelative(horizontal, vertical, horizontal, vertical);
        return tile;
    }

    private ColorStateList actionTint(int background) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},
                new int[]{android.R.attr.state_focused}, new int[]{}},
                new int[]{ToolUi.DISABLED_BG, JianV3.VIDEO_FILL, background});
    }

    private void addActionGroup(LinearLayout page, View... actions) {
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (View action : actions) {
            rows.addView(action, new LinearLayout.LayoutParams(-1, -2));
        }
        com.google.android.material.card.MaterialCardView group = MaterialUi.groupCard(this);
        group.setCardBackgroundColor(ToolUi.SURFACE);
        group.addView(rows, new android.widget.FrameLayout.LayoutParams(-1, -2));
        ToolUi.add(this, page, group, 16);
    }

    private boolean openIncoming(Intent incoming) {
        String action = incoming.getAction();
        if (!Intent.ACTION_VIEW.equals(action) && !Intent.ACTION_SEND.equals(action)) return false;
        Uri uri = Intent.ACTION_VIEW.equals(action) ? incoming.getData()
                : incoming.getParcelableExtra(Intent.EXTRA_STREAM);
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (!("content".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)
                || "https".equalsIgnoreCase(scheme) || "file".equalsIgnoreCase(scheme))) return false;
        try {
            Intent player = PlayerInput.create(this, uri, incoming.getType());
            copyInternalExtras(incoming, player);
            PlayerInput.validate(player);
            startActivity(player);
            finish();
        } catch (IllegalArgumentException | ActivityNotFoundException error) {
            ToolUi.error(this, "无法打开该媒体。请检查文件权限、网址或媒体类型。");
            return false;
        }
        return true;
    }

    private void copyInternalExtras(Intent from, Intent to) {
        String taskId = PlayerInput.taskId(from);
        if (taskId != null) to.putExtra(PlayerInput.EXTRA_TASK_ID, taskId);
        if (from.hasExtra(PlayerInput.EXTRA_POSITION_MS)) {
            to.putExtra(PlayerInput.EXTRA_POSITION_MS, PlayerInput.positionMs(from));
        }
        if (from.getBooleanExtra("resumeSession", false)) to.putExtra("resumeSession", true);
        if (from.getBooleanExtra("resumeSavedPosition", false)) to.putExtra("resumeSavedPosition", true);
    }

    private void chooseVideo() {
        choose(OPEN_VIDEO, "video/*", new String[]{
                "video/*", "application/mp4", "application/x-matroska"
        });
    }

    private void chooseAudio() {
        choose(OPEN_AUDIO, "audio/*", new String[]{"audio/*", "application/ogg"});
    }

    private void choose(int request, String type, String[] mimeTypes) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
        try { startActivityForResult(intent, request); }
        catch (ActivityNotFoundException error) {
            ToolUi.error(this, "系统未提供文件选择窗口，请从文件管理器中打开媒体。");
        }
    }

    private void openLibrary() {
        try { startActivityForResult(new Intent(this, MusicLibraryActivity.class), OPEN_LIBRARY); }
        catch (ActivityNotFoundException error) { ToolUi.error(this, "音乐库暂时无法打开。"); }
    }

    private void askUrl() {
        android.widget.EditText input = ToolUi.input(this, "https:// 或 http:// 音视频地址");
        input.setSingleLine(true);
        LinearLayout inputHolder=new LinearLayout(this);
        inputHolder.setPadding(ToolUi.dp(this,16),ToolUi.dp(this,8),ToolUi.dp(this,16),0);
        inputHolder.addView(input,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("打开网络媒体")
                .setMessage("需要登录或特定请求头的网址可能无法播放。")
                .setView(inputHolder)
                .setNegativeButton("取消", null)
                .setPositiveButton("播放", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String value = input.getText().toString().trim();
                    try {
                        Uri uri = Uri.parse(value);
                        String scheme = uri.getScheme();
                        if (!("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                            throw new IllegalArgumentException("unsupported scheme");
                        }
                        startActivity(PlayerInput.create(this, uri, null));
                        dialog.dismiss();
                    } catch (IllegalArgumentException error) {
                        input.setError("请输入不含账号密码的 http/https 音视频网址");
                    } catch (ActivityNotFoundException error) {
                        ToolUi.error(this, "播放器暂时无法打开该网址。");
                    }
                }));
        dialog.show();
    }

    private void resumeRecent() {
        SharedPreferences recent = getSharedPreferences("simple_player_recent", 0);
        String saved = recent.getString("uri", null);
        if (saved == null) { updateResumeVisibility(); return; }
        try {
            Intent player = PlayerInput.create(this, Uri.parse(saved),
                    recent.getString("type", null));
            player.putExtra("resumeSavedPosition", true);
            startActivity(player);
        } catch (IllegalArgumentException | ActivityNotFoundException error) {
            ToolUi.error(this, "上次播放的文件已不可访问。请重新选择文件或授予目录权限。");
        }
    }

    private void openCurrent() {
        if (controller == null || controller.getCurrentMediaItem() == null) return;
        MediaItem item = controller.getCurrentMediaItem();
        Uri uri = item.localConfiguration == null ? (item.mediaId.isEmpty()?null:Uri.parse(item.mediaId)) : item.localConfiguration.uri;
        String mime = item.localConfiguration == null ? null : item.localConfiguration.mimeType;
        if (uri == null) { ToolUi.error(this, "当前播放项没有可重新打开的来源。"); return; }
        try {
            Intent player = PlayerInput.create(this, uri, mime);
            player.putExtra("resumeSession", true);
            String taskId = PlaybackService.activeTaskId();
            if (taskId != null) player.putExtra(PlayerInput.EXTRA_TASK_ID, taskId);
            PlayerInput.validate(player);
            startActivity(player);
        } catch (IllegalArgumentException | ActivityNotFoundException error) {
            ToolUi.error(this, "无法重新打开当前播放页面。");
        }
    }

    private void toggleMini() {
        if (controller == null) return;
        if (controller.isPlaying()) controller.pause(); else controller.play();
        updateMini();
    }

    private void stopMini() {
        disconnectMini();
        PlaybackService.stop(this);
        updateMini();
    }

    private void connectMini() {
        if (!PlaybackService.hasSession() || controller != null || connection != null) {
            updateMini();
            return;
        }
        androidx.media3.session.SessionToken token = new androidx.media3.session.SessionToken(
                this, new android.content.ComponentName(this, PlaybackService.class));
        PlaybackService.pageVisible();
        miniVisibleLease = true;
        ListenableFuture<MediaController> pending = new MediaController.Builder(this, token)
                .setListener(controllerListener)
                .buildAsync();
        connection=pending;
        pending.addListener(() -> {
            if (connection != pending) return;
            try {
                controller = pending.get();
                if (isDestroyed() || isFinishing()) { disconnectMini(); return; }
                controller.addListener(listener);
                updateMini();
            } catch (Exception error) {
                MediaController.releaseFuture(pending);
                connection = null;
                releaseMiniVisible();
                updateMini();
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(this));
    }

    private void releaseMiniVisible() {
        if (!miniVisibleLease) return;
        miniVisibleLease = false;
        PlaybackService.pageHidden();
    }

    private void disconnectMini() {
        if (mini != null) mini.removeCallbacks(refreshMini);
        if (controller != null) {
            MediaController current = controller;
            controller = null;
            current.removeListener(listener);
            current.release();
        } else if (connection != null) {
            MediaController.releaseFuture(connection);
        }
        connection = null;
        releaseMiniVisible();
    }

    private void updateMini() {
        if (mini == null) return;
        mini.removeCallbacks(refreshMini);
        MediaItem item = controller == null ? null : controller.getCurrentMediaItem();
        if (item == null) {
            mini.setVisibility(View.GONE);
            return;
        }
        CharSequence title = item.mediaMetadata.title;
        if (android.text.TextUtils.isEmpty(title) && item.localConfiguration != null) {
            title = item.localConfiguration.uri.getLastPathSegment();
        }
        setMiniText(miniTitle, android.text.TextUtils.isEmpty(title) ? "当前媒体" : title);
        boolean playing = controller.isPlaying();
        int state = controller.getPlaybackState();
        boolean wantsPlay = controller.getPlayWhenReady();
        int statusColor = ToolUi.TEXT_SECONDARY;
        String status;
        if (state == Player.STATE_ENDED) status = "播放结束";
        else if (state == Player.STATE_BUFFERING && wantsPlay) {
            status = "正在缓冲";
            statusColor = ToolUi.WARNING;
        }
        else if (playing) status = "正在播放";
        else if (controller.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE
                && wantsPlay) {
            status = "播放暂缓";
            statusColor = ToolUi.WARNING;
        } else if (state == Player.STATE_IDLE && controller.getPlayerError() != null) {
            status = "无法播放";
            statusColor = ToolUi.ERROR;
        } else if (state == Player.STATE_IDLE) status = "未播放";
        else status = "已暂停";
        miniStatus.setTextColor(statusColor);
        long duration = controller.getDuration(), position = controller.getCurrentPosition();
        boolean known = duration > 0;
        setMiniText(miniStatus, status + " · " + PlaybackRules.time(position)
                + (known ? " / " + PlaybackRules.time(duration) : ""));
        miniProgress.setVisibility(known ? View.VISIBLE : View.GONE);
        if (known) {
            int progress = (int) Math.round(1000d * Math.max(0, Math.min(position, duration)) / duration);
            if (miniProgress.getProgress() != progress) miniProgress.setProgressCompat(progress, false);
        }
        int toggleIcon = AppIcons.resource(playing ? "pause" : "play");
        if (!Integer.valueOf(toggleIcon).equals(miniToggle.getTag())) {
            String toggleLabel = playing ? "暂停" : "继续";
            miniToggle.setIconResource(toggleIcon);
            miniToggle.setTag(toggleIcon);
            miniToggle.setContentDescription(toggleLabel);
            miniToggle.setTooltipText(toggleLabel);
        }
        mini.setVisibility(View.VISIBLE);
        if (playing) mini.postDelayed(refreshMini, 1000);
    }

    private static void setMiniText(TextView view, CharSequence value) {
        if (!android.text.TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private void updateResumeVisibility() {
        if (resume != null) resume.setVisibility(
                getSharedPreferences("simple_player_recent", 0).contains("uri")
                        ? View.VISIBLE : View.GONE);
    }

    @Override protected void onStart() {
        super.onStart();
        connectMini();
    }

    @Override protected void onResume() {
        super.onResume();
        updateResumeVisibility();
        if (PlaybackService.hasSession()) connectMini(); else updateMini();
    }

    @Override protected void onStop() {
        disconnectMini();
        super.onStop();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Temporary grant is still sufficient for this playback.
        }
        String mime = data.getType();
        if (request == OPEN_LIBRARY) mime = "audio/*";
        if (request != OPEN_VIDEO && request != OPEN_AUDIO && request != OPEN_LIBRARY) return;
        try {
            Intent player = PlayerInput.create(this, uri, mime);
            if (request == OPEN_LIBRARY) {
                if (data.getLongArrayExtra("playlistIds") != null) {
                    player.putExtra("playlistIds", data.getLongArrayExtra("playlistIds"));
                }
                if (data.getStringArrayExtra("playlistUris") != null) {
                    player.putExtra("playlistUris", data.getStringArrayExtra("playlistUris"));
                }
                player.putExtra("playlistIndex", data.getIntExtra("playlistIndex", 0));
            }
            startActivity(player);
        } catch (IllegalArgumentException | ActivityNotFoundException error) {
            ToolUi.error(this, "所选媒体不可播放，请检查文件类型或访问权限。");
        }
    }
}

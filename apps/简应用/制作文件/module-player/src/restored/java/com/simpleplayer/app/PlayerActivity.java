package com.simpleplayer.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.provider.DocumentsContract;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import cn.jianapp.AppIcons;
import cn.jianapp.JianV3;
import cn.jianui.JianUi;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.view.ViewCompat;
import androidx.media3.common.util.UnstableApi;

import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.Locale;

@androidx.annotation.OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends Activity {
    // Media overlays intentionally remain dark; page surfaces use shared light tokens.
    private static final int ACCENT=JianUi.BRAND, SECONDARY=JianUi.OUTLINE_SUBTLE, PANEL=0xe6000000;
    private int controlText() { return audioOnly?JianV3.TEXT:Color.WHITE; }
    private int controlMuted() { return audioOnly?JianV3.TEXT:SECONDARY; }
    private int controlAccent() { return audioOnly?JianV3.VIDEO_INK:ACCENT; }
    private AlertDialog.Builder playerDialog() { return audioOnly
            ?new AlertDialog.Builder(new android.view.ContextThemeWrapper(this,cn.jianapp.common.R.style.Theme_JianHostMaterial))
            :new AlertDialog.Builder(this); }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaView video;
    private MusicPanel musicPanel;
    private MusicPlaybackModule musicModule;
    private VideoPlaybackModule videoModule;
    private PlaybackModule playbackModule;
    private boolean moduleConfigured;
    private String lyricsReport = "正在检测歌词…";
    private boolean backgroundPlay;
    private boolean audioOnly, awaitingFolder;
    private int aspectMode;
    private static final String[] ASPECT_LABELS = {
        "裁切铺满", "原始比例", "拉伸至 16:9", "拉伸至 4:3", "拉伸铺满"
    };

    private Uri uri;
    private String taskId, leaseOwner;
    private boolean visibleLease;
    private int requestedStartPosition;
    // Preserve the received envelope before playlist/navigation code mutates getIntent().
    private Intent sourceIntent;
    private String sourceReferrer;
    private LocationPresenter locationPresenter;
    private SharedPreferences preferences;
    private VideoInfo info;
    private FrameLayout root;
    private FrameLayout stage;
    private LinearLayout centerControls;
    private Button centerPlayButton;
    private ImageButton openButton, aspectButton;


    private final ZoomState zoom = new ZoomState();
    private float restoredX, restoredY;
    private boolean restoreZoom;
    private LinearLayout topBar, bottomBar;
    private TextView time, hint, mediaTitle, lyricsStatus;
    private PopupWindow optionsPopup;
    private int jumpSeconds = 10, scrubStart, scrubTarget;
    private boolean scrubbing;
    private Button playButton, rotateButton, speedButton, resetButton, repeatButton, previousButton, nextButton, songButton, matchLyricsButton;
    private long[] playlistIds;
    private String[] playlistUris;
    private int playlistIndex, repeatMode;
    private SeekBar seek;
    private View touchSurface;
    private AlertDialog infoDialog;
    private int position, orientationMode, requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private int hold, rewindStart, rewindTarget;
    private long holdStarted;
    private float normalSpeed = 1f, holdSpeed = 2f;
    private boolean shouldPlay = true, ready, active, failed, dragging;
    private boolean beforeHoldPlaying, controlsVisible = true, metadataRead, dialogOpen;
    private final Runnable hideHint = () -> { if (hint != null && hold == 0) hint.setVisibility(View.GONE); };
    private final Runnable hideControls = () -> {
        if (ready && !audioOnly && shouldPlay && hold == 0 && !dragging && !dialogOpen) showControls(false);
    };
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateControls();
            if (active) handler.postDelayed(this, 250);
        }
    };
    private final Runnable rewindTick = new Runnable() {
        @Override public void run() {
            if (hold != PlaybackRules.LEFT || !ready || !active) return;
            rewindTarget = PlaybackRules.rewindPosition(rewindStart,
                    SystemClock.uptimeMillis() - holdStarted, holdSpeed);
            seekTo(rewindTarget);
            showHint("快退 " + rate(holdSpeed) + " · " + PlaybackRules.time(rewindTarget), false);
            updateControls();
            if (rewindTarget > 0) handler.postDelayed(this, 180);
        }
    };

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private String rate(float speed) { return String.format(Locale.ROOT, "%s×", speed == (int) speed ? Integer.toString((int) speed) : Float.toString(speed)); }
    private String timeline(int current, int duration) {
        return PlaybackRules.time(current) + " / " + (duration > 0 ? PlaybackRules.time(duration) : "--:--");
    }
    private RippleDrawable controlFeedback(int fill, int radius) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable focused = JianUi.shape(this, fill, radius, 0);
        focused.setStroke(dp(2), audioOnly && fill == JianV3.VIDEO_INK ? Color.WHITE : controlAccent());
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, JianUi.shape(this, fill, radius, 0));
        return new RippleDrawable(ColorStateList.valueOf(audioOnly ? PlayerChrome.RIPPLE : 0x33ffffff),
                states, JianUi.shape(this, Color.WHITE, radius, 0));
    }
    private TextView label(String value, int size) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextSize(size); v.setTextColor(controlText());
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private Button button(String value, String description) {
        Button b = new Button(this);
        b.setText(value); b.setTextSize(13); b.setTextColor(controlText());
        b.setStateListAnimator(null);b.setElevation(0);
        b.setBackground(controlFeedback(Color.TRANSPARENT, 12));
        if (!description.isEmpty()) b.setTooltipText(description);
        b.setContentDescription(description); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));b.setSingleLine(true);
        b.setPadding(dp(8), 0, dp(8), 0); b.setAllCaps(false);
        return b;
    }

    private void icon(Button button,String key) {
        button.setText("");
        if(!key.equals(button.getTag())){
            button.setForeground(AppIcons.drawable(this,key,Color.WHITE));
            button.setForegroundGravity(Gravity.CENTER);button.setTag(key);
        }
        int color = audioOnly && button == playButton ? Color.WHITE : controlText();
        button.setForegroundTintList(JianUi.stateColors(color,color));
    }
    private ImageButton iconButton(String key,String description) {
        ImageButton button=AppIcons.button(this,key,description,()->{});
        button.setImageDrawable(AppIcons.drawable(this,key,controlText()));
        button.setImageTintList(JianUi.stateColors(controlText(),controlText()));
        button.setBackground(controlFeedback(Color.TRANSPARENT, 12));return button;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (!cn.jianapp.ModuleDataStore.installed(this,"player")) { finish(); return; }
        try {
            PlayerInput.validate(getIntent());
            taskId=PlayerInput.taskId(getIntent());
            requestedStartPosition=PlayerInput.positionMs(getIntent());
        } catch (RuntimeException invalid) { showFailure(invalid instanceof IllegalArgumentException ? invalid.getMessage() : "播放输入无效。"); return; }
        leaseOwner=state==null?java.util.UUID.randomUUID().toString():state.getString("playerLeaseOwner",java.util.UUID.randomUUID().toString());
        PlayerTaskLeases.acquirePage(taskId,leaseOwner);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attributes);
        }
        hideSystemBars();
        sourceIntent = state != null ? state.getParcelable("sourceIntent") : null;
        if (sourceIntent == null) sourceIntent = new Intent(getIntent());
        sourceReferrer = state != null ? state.getString("sourceReferrer")
            : getReferrer() != null ? getReferrer().toString() : getCallingPackage();
        uri = state != null && state.containsKey("currentUri") ? Uri.parse(state.getString("currentUri"))
            : SourceLocation.receivedUri(getIntent());
        if (uri == null || (!"content".equalsIgnoreCase(uri.getScheme()) && !"file".equalsIgnoreCase(uri.getScheme())
                && !"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))) {
            showFailure("来源没有提供可播放的文件或视频网址。");
            return;
        }
        playlistIds = taskId==null?getIntent().getLongArrayExtra("playlistIds"):null;
        playlistUris = taskId==null?getIntent().getStringArrayExtra("playlistUris"):null;
        playlistIndex = getIntent().getIntExtra("playlistIndex",0);
        position=requestedStartPosition;
        preferences = PlaybackSettings.forMode(this, state != null && state.getBoolean("audioOnly"));
        if(state==null && !getIntent().hasExtra(PlayerInput.EXTRA_POSITION_MS) && getIntent().getBooleanExtra("resumeSavedPosition",false)) {
            SharedPreferences recent=getSharedPreferences("simple_player_recent",0);
            if(uri.toString().equals(recent.getString("uri",null))) position=recent.getInt("position",0);
        }
        backgroundPlay = preferences.getBoolean("backgroundPlay", state != null && state.getBoolean("audioOnly"));
        shouldPlay = true;
        normalSpeed = preferences.getFloat("normalSpeed", 1f);
        holdSpeed = preferences.getFloat("holdSpeed", 2f);
        jumpSeconds = PlaybackRules.validJump(preferences.getInt("jumpSeconds", 10));
        aspectMode = Math.max(0, Math.min(4, preferences.getInt("aspectMode", 1)));
        if (state != null && state.containsKey("screenBrightness")) {
            WindowManager.LayoutParams attributes = getWindow().getAttributes();
            attributes.screenBrightness = state.getFloat("screenBrightness", -1); getWindow().setAttributes(attributes);
        }
        if (state != null) {
            position = state.getInt("position");
            awaitingFolder = state.getBoolean("awaitingFolder");
            zoom.scale = state.getFloat("zoomScale", 1);
            restoredX = state.getFloat("zoomX");
            restoredY = state.getFloat("zoomY");
            restoreZoom = true;
            shouldPlay = state.getBoolean("playing", true);
            orientationMode = state.getInt("orientationMode");
            requestedOrientation = state.getInt("requestedOrientation", ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
                setRequestedOrientation(requestedOrientation);
        }
        createUi();
        video.setInputMetadata(getIntent().getType(),taskId);
        if(playlistUris!=null) video.setPlaylist(playlistUris,playlistIndex);
        else video.setPlaylist(playlistIds,playlistIndex);
        video.resumeSession(state != null || getIntent().getBooleanExtra("resumeSession", false));
        video.setEvents(new MediaView.Events() {
            @Override public void prepared() {
                ready = true;
                audioOnly = video.isAudioOnly();
                configureModule();
                musicPanel.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
                if (video.resumedSession()) { position = video.getCurrentPosition(); shouldPlay = video.wantsPlay(); }
                if (!video.resumedSession() && requestedStartPosition > 0 && !video.canSeek()) {
                    showFailure("此媒体不支持从指定位置播放，请从头打开。"); return;
                }
                if (audioOnly) {
                    zoom.reset(); applyZoom();
                    requestOrientation(false);
                }
                if (position > 0) seekTo(position);
                repeatMode = audioOnly ? Math.max(0, Math.min(2, preferences.getInt("repeatMode",0))) : 0;
                video.setRepeatMode(repeatMode);
                applySpeed(normalSpeed, shouldPlay && (active || backgroundPlay));
                if (metadataRead) autoOrient();
                updateControls(); scheduleHide();
            }
            @Override public void itemChanged(Uri next) {
                if (next.equals(uri)) return;
                uri = next; getIntent().setData(next);
                position = 0; metadataRead = false; info = null;
                lyricsReport = "正在检测歌词…";
                if(lyricsStatus!=null) lyricsStatus.setText("歌词 · 正在检测");
                mediaTitle.setText("正在读取…");
                if (audioOnly) musicPanel.setLyrics("正在读取歌词…");
                readMediaInfo();
                updateControls();
            }
            @Override public void completed() {
                finishHold(false);
                shouldPlay = false;
                applySpeed(normalSpeed, false);
                position = video.getDuration();
                showControls(true); updateControls();
            }
            @Override public void error(String reason) {
                showFailure("文件可能已移动、没有读取权限，或当前设备不支持文件的音视频编码。\n\n错误：" + reason);
            }
        });
        readMediaInfo();
    }
    private void readMediaInfo() {
        Uri readingUri = uri;
        String metadataTask=taskId;
        PlayerTaskLeases.acquire(metadataTask);
        Thread metadata = new Thread(() -> {
            try {
              VideoInfo loaded = VideoInfo.read(getApplicationContext(), readingUri);
              runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || !visibleLease || !readingUri.equals(uri)) return;
                info = loaded; metadataRead = true;
                mediaTitle.setText(info.name);
                video.setTitle(info.name);

                if (audioOnly) musicModule.load(readingUri, info, taskId, this::updateLyricsStatus);

                if (infoDialog != null && infoDialog.isShowing()) infoDialog.setMessage(info.describe(this));
                autoOrient();
              });
            } finally { PlayerTaskLeases.release(metadataTask); }
        }, "video-metadata");
        metadata.start();
    }

    private void createUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        stage = new FrameLayout(this);
        stage.setClipChildren(true);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        video = new MediaView(this);
        video.setAspectMode(aspectMode);
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        touchSurface = new View(this);
        touchSurface.setContentDescription("视频画面，左侧上下调亮度，右侧上下调音量，中间横向拖动进度，双击左右跳转，长按左右快退加速");
        stage.addView(touchSurface, new FrameLayout.LayoutParams(-1, -1));
        installGestures();
        musicModule = new MusicPlaybackModule(this);
        musicPanel = musicModule.panel;
        musicPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams musicParams = new FrameLayout.LayoutParams(-1,-1);
        musicPanel.setPadding(dp(24), dp(64), dp(24), dp(106));
        stage.addView(musicPanel,musicParams);

        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), 0, dp(6), 0);
        Button back = button("", "返回");icon(back,"back");
        topBar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        back.setOnClickListener(v -> finish());
        mediaTitle = label("正在读取…", 13);
        mediaTitle.setSingleLine(true);
        mediaTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mediaTitle.setPadding(dp(8), 0, dp(8), 0);
        mediaTitle.setShadowLayer(dp(2), 0, 1, Color.BLACK);
        topBar.addView(mediaTitle, new LinearLayout.LayoutParams(0, dp(48), 1));
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x77000000, 0x00000000}));
        Button more = button("", "更多选项");icon(more,"more");
        topBar.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        more.setOnClickListener(v -> showMenu(more));
        stage.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Just Player's compact center controls, with the original gesture behavior.
        centerControls=new LinearLayout(this);centerControls.setGravity(Gravity.CENTER);
        Button rewind=button("", "快退");icon(rewind,"rewind");
        centerControls.addView(rewind,new LinearLayout.LayoutParams(dp(56),dp(56)));rewind.setOnClickListener(v->jump(-1));
        centerPlayButton=button("","播放或暂停");icon(centerPlayButton,"pause");
        centerPlayButton.setBackground(controlFeedback(JianUi.BRAND_STRONG, 32));
        LinearLayout.LayoutParams centerParams=new LinearLayout.LayoutParams(dp(64),dp(64));centerParams.setMargins(dp(16),0,dp(16),0);
        centerControls.addView(centerPlayButton,centerParams);centerPlayButton.setOnClickListener(v->togglePlayback());
        Button forward=button("","快进");icon(forward,"forward");
        centerControls.addView(forward,new LinearLayout.LayoutParams(dp(56),dp(56)));forward.setOnClickListener(v->jump(1));
        stage.addView(centerControls,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));

        resetButton = button("回到原比例", "回到原比例并居中");
        resetButton.setTextSize(12);
        compactBackground(resetButton);
        resetButton.setVisibility(View.GONE);
        FrameLayout.LayoutParams resetParams = new FrameLayout.LayoutParams(dp(116), dp(48), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        stage.addView(resetButton, resetParams);
        resetButton.setOnClickListener(v -> {
            zoom.reset(); applyZoom(); scheduleHide();
        });
        stage.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) resetButton.getLayoutParams();
            int top = Math.max(dp(44), Math.min(Math.round((b - t) * .70f) - dp(18), (b - t) - dp(104)));
            if (params.topMargin != top) {
                params.topMargin = top;
                resetButton.setLayoutParams(params);
            }
        });
        video.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyZoom());
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x99000000}));
        bottomBar.setPadding(dp(6), 0, dp(6), dp(2));
        LinearLayout lyricRow=new LinearLayout(this); lyricRow.setGravity(Gravity.CENTER_VERTICAL);
        lyricsStatus=label("歌词 · 正在检测",12); lyricsStatus.setTextColor(SECONDARY);
        lyricsStatus.setSingleLine(true); lyricsStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        lyricsStatus.setPadding(dp(10),0,0,0);
        lyricRow.addView(lyricsStatus,new LinearLayout.LayoutParams(0,dp(48),1));
        matchLyricsButton=button("匹配歌词", "联网匹配并选择歌词");
        matchLyricsButton.setTextColor(ACCENT); matchLyricsButton.setTextSize(13);
        lyricRow.addView(matchLyricsButton,new LinearLayout.LayoutParams(dp(96),dp(48)));
        matchLyricsButton.setOnClickListener(v->showLyricSearch());
        lyricRow.setVisibility(View.GONE); bottomBar.addView(lyricRow);
        time=label("--:-- / --:--",12);
        time.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        time.setTextColor(SECONDARY);
        time.setTypeface(Typeface.MONOSPACE);
        time.setPaddingRelative(dp(8),0,dp(14),0);
        time.setMinimumHeight(dp(24));
        bottomBar.addView(time,new LinearLayout.LayoutParams(-1,-2));
        seek = new SeekBar(this);
        seek.setContentDescription("播放进度");
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        bottomBar.addView(seek, new LinearLayout.LayoutParams(-1, dp(JianUi.TOUCH_TARGET)));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        repeatButton = button("循环", "选择循环方式");
        repeatButton.setVisibility(View.GONE);
        row.addView(repeatButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        repeatButton.setOnClickListener(v->chooseRepeat());
        previousButton = button("", "上一首");icon(previousButton,"previous");
        previousButton.setVisibility(View.GONE);
        row.addView(previousButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        previousButton.setOnClickListener(v->{ video.skipPrevious(); updateControls(); });
        playButton = button("", "播放或暂停");icon(playButton,"pause");
        row.addView(playButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        playButton.setOnClickListener(v -> togglePlayback());
        nextButton = button("", "下一首");icon(nextButton,"next");
        nextButton.setVisibility(View.GONE);
        row.addView(nextButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        nextButton.setOnClickListener(v->{ video.skipNext(); updateControls(); });
        openButton=iconButton("folder","选择其他视频");
        row.addView(openButton,new LinearLayout.LayoutParams(dp(48),dp(48)));
        openButton.setOnClickListener(v->{
            finishHold(true);
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*").putExtra(Intent.EXTRA_LOCAL_ONLY,true);
            try {startActivityForResult(pick,71);}catch(ActivityNotFoundException e){showHint("系统未提供文件选择窗口",true);}
        });
        aspectButton=iconButton("ratio","播放比例");
        aspectButton.setTooltipText("播放比例");
        row.addView(aspectButton,new LinearLayout.LayoutParams(dp(48),dp(48)));aspectButton.setOnClickListener(v->chooseAspect());
        speedButton = button(rate(normalSpeed), "播放倍速");
        speedButton.setTooltipText("播放倍速");
        speedButton.setTextColor(ACCENT);speedButton.setTypeface(null,Typeface.BOLD);
        row.addView(speedButton, new LinearLayout.LayoutParams(dp(56), dp(48)));
        speedButton.setOnClickListener(v -> chooseSpeed(false));
        rotateButton = button("", "切换横竖屏");icon(rotateButton,"rotate");
        row.addView(rotateButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        rotateButton.setOnClickListener(v -> {
            finishHold(true);
            orientationMode = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 1 : 2;
            requestOrientation(orientationMode == 2);
        });
        songButton = button("", "打开音乐歌单");icon(songButton,"list");
        songButton.setVisibility(View.GONE);
        row.addView(songButton,new LinearLayout.LayoutParams(dp(56),dp(48)));
        songButton.setOnClickListener(v->startActivityForResult(new Intent(this,MusicLibraryActivity.class),60));
        bottomBar.addView(row);
        stage.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        bottomBar.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->updateMusicContentPadding());
        topBar.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->updateMusicContentPadding());
        hint = label("", 13);
        hint.setGravity(Gravity.CENTER); hint.setPadding(dp(10), dp(5), dp(10), dp(5));
        compactBackground(hint); hint.setVisibility(View.GONE);
        hint.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams hintParams = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hintParams.bottomMargin = dp(136);
        stage.addView(hint, hintParams);
        bottomBar.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            int margin = stage.getHeight() - t + dp(12);
            if (hintParams.bottomMargin != margin) {
                hintParams.bottomMargin = margin;
                hint.setLayoutParams(hintParams);
            }
        });

        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) {
                if (!ready) return;
                finishHold(true); dragging = true; video.pause();
                handler.removeCallbacks(hideControls);
            }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                if (user && ready) time.setText(timeline(progress, video.getDuration()));
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (!ready) { dragging = false; return; }
                seekTo(bar.getProgress()); dragging = false;
                if (shouldPlay && active) video.start();
                updateControls(); scheduleHide();
            }
        });
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            topBar.setPadding(dp(6) + safe.left, safe.top, dp(6) + safe.right, 0);
            musicPanel.setPadding(dp(24) + safe.left, dp(64) + safe.top, dp(24) + safe.right, dp(160) + safe.bottom);
            bottomBar.setPadding(dp(6) + safe.left, 0, dp(6) + safe.right, dp(2) + safe.bottom);
            updateMusicContentPadding();
            return insets;
        });
        setContentView(root);
        hideSystemBars();
        updateControls();
    }

    private void configureModule() {
        if (moduleConfigured && playbackModule.music() == audioOnly) return;
        playbackModule = audioOnly ? musicModule : videoModule;
        preferences = PlaybackSettings.forMode(this, audioOnly);
        backgroundPlay = preferences.getBoolean("backgroundPlay", audioOnly);
        normalSpeed = preferences.getFloat("normalSpeed", 1f);
        // Playback intent comes from opening/restoring the page, not UI module configuration.
        moduleConfigured = true;
        touchSurface.setVisibility(audioOnly ? View.GONE : View.VISIBLE);
        rotateButton.setVisibility(audioOnly ? View.GONE : View.VISIBLE);
        repeatButton.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        previousButton.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        nextButton.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        songButton.setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        ((View)lyricsStatus.getParent()).setVisibility(audioOnly ? View.VISIBLE : View.GONE);
        mediaTitle.setVisibility(audioOnly ? View.INVISIBLE : View.VISIBLE);
        speedButton.setVisibility(audioOnly ? View.GONE : View.VISIBLE);
        playButton.setTextSize(audioOnly ? 22 : 13);
        playButton.setVisibility(audioOnly?View.VISIBLE:View.GONE);
        openButton.setVisibility(audioOnly?View.GONE:View.VISIBLE);
        aspectButton.setVisibility(audioOnly?View.GONE:View.VISIBLE);
        centerControls.setVisibility(!audioOnly&&controlsVisible?View.VISIBLE:View.GONE);
        icon(previousButton,"previous");
        icon(nextButton,"next");
        previousButton.setTextSize(audioOnly ? 20 : 13);
        nextButton.setTextSize(audioOnly ? 20 : 13);
        for(Button control:new Button[]{repeatButton,previousButton,playButton,nextButton,songButton}) {
            LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)control.getLayoutParams();
            params.width=audioOnly?0:dp(48);
            params.weight=audioOnly?1:0;
            params.height=dp(48);
            control.setLayoutParams(params);
        }
        LinearLayout.LayoutParams progressParams=(LinearLayout.LayoutParams)seek.getLayoutParams();
        progressParams.height=dp(JianUi.TOUCH_TARGET); seek.setLayoutParams(progressParams);
        // The music controls remain visible on the shared light surface.
        GradientDrawable musicGlass=JianUi.shape(this,JianV3.VIDEO_FILL,JianUi.CARD_RADIUS,0);
        if(audioOnly) bottomBar.setBackground(musicGlass);
        else bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000,0x99000000}));
        FrameLayout.LayoutParams frameParams=(FrameLayout.LayoutParams)bottomBar.getLayoutParams();
        frameParams.leftMargin=audioOnly?dp(8):0;
        frameParams.rightMargin=audioOnly?dp(8):0;
        frameParams.bottomMargin=audioOnly?dp(8):0;
        bottomBar.setLayoutParams(frameParams);
        applyMusicPalette();
        if (audioOnly) {
            videoModule.restoreSystemBrightness();
            showControls(true);
            if (info != null) musicModule.load(uri, info, taskId, this::updateLyricsStatus);
        } else {
            holdSpeed = preferences.getFloat("holdSpeed", 2f);
            jumpSeconds = PlaybackRules.validJump(preferences.getInt("jumpSeconds", 10));
            aspectMode = Math.max(0, Math.min(4, preferences.getInt("aspectMode", 1)));
            video.setAspectMode(aspectMode);
        }
    }
    private void applyMusicPalette() {
        root.setBackgroundColor(audioOnly?JianV3.BACKGROUND:Color.BLACK);
        if(audioOnly)topBar.setBackgroundColor(JianV3.BACKGROUND);
        else topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x77000000,0x00000000}));
        for(int i=0;i<topBar.getChildCount();i++) {
            View child=topBar.getChildAt(i);
            if(child instanceof TextView)((TextView)child).setTextColor(controlText());
            child.setForegroundTintList(JianUi.stateColors(controlText(),controlText()));
            if(child instanceof Button && audioOnly) {
                JianUi.styleHeaderAction(this,(Button)child);
                child.setBackground(controlFeedback(Color.TRANSPARENT,12));
            }
        }
        for(Button control:new Button[]{repeatButton,previousButton,playButton,nextButton,songButton,matchLyricsButton}) {
            if(audioOnly) {
                JianUi.styleHeaderAction(this,control);
                control.setBackground(controlFeedback(control==playButton?JianV3.VIDEO_INK:Color.TRANSPARENT,16));
            }
            else {control.setTextColor(Color.WHITE);control.setBackground(controlFeedback(Color.TRANSPARENT,12));}
            int color = audioOnly && control == playButton ? Color.WHITE : controlText();
            control.setForegroundTintList(JianUi.stateColors(color,color));
        }
        lyricsStatus.setTextColor(controlMuted());time.setTextColor(controlMuted());
        matchLyricsButton.setTextColor(JianUi.stateColors(controlAccent(),controlAccent()));
        int trackColor = audioOnly ? JianV3.SURFACE : SECONDARY;
        int progressColor = controlAccent();
        ColorStateList progressTint = new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{audioOnly ? JianUi.DISABLED_TEXT : SECONDARY, progressColor});
        seek.setProgressTintList(progressTint);
        seek.setThumbTintList(progressTint);
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(trackColor));
        hint.setTextColor(controlText());compactBackground(hint);
    }
    private void updateMusicContentPadding() {
        if(!audioOnly || musicPanel==null || bottomBar==null || topBar==null)return;
        musicPanel.setPadding(dp(18)+topBar.getPaddingLeft(),Math.max(dp(64),topBar.getHeight()),
                dp(18)+topBar.getPaddingRight(),Math.max(dp(160),bottomBar.getHeight()+dp(16)));
    }
    private void installGestures() {
        videoModule = new VideoPlaybackModule(this, touchSurface, new VideoPlaybackModule.Host() {
            public boolean enabled() { return ready && active && !audioOnly && !dialogOpen; }
            public boolean holding() { return hold != 0; }
            public boolean canSeek() { return video.canSeek(); }
            public int position() { return video.getCurrentPosition(); }
            public int duration() { return video.getDuration(); }
            public void tap() { showControls(!controlsVisible); if (controlsVisible) scheduleHide(); }
            public void doubleTap(int zone) {
                if (zone == PlaybackRules.CENTER) togglePlayback(); else jump(zone);
            }
            public void beginHold(int zone) { PlayerActivity.this.beginHold(zone); }
            public void finishHold() { PlayerActivity.this.finishHold(true); }
            public void beginScrub() {
                scrubbing = true; dragging = true;
                scrubStart = video.getCurrentPosition(); scrubTarget = scrubStart;
                video.pause(); handler.removeCallbacks(hideControls);
            }
            public void previewScrub(int target) {
                scrubTarget = target; seek.setProgress(target);
                time.setText(timeline(target, video.getDuration()));
                int delta = Math.round((target - scrubStart) / 1000f);
                showHint((delta >= 0 ? "+" : "") + delta + " 秒 · " + PlaybackRules.time(target), false);
            }
            public void finishScrub(boolean commit) { PlayerActivity.this.finishScrub(commit); }
            public void pinch(float factor,float px,float py,float x,float y) {
                zoom.update(factor,px,py,x,y); applyZoom();
                showHint(String.format(Locale.ROOT,"%.0f%%",zoom.scale * 100),true);
            }
            public void keepControls() { handler.removeCallbacks(hideControls); }
            public void scheduleHide() { PlayerActivity.this.scheduleHide(); }
            public void hint(String text,boolean temporary) { showHint(text,temporary); }
        });
    }
    private void finishScrub(boolean commit) {
        if (!scrubbing) return;
        scrubbing = false; dragging = false;
        if (commit) seekTo(scrubTarget);
        if (ready && active && shouldPlay) video.start();
        hint.setVisibility(View.GONE); updateControls(); scheduleHide();
    }
    private void jump(int direction) {
        if (audioOnly || !ready || !active || !video.canSeek()) return;
        finishHold(true);
        int start = video.getCurrentPosition();
        seekTo(PlaybackRules.jumpPosition(start, direction, jumpSeconds, video.getDuration()));
        showHint((direction < 0 ? "快退 " : "快进 ") + jumpSeconds + " 秒 · " + PlaybackRules.time(position), true);
        updateControls(); scheduleHide();
    }
    private void applyZoom() {
        if (video == null || video.getWidth() == 0 || stage.getWidth() == 0) return;
        if (restoreZoom) {
            zoom.x = restoredX * stage.getWidth(); zoom.y = restoredY * stage.getHeight();
            restoreZoom = false;
        }
        zoom.clamp(video.contentWidth(), video.contentHeight(), stage.getWidth(), stage.getHeight());
        video.setPivotX(video.getWidth() / 2f); video.setPivotY(video.getHeight() / 2f);
        video.setScaleX(zoom.scale); video.setScaleY(zoom.scale);
        video.setTranslationX(zoom.x); video.setTranslationY(zoom.y);
        updateResetVisibility();
    }
    private void updateResetVisibility() {
        if (resetButton != null)
            resetButton.setVisibility(controlsVisible && !audioOnly && zoom.isTransformed() ? View.VISIBLE : View.GONE);
    }
    private void compactBackground(View view) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(audioOnly?JianV3.SURFACE:PANEL);
        background.setStroke(dp(1), audioOnly?JianV3.DIVIDER:0x20FFFFFF);
        background.setCornerRadius(dp(8));
        view.setBackground(new InsetDrawable(background, dp(3)));
    }
    private void hideSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }
    private void beginHold(int zone) {
        if (audioOnly || !ready || !active || zone == PlaybackRules.CENTER || hold != 0 || dialogOpen) return;
        if (zone == PlaybackRules.LEFT && !video.canSeek()) {
            showHint("此文件不支持拖动或快退", true); return;
        }
        beforeHoldPlaying = shouldPlay;
        hold = zone;
        handler.removeCallbacks(hideControls); handler.removeCallbacks(hideHint);
        if (zone == PlaybackRules.RIGHT) {
            if (!applySpeed(holdSpeed, true)) { hold = 0; applySpeed(normalSpeed, beforeHoldPlaying); scheduleHide(); return; }
            showHint("加速播放 " + rate(holdSpeed), false);
        } else {
            video.pause();
            rewindStart = video.getCurrentPosition();
            rewindTarget = rewindStart;
            holdStarted = SystemClock.uptimeMillis();
            handler.post(rewindTick);
        }
    }

    private void finishHold(boolean resume) {
        if (hold == 0) return;
        int oldHold = hold; hold = 0;
        handler.removeCallbacks(rewindTick);
        if (oldHold == PlaybackRules.LEFT) position = rewindTarget;
        shouldPlay = beforeHoldPlaying;
        if (ready) applySpeed(normalSpeed, resume && active && shouldPlay);
        if (hint != null) hint.setVisibility(View.GONE);
        scheduleHide();
    }

    private boolean applySpeed(float speed, boolean play) {
        if (!ready) return false;
        boolean wasPlaying = video.isPlaying();
        try {
            video.setSpeed(speed);
            if (play) video.start(); else video.pause();
            return true;
        } catch (IllegalArgumentException | IllegalStateException e) {
            if (wasPlaying) video.start(); else video.pause();
            Toast.makeText(this, "当前视频或设备不支持 " + rate(speed) + " 播放", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void togglePlayback() {
        if (!ready) return;
        finishHold(true);
        if (!shouldPlay && video.getCurrentPosition() >= video.getDuration() - 200) seekTo(0);
        shouldPlay = !shouldPlay;
        if (shouldPlay && active) video.start(); else video.pause();
        showHint(shouldPlay ? "播放" : "暂停", true);
        showControls(true); updateControls(); scheduleHide();
    }

    private void seekTo(int target) {
        if (!ready) return;
        position = Math.max(0, Math.min(target, video.getDuration()));
        if (video.canSeek()) video.seekTo(position);
    }

    private void updateControls() {
        if (video == null) return;
        if (ready && !dragging) {
            int current = hold == PlaybackRules.LEFT ? rewindTarget : video.getCurrentPosition();
            int duration = video.getDuration();
            seek.setMax(Math.max(1, duration));
            seek.setProgress(duration > 0 ? current : 0);
            if (audioOnly) musicModule.update(current);
            String progress = timeline(current, duration);
            if (!progress.contentEquals(time.getText())) time.setText(progress);
        }
        if (ready && active && hold == 0 && !dragging) shouldPlay=video.wantsPlay();
        seek.setEnabled(ready && video.canSeek());
        playButton.setEnabled(ready);
        String speed = rate(hold == PlaybackRules.RIGHT ? holdSpeed : normalSpeed);
        if (!speed.contentEquals(speedButton.getText())) speedButton.setText(speed);
        ViewCompat.setStateDescription(speedButton, speed);
        ViewCompat.setStateDescription(aspectButton, ASPECT_LABELS[aspectMode]);
        updateResetVisibility();
        icon(playButton,shouldPlay?"pause":"play");
        String playbackAction = shouldPlay ? "暂停" : "播放";
        describeControl(playButton, playbackAction);
        centerPlayButton.setEnabled(ready);
        icon(centerPlayButton,shouldPlay?"pause":"play");
        describeControl(centerPlayButton, playbackAction);
        repeatButton.setEnabled(audioOnly && ready);
        repeatButton.setText(repeatMode == 1 ? "单曲" : repeatMode == 2 ? "列表" : "循环");
        repeatButton.setTextColor(JianUi.stateColors(repeatMode==0?controlMuted():controlAccent(),controlAccent()));
        repeatButton.setContentDescription(repeatMode == 1 ? "单曲循环" : repeatMode == 2 ? "列表循环" : "不循环");
        previousButton.setEnabled(audioOnly && ready);
        nextButton.setEnabled(audioOnly && ready && video.hasNext());
        songButton.setEnabled(audioOnly);
        rotateButton.setEnabled(!audioOnly);
        describeControl(rotateButton, getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? "切换竖屏" : "切换横屏");
        if (active && ready && (shouldPlay || hold != 0))
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void describeControl(View control, String description) {
        if (!description.contentEquals(control.getContentDescription())) {
            control.setContentDescription(description);
            control.setTooltipText(description);
        }
    }

    private void showControls(boolean show) {
        controlsVisible = show;
        topBar.setVisibility(show ? View.VISIBLE : View.GONE);
        updateResetVisibility();
        bottomBar.setVisibility(show ? View.VISIBLE : View.GONE);
        centerControls.setVisibility(show&&!audioOnly?View.VISIBLE:View.GONE);
    }
    private void scheduleHide() {
        handler.removeCallbacks(hideControls);
        if (active) handler.postDelayed(hideControls, 3500);
    }
    private void showHint(String value, boolean temporary) {
        handler.removeCallbacks(hideHint);
        hint.setText(value); hint.setVisibility(View.VISIBLE);
        if (temporary) handler.postDelayed(hideHint, 1100);
    }

    private void showMenu(View anchor) {
        backgroundPlay = preferences.getBoolean("backgroundPlay", audioOnly);
        String[] all = {"播放比例    " + ASPECT_LABELS[aspectMode], "播放倍速    " + rate(normalSpeed),
                "长按倍数    " + rate(holdSpeed), "双击跳转    " + jumpSeconds + " 秒",
                audioOnly ? "音乐信息" : "视频信息", audioOnly ? "打开所在文件夹" : "打开文件所在位置", "恢复自动横竖屏",
                "后台播放    " + (backgroundPlay ? "开" : "关"), "歌词与封面检测"};
        PlaybackModule module = playbackModule != null ? playbackModule : videoModule;
        int[] actions = module.menuActions();
        String[] labels = new String[actions.length+1];
        for (int i = 0; i < actions.length; i++) labels[i] = all[actions[i]];
        labels[actions.length]="停止播放并退出";
        showPanel(anchor, audioOnly ? "音乐设置" : "视频设置", labels, -1, index -> {
            if(index==actions.length){shouldPlay=false;backgroundPlay=false;PlaybackService.stop(this);finish();return;}
            switch (actions[index]) {
                case PlaybackModule.ASPECT: chooseAspect(anchor); break;
                case PlaybackModule.SPEED: chooseSpeed(false, anchor); break;
                case PlaybackModule.HOLD: chooseSpeed(true, anchor); break;
                case PlaybackModule.JUMP: chooseJump(anchor); break;
                case PlaybackModule.INFO: showInfo(); break;
                case PlaybackModule.FOLDER: openFolder(); break;
                case PlaybackModule.ORIENTATION: orientationMode=0; autoOrient(); showHint("自动横竖屏",true); break;
                case PlaybackModule.BACKGROUND: chooseBackgroundPlay(anchor); break;
                case PlaybackModule.LYRICS: showLyricsInfo(); break;
            }
        });
    }
    private interface PanelAction { void accept(int index); }
    private void showPanel(View anchor, String title, String[] items, int selected, PanelAction action) {
        finishHold(true);
        if (optionsPopup != null) optionsPopup.dismiss();
        handler.removeCallbacks(hideControls); dialogOpen = true;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable glass = new GradientDrawable();
        glass.setColor(audioOnly?JianV3.SURFACE:PANEL); glass.setCornerRadius(dp(JianUi.CARD_RADIUS)); glass.setStroke(dp(1), audioOnly?JianV3.DIVIDER:0x25FFFFFF);
        content.setBackground(glass);
        LinearLayout titleRow=new LinearLayout(this);titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label(title, 15);heading.setTypeface(null,Typeface.BOLD);
        heading.setTextColor(controlText()); heading.setPadding(dp(8), 0, dp(8), 0);
        heading.setMinimumHeight(dp(44));
        titleRow.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        ImageButton close=iconButton("close","关闭播放设置");close.setOnClickListener(v->{if(optionsPopup!=null)optionsPopup.dismiss();});
        titleRow.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));content.addView(titleRow);
        boolean mainMenu="视频设置".equals(title)||"音乐设置".equals(title);
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            String[] parts=items[i].split("    ",2);String name=parts[0],value=parts.length==2?parts[1]:"";
            LinearLayout item=new LinearLayout(this);item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(8),0,dp(8),0);item.setMinimumHeight(dp(48));
            item.setBackground(controlFeedback(i==selected?(audioOnly?JianV3.VIDEO_FILL:JianUi.RIPPLE):Color.TRANSPARENT,10));
            item.setSelected(i == selected);
            if(mainMenu){ImageView icon=AppIcons.image(this,panelIcon(name),controlMuted(),20);LinearLayout.LayoutParams iconParams=new LinearLayout.LayoutParams(dp(20),dp(20));iconParams.rightMargin=dp(12);item.addView(icon,iconParams);}
            TextView label=label(name,14);label.setTextColor(i==selected?controlAccent():controlText());label.setMaxLines(2);
            item.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            if(!value.isEmpty()){TextView current=label(value,12);current.setTextColor(controlMuted());current.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);current.setMaxLines(2);current.setMaxWidth(dp(104));current.setPaddingRelative(dp(8),dp(4),dp(2),dp(4));item.addView(current,new LinearLayout.LayoutParams(-2,-2));}
            else if(i==selected)item.addView(AppIcons.image(this,"check",controlAccent(),20),new LinearLayout.LayoutParams(dp(20),dp(20)));
            item.setContentDescription(name+(value.isEmpty()?"":"，当前"+value)+(i==selected?"，已选择":""));
            item.setFocusable(true);item.setClickable(true);
            content.addView(item, new LinearLayout.LayoutParams(-1, -2));
            item.setOnClickListener(v -> {
                if (optionsPopup != null) optionsPopup.dismiss();
                handler.post(() -> { if (!isFinishing() && !isDestroyed()) action.accept(index); });
            });
            if(mainMenu&&i==3){View divider=new View(this);divider.setBackgroundColor(audioOnly?JianV3.DIVIDER:0x20ffffff);LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,dp(1));line.setMargins(dp(8),dp(6),dp(8),dp(6));content.addView(divider,line);}
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false); scroll.addView(content);
        Rect safe = new Rect(0, topBar.getPaddingTop(), root.getWidth(), root.getHeight());
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        if (insets != null) {
            androidx.core.graphics.Insets cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            safe.left += cutout.left;
            safe.right -= cutout.right;
            safe.bottom -= cutout.bottom;
        }
        safe.inset(dp(8), dp(4));
        int[] rootLocation = new int[2], anchorLocation = new int[2];
        root.getLocationInWindow(rootLocation);
        anchor.getLocationInWindow(anchorLocation);
        int width = Math.max(1, Math.min(dp(mainMenu?316:280), safe.width()));
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int anchorTop = anchorLocation[1] - rootLocation[1];
        int anchorBottom = anchorTop + anchor.getHeight();
        int below = safe.bottom - anchorBottom - dp(4);
        int above = anchorTop - safe.top - dp(4);
        boolean placeBelow = below >= content.getMeasuredHeight() || below >= above;
        int height = Math.max(1, Math.min(content.getMeasuredHeight(), placeBelow ? below : above));
        int x = Math.max(safe.left, Math.min(anchorLocation[0] - rootLocation[0]
                + anchor.getWidth() - width, safe.right - width));
        int y = placeBelow ? anchorBottom + dp(4) : anchorTop - height - dp(4);
        y = Math.max(safe.top, Math.min(y, safe.bottom - height));
        PopupWindow popup = new PopupWindow(scroll, width, height, true);
        optionsPopup = popup;
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true); popup.setElevation(dp(3));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        popup.setOnDismissListener(() -> {
            if (optionsPopup == popup) optionsPopup = null;
            dialogOpen = false; hideSystemBars(); scheduleHide();
        });
        popup.showAtLocation(root, Gravity.TOP | Gravity.LEFT, rootLocation[0] + x, rootLocation[1] + y);
    }
    private String panelIcon(String name){
        if(name.contains("比例"))return "ratio";
        if(name.contains("倍速")||name.contains("倍数"))return "forward";
        if(name.contains("跳转"))return "rewind";
        if(name.contains("后台"))return "player";
        if(name.contains("文件夹")||name.contains("位置"))return "folder";
        if(name.contains("横竖屏"))return "rotate";
        return "info";
    }
    private void chooseRepeat() {
        if (!audioOnly) return;
        String[] choices = {"不循环", "单曲循环", "列表循环"};
        showPanel(repeatButton, "循环方式", choices, repeatMode, index -> {
            repeatMode = index;
            preferences.edit().putInt("repeatMode",index).apply();
            video.setRepeatMode(index);
            updateControls();
            showHint(choices[index],true);
        });
    }
    private void chooseBackgroundPlay(View anchor) {
        showPanel(anchor, "切到后台继续播放", new String[]{"开", "关"}, backgroundPlay ? 0 : 1, index -> {
            backgroundPlay = index == 0;
            preferences.edit().putBoolean("backgroundPlay", backgroundPlay).apply();
            showHint(backgroundPlay ? "后台继续播放" : "切到后台暂停", true);
        });
    }    private void showLyricsInfo() {
        if (!audioOnly) { showHint("歌词检测用于音乐文件", true); return; }
        dialogOpen = true;
        AlertDialog dialog = playerDialog().setTitle("歌词与封面检测")
                .setMessage(lyricsReport).setPositiveButton("关闭", null).create();
        dialog.setOnDismissListener(d -> { dialogOpen=false; hideSystemBars(); scheduleHide(); });
        dialog.show();
        TextView message=dialog.findViewById(android.R.id.message);
        if(message!=null) message.setTextSize(13);
        styleDialog(dialog);
    }
    private void updateLyricsStatus(String report) {
        lyricsReport=report;
        if(lyricsStatus==null) return;
        boolean found=report.contains("已找到") || report.contains("检测到内嵌歌词")
                || report.contains("已使用此前选择");
        lyricsStatus.setText(found?"歌词 · 已找到":"歌词 · 尚未找到");
    }
    private void showLyricSearch() {
        if(!audioOnly || uri==null) return;
        EditText query=JianUi.input(this,"输入歌名和歌手"); query.setSingleLine(true); query.setTextSize(15);
        query.setText(info==null?"":LyricsQuery.build(info.title,info.artist,info.name));
        query.setSelectAllOnFocus(true); query.setHint("输入歌名和歌手");
        LinearLayout holder=new LinearLayout(this); holder.setPadding(dp(18),dp(8),dp(18),0);
        holder.addView(query,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog=playerDialog().setTitle("匹配歌词")
                .setMessage("联网查找前，请核对歌名和歌手。")
                .setView(holder).setNegativeButton("取消",null)
                .setPositiveButton("查找",(d,which)->searchLyrics(query.getText().toString())).create();
        dialog.show();
        styleDialog(dialog);
    }
    private void searchLyrics(String phrase) {
        String query=phrase.trim();
        if(query.isEmpty()) { Toast.makeText(this,"请输入歌名或歌手",Toast.LENGTH_SHORT).show(); return; }
        long measuredDuration=video==null?0:video.getDuration();
        final long songDuration=measuredDuration>0?measuredDuration:info==null?0:info.duration;
        if(songDuration<=0) {
            AlertDialog dialog=playerDialog().setTitle("尚未读取到歌曲时长")
                .setMessage("请等歌曲加载完成后重试，未确定时长时不会提供未经筛选的歌词。")
                .setPositiveButton("知道了",null).show(); styleDialog(dialog); return;
        }
        Uri readingUri=uri;
        matchLyricsButton.setEnabled(false); matchLyricsButton.setText("查找中…");
        new Thread(()->{
            java.util.List<LyricsMatcher.Candidate> found=null; String error=null;
            try { found=LyricsMatcher.search(query,songDuration); }
            catch(Exception problem) { error=problem.getMessage(); }
            java.util.List<LyricsMatcher.Candidate> results=found;
            String failure=error;
            runOnUiThread(()->{
                if(isDestroyed() || isFinishing() || !readingUri.equals(uri)) return;
                matchLyricsButton.setEnabled(true); matchLyricsButton.setText("匹配歌词");
                if(failure!=null) { AlertDialog dialog=playerDialog().setTitle("歌词查询未完成")
                        .setMessage(failure).setPositiveButton("重试",(d,which)->{
                            if(readingUri.equals(uri)) searchLyrics(query);
                        }).setNeutralButton("修改关键词",(d,which)->showLyricSearch())
                        .setNegativeButton("关闭",null).show(); styleDialog(dialog); }
                else if(results==null || results.isEmpty()) { AlertDialog dialog=playerDialog()
                        .setMessage("未找到与当前歌曲时长相差不超过 5 秒的歌词。可以核对歌名或歌手后重试。")
                        .setPositiveButton("修改关键词",(d,which)->showLyricSearch())
                        .setNegativeButton("关闭",null).show(); styleDialog(dialog); }
                else showLyricCandidates(readingUri,results);
            });
        },"lyrics-match").start();
    }
    private void showLyricCandidates(Uri readingUri,java.util.List<LyricsMatcher.Candidate> results) {
        String[] labels=new String[results.size()];
        for(int i=0;i<labels.length;i++) labels[i]=results.get(i).label();
        AlertDialog dialog=playerDialog().setTitle("选择歌词（时长差 ≤ 5 秒）")
                .setItems(labels,(d,index)->{
                    if(!readingUri.equals(uri)) return;
                    LyricsMatcher.Candidate choice=results.get(index);
                    try {
                        LyricsMatcher.save(this,readingUri,choice);
                        musicModule.useLyrics(choice.lyrics);
                        updateLyricsStatus("已使用此前选择的在线歌词 · "+choice.title+" / "+choice.artist);
                        showHint("已选择歌词",true);
                    } catch(Exception error) { Toast.makeText(this,"保存歌词失败",Toast.LENGTH_LONG).show(); }
                })
                .setNeutralButton("换关键词",(d,which)->showLyricSearch())
                .setNegativeButton("取消",null).create();
        dialog.show();
        styleDialog(dialog);
    }
    private void chooseJump(View anchor) {
        int[] values = {10, 20, 30, 60};
        String[] labels = {"10 秒", "20 秒", "30 秒", "60 秒"};
        int selected = 0;
        for (int i = 0; i < values.length; i++) if (values[i] == jumpSeconds) selected = i;
        showPanel(anchor, "双击快进 / 快退", labels, selected, index -> {
            jumpSeconds = values[index];
            preferences.edit().putInt("jumpSeconds", jumpSeconds).apply();
        });
    }
    private void chooseAspect() {
        chooseAspect(aspectButton);
    }
    private void chooseAspect(View anchor) {
        if (audioOnly) { showHint("音乐使用竖屏播放", true); return; }
        showPanel(anchor, "播放比例", ASPECT_LABELS, aspectMode, this::selectAspect);
    }
    private void selectAspect(int mode) {
        if (audioOnly) return;
        finishHold(true);
        aspectMode = mode;
        preferences.edit().putInt("aspectMode", mode).apply();
        video.setAspectMode(mode);
        zoom.reset(); applyZoom();
        ViewCompat.setStateDescription(aspectButton, ASPECT_LABELS[aspectMode]);
        showHint(ASPECT_LABELS[aspectMode], true);
        showControls(true); scheduleHide();
    }

    private void chooseSpeed(boolean longPress) {
        chooseSpeed(longPress, speedButton);
    }
    private void chooseSpeed(boolean longPress, View anchor) {
        float[] values = longPress ? new float[]{1.5f, 2f, 3f, 4f, 5f} : new float[]{.5f, .75f, 1f, 1.25f, 1.5f, 2f, 3f};
        String[] labels = new String[values.length];
        int selected = -1;
        for (int i = 0; i < values.length; i++) {
            labels[i] = rate(values[i]);
            if (values[i] == (longPress ? holdSpeed : normalSpeed)) selected = i;
        }
        showPanel(anchor, longPress ? "长按倍数（加速 / 快退）" : "播放倍速", labels, selected, index -> {
            float value = values[index];
            if (longPress) {
                holdSpeed = value; preferences.edit().putFloat("holdSpeed", value).apply();
                showHint("长按 " + rate(value), true);
            } else if (!ready || applySpeed(value, shouldPlay && active)) {
                normalSpeed = value; preferences.edit().putFloat("normalSpeed", value).apply();
                showHint("倍速 " + rate(value), true);
            }
            updateControls();
        });
    }
    private void openFolder() {
        finishHold(false);
        shouldPlay = false;
        if (ready) { position = video.getCurrentPosition(); video.pause(); }
        showControls(true); updateControls();
        if (audioOnly) {
            awaitingFolder = true;
            startActivityForResult(new Intent(this, FolderActivity.class).setData(uri), 40);
            return;
        }
        if (locationPresenter == null) locationPresenter = new LocationPresenter(this);
        locationPresenter.open(uri, uri.equals(SourceLocation.receivedUri(sourceIntent)) ? sourceReferrer : null);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==71) {
            if(result==RESULT_OK&&data!=null&&data.getData()!=null) {
                Uri selected=data.getData();
                try{getContentResolver().takePersistableUriPermission(selected,data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                Intent next=new Intent(this,PlayerActivity.class).setAction(Intent.ACTION_VIEW).setDataAndType(selected,data.getType()).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                next.setClipData(android.content.ClipData.newRawUri("视频",selected));startActivity(next);finish();
            }
            return;
        }
        if (request == 60) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                Intent next=new Intent(this,PlayerActivity.class).setData(data.getData())
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                next.putExtra("playlistIds",data.getLongArrayExtra("playlistIds"));
                next.putExtra("playlistUris",data.getStringArrayExtra("playlistUris"));
                next.putExtra("playlistIndex",data.getIntExtra("playlistIndex",0));
                startActivity(next); finish();
            }
            return;
        }
        if (request != 40) return;
        awaitingFolder = false;
        if (result == RESULT_OK && data != null && data.getData() != null) {
            if (data.getBooleanExtra("playNow", false)) {
                Intent next = new Intent(this, PlayerActivity.class).setData(data.getData());
                next.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(next); finish(); return;
            }
            Uri selected=data.getData();
            if(!selected.equals(uri)) {
                PlayerTaskLeases.releasePage(leaseOwner);taskId=null;
                getIntent().removeExtra(PlayerInput.EXTRA_TASK_ID);getIntent().removeExtra("taskId");
                getIntent().removeExtra(PlayerInput.EXTRA_POSITION_MS);
                position=0;requestedStartPosition=0;
                String mime=data.getType();
                if(mime==null)try{mime=getContentResolver().getType(selected);}catch(RuntimeException ignored){}
                getIntent().setDataAndType(selected,mime);
                video.setInputMetadata(mime,null);video.setStartPosition(0);
            }
            uri = selected;
            getIntent().setDataAndType(uri,getIntent().getType());
        }
        readMediaInfo();
        shouldPlay = false;
        if (video != null && !failed) { ready = false; video.setVideoURI(uri,shouldPlay); }
    }
    private void showInfo() {
        dialogOpen = true; handler.removeCallbacks(hideControls);
        infoDialog = playerDialog().setTitle("音视频信息")
                .setMessage(info == null ? "正在读取媒体信息…" : info.describe(this))
                .setPositiveButton("关闭", null).create();
        infoDialog.setOnDismissListener(d -> { dialogOpen = false; infoDialog = null; scheduleHide(); });
        infoDialog.show();
        TextView message = infoDialog.findViewById(android.R.id.message);
        if (message != null) { message.setTextIsSelectable(true); message.setTextSize(13); }
        styleDialog(infoDialog);
    }

    private void styleDialog(AlertDialog dialog){
        GradientDrawable surface=new GradientDrawable();surface.setColor(audioOnly?JianV3.SURFACE:PANEL);surface.setCornerRadius(dp(JianUi.CARD_RADIUS));surface.setStroke(dp(1),audioOnly?JianV3.DIVIDER:0x25ffffff);
        if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawable(surface);dialog.getWindow().setLayout(Math.min(dp(360),getResources().getDisplayMetrics().widthPixels-dp(32)),-2);dialog.getWindow().setDimAmount(.25f);}
        for(int which:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL}){Button control=dialog.getButton(which);if(control!=null){control.setTextColor(controlAccent());control.setMinHeight(dp(48));}}
        TextView message=dialog.findViewById(android.R.id.message);if(message!=null){message.setTextColor(controlText());message.setTextSize(14);}
    }

    private void autoOrient() {
        if (audioOnly) { if (active) requestOrientation(false); return; }
        if (orientationMode != 0 || !metadataRead || !active) return;
        if (info != null && info.metadataAvailable)
            requestOrientation(PlaybackRules.landscape(info.width, info.height, info.rotation));
        else if (ready && video.getVideoWidth() > 0 && video.getVideoHeight() > 0)
            requestOrientation(video.getVideoWidth() > video.getVideoHeight());
    }
    private void requestOrientation(boolean landscape) {
        int target = landscape ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        if (requestedOrientation == target) return;
        if (ready) position = video.getCurrentPosition();
        requestedOrientation = target;
        setRequestedOrientation(target);
    }

    private void showFailure(String message) {
        if (failed || isFinishing()) return;
        finishHold(false); ready = false; failed = true; shouldPlay = false;
        handler.removeCallbacks(rewindTick); handler.removeCallbacks(hideControls);
        if (video != null) video.stopPlayback();
        if (video != null) PlaybackService.stop(this);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        AlertDialog dialog=playerDialog().setTitle("无法播放").setMessage(message)
                .setPositiveButton("返回", (d, w) -> finish()).setOnCancelListener(d -> finish()).show();styleDialog(dialog);
    }

    @Override protected void onStart() {
        super.onStart();
        if(video!=null && !failed) PlayerTaskLeases.acquirePage(taskId,leaseOwner);
        if (video != null && !failed && !visibleLease) { visibleLease=true;PlaybackService.pageVisible(); }
        if (video != null && !failed && !awaitingFolder) {
            try { video.setStartPosition(position); video.setVideoURI(uri,shouldPlay); }
            catch (RuntimeException e) { showFailure("无法读取视频，请从文件管理器重新打开。"); }
        }
    }
    @Override protected void onResume() {
        super.onResume(); active = true;
        hideSystemBars();
        if (ready && shouldPlay) video.start();
        if (video != null) {
            handler.post(ticker); autoOrient(); scheduleHide();
        }
    }
    @Override protected void onPause() {
        if (ready && hold == 0 && !dragging && !isChangingConfigurations())
            shouldPlay = video.wantsPlay();
        active = false;
        finishScrub(false);
        if (optionsPopup != null) optionsPopup.dismiss();
        finishHold(false);
        if (ready) {
            position = video.getCurrentPosition();
            if(taskId==null) getSharedPreferences("simple_player_recent",0).edit().putString("uri",uri.toString())
                .putString("type",getIntent().getType()).putInt("position",position).apply();
        }
        // Also pause a pending connection/preparing item; READY may arrive after the page leaves.
        if (video != null && !failed) {
            if (!isChangingConfigurations() && !backgroundPlay) { shouldPlay = false; video.pause(); }
            else if (ready && shouldPlay) video.start();
        }
        dragging = false;
        handler.removeCallbacks(ticker); handler.removeCallbacks(hideControls);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }
    @Override protected void onStop() {
        ready = false;
        if (video != null) video.stopPlayback();
        if(visibleLease){visibleLease=false;PlaybackService.pageHidden();}
        super.onStop();
    }
    @Override protected void onDestroy() {
        if(!isChangingConfigurations()) PlayerTaskLeases.releasePage(leaseOwner);
        if (locationPresenter != null) locationPresenter.dispose();
        if (musicModule != null) musicModule.dispose();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("playerLeaseOwner",leaseOwner);
        state.putParcelable("sourceIntent", sourceIntent);
        state.putString("sourceReferrer", sourceReferrer);
        if (uri != null) state.putString("currentUri", uri.toString());
        if (ready) position = hold == PlaybackRules.LEFT ? rewindTarget : video.getCurrentPosition();
        state.putInt("position", position);
        state.putBoolean("awaitingFolder", awaitingFolder);
        state.putBoolean("audioOnly", audioOnly);
        state.putFloat("screenBrightness", getWindow().getAttributes().screenBrightness);
        state.putBoolean("playing", hold != 0 ? beforeHoldPlaying : shouldPlay);
        state.putFloat("zoomScale", zoom.scale);
        state.putFloat("zoomX", stage != null && stage.getWidth() > 0 ? zoom.x / stage.getWidth() : 0);
        state.putFloat("zoomY", stage != null && stage.getHeight() > 0 ? zoom.y / stage.getHeight() : 0);
        state.putInt("orientationMode", orientationMode);
        state.putInt("requestedOrientation", requestedOrientation);
        super.onSaveInstanceState(state);
    }
}








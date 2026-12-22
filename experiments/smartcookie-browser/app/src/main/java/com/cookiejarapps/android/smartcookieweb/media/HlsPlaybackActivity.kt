package com.cookiejarapps.android.smartcookieweb.media

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.text.Layout
import android.text.format.DateUtils
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.ui.SubtitleView
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadHandoff
import com.cookiejarapps.android.smartcookieweb.downloads.showDownloadConfirmation
import com.simpleplayer.app.PlaybackRules
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import mozilla.components.ui.icons.R as Icons

@androidx.annotation.OptIn(UnstableApi::class)
internal class HlsPlaybackActivity : AppCompatActivity() {
    private lateinit var source: String
    private var sourceReferrer: String? = null
    private var hls = false
    private var local = false
    private lateinit var preview: PreviewSource
    private lateinit var cacheStatus: TextView
    private lateinit var stage: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var subtitles: SubtitleView
    private lateinit var seekFeedback: ImageView
    private lateinit var status: TextView
    private lateinit var controls: LinearLayout
    private lateinit var timelineRow: LinearLayout
    private lateinit var timeline: AppCompatSeekBar
    private lateinit var elapsed: TextView
    private lateinit var seekBack: android.widget.ImageButton
    private lateinit var seekForward: android.widget.ImageButton
    private lateinit var liveRow: LinearLayout
    private lateinit var liveStatus: TextView
    private lateinit var goLive: MaterialButton
    private lateinit var quality: MaterialButton
    private lateinit var download: View
    private lateinit var more: View
    private lateinit var toggle: android.widget.ImageButton
    private lateinit var mute: android.widget.ImageButton
    private lateinit var pip: View
    private var player: ExoPlayer? = null
    private var videoSize = VideoSize.UNKNOWN
    private var hasVideoFrame = false
    private var position = 0L
    private var playOnStart = true
    private var preferredSpeed = 1f
    private var muted = false
    private var restoreSpeed = false
    private var failure: HlsPlaybackFailure? = null
    private val failed get() = failure != null
    private var attemptedLiveRecovery = false
    private var dragging = false
    private var cancelledDrag = false
    private var qualityAvailable = false
    private var speedAvailable = false
    private var muteAvailable = false
    private var audioAvailable = false
    private var subtitleAvailable = false
    private var downloadAvailable = false
    private var qualityDialog: AlertDialog? = null
    private var speedDialog: AlertDialog? = null
    private var audioDialog: AlertDialog? = null
    private var subtitleDialog: AlertDialog? = null
    private var downloadDialog: AlertDialog? = null
    private var moreMenu: PopupMenu? = null
    private var videoOverride: TrackSelectionOverride? = null
    private var requestedHeight = 0
    private var qualitySwitchPositionMs = C.TIME_UNSET
    private var qualitySwitchPlayWhenReady = false
    private var resumePoint: PlaybackResumeStore.Point? = null
    private var resumeDialog: AlertDialog? = null
    private val qualitySwitchFallback = Runnable {
        player?.let { current ->
            if (qualitySwitchPositionMs != C.TIME_UNSET) {
                val target = qualitySwitchPositionMs
                qualitySwitchPositionMs = C.TIME_UNSET
                if (!current.isCurrentMediaItemLive && target > 0 && kotlin.math.abs(current.currentPosition - target) > 1_500) {
                    current.seekTo(target)
                }
                current.playWhenReady = qualitySwitchPlayWhenReady
            }
        }
    }
    private var audioOverride: TrackSelectionOverride? = null
    private var subtitleOverride: TrackSelectionOverride? = null
    private var subtitlesOff = false
    private var pipActions: PipActions? = null
    private val liveWindow = Timeline.Window()
    private val hideSeekFeedback = Runnable { seekFeedback.isVisible = false }
    private val timelineTick = Runnable { renderTimeline() }
    private val speedFormatter by lazy { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }

    private data class VideoQuality(val height: Int, val bitrate: Int, val override: TrackSelectionOverride)
    private data class TrackChoice(val name: String, val override: TrackSelectionOverride)

    private enum class PlaybackControl(val label: Int, val icon: Int) {
        Play(R.string.jian_playback_play, Icons.drawable.mozac_ic_play_fill_24),
        Pause(R.string.jian_playback_pause, Icons.drawable.mozac_ic_pause_24),
        Retry(R.string.jian_playback_retry, R.drawable.jian_chrome_reload),
        Back(R.string.jian_playback_backward_description, Icons.drawable.mozac_ic_seek_backward_fill_24),
        Forward(R.string.jian_playback_forward_description, Icons.drawable.mozac_ic_seek_forward_fill_24),
    }

    private lateinit var infoPanel: View
    private lateinit var centerButtons: View
    private lateinit var bottomBar: View
    private lateinit var saveButton: View
    private lateinit var speedButton: TextView
    private lateinit var lockButton: TextView
    private var locked = false
    private var showingControls = true
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val hideControls = Runnable {
        if (player?.isPlaying == true && !dragging && !isInPictureInPictureMode &&
            !getSystemService(android.view.accessibility.AccessibilityManager::class.java).isTouchExplorationEnabled) {
            showingControls = false
            syncChrome()
        }
    }

    private fun reveal() {
        showingControls = true
        stage.removeCallbacks(hideControls)
        stage.postDelayed(hideControls, 3600)
        syncChrome()
    }

    private fun syncChrome() {
        if (!::infoPanel.isInitialized) return
        val full = isInPictureInPictureMode || landscape
        val root = stage.parent as LinearLayout
        if (!landscape) locked = false
        if ((controls.parent === root) == landscape) {
            (controls.parent as android.view.ViewGroup).removeView(controls)
            if (landscape) stage.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            else root.addView(controls, 0, LinearLayout.LayoutParams(-1, -2))
        }
        lockButton.isVisible = landscape && showingControls && !isInPictureInPictureMode
        lockButton.text = if (locked) "解锁" else "锁定"
        infoPanel.isVisible = !full
        centerButtons.isVisible = !isInPictureInPictureMode && showingControls && !locked
        bottomBar.isVisible = centerButtons.isVisible
        controls.isVisible = !isInPictureInPictureMode && (!landscape || showingControls && !locked)
        saveButton.isVisible = downloadAvailable
        val params = stage.layoutParams as LinearLayout.LayoutParams
        val weight = if (full) 1f else 0f
        val height = if (full) 0 else minOf(resources.displayMetrics.widthPixels * 9 / 16, resources.displayMetrics.heightPixels / 2)
        if (params.weight != weight || params.height != height) {
            params.weight = weight
            params.height = height
            stage.layoutParams = params
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::infoPanel.isInitialized) {
            controls.requestLayout()
            reveal()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        local = intent.data?.scheme == "content"
        hls = !local && intent.getBooleanExtra(IS_HLS, false)
        val address = if (local) intent.dataString else intent.dataString?.let { JianDownloadHandoff.publicUrl(it, privateMode = false) }
        if (address == null) { finish(); return }
        source = address
        requestedHeight = savedInstanceState?.getInt("qualityHeight") ?: intent.getIntExtra("qualityHeight", 0)
        sourceReferrer = hlsRequestHeaders(intent.getStringExtra(SOURCE_REFERRER))["Referer"]
        position = savedInstanceState?.getLong(POSITION) ?: intent.getLongExtra(POSITION, 0L)
        if (!local && savedInstanceState == null && position <= 0) resumePoint = PlaybackResumeStore.find(this, source)
        preview = PreviewSource(applicationContext, source, sourceReferrer)
        if (!local) PreviewCache.watch(this)
        playOnStart = savedInstanceState?.getBoolean(PLAY, true) ?: true
        preferredSpeed = savedInstanceState?.getFloat(SPEED, 1f)?.takeIf { it in SPEEDS } ?: 1f
        muted = savedInstanceState?.getBoolean(MUTED) ?: false
        subtitlesOff = savedInstanceState?.getBoolean(SUBTITLES_OFF) ?: false
        val size = JianChromeStyle.dp(this, 48)
        surface = SurfaceView(this)
        subtitles = SubtitleView(this).apply {
            setUserDefaultStyle()
            setUserDefaultTextSize()
        }
        val seekTone = JianChromeStyle.Tone.Reading
        seekFeedback = ImageView(this).apply {
            background = JianChromeStyle.background(this@HlsPlaybackActivity, radius = 16, tone = seekTone)
            imageTintList = ColorStateList.valueOf(getColor(seekTone.ink))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isVisible = false
        }
        stage = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(subtitles, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addView(seekFeedback, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitVideo() }
        }
        attachVideoSeekGesture()
        status = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.jian_browser_ink))
            setPadding(size / 3, size / 4, size / 3, size / 4)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        cacheStatus = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.jian_browser_muted))
            setPadding(0, size / 10, 0, 0)
            isVisible = false
        }
        timelineRow = createTimeline(size)
        liveRow = createLiveRow(size)
        fun icon(drawable: Int, label: Int, click: () -> Unit) =
            JianChromeStyle.icon(this, drawable, getString(label), JianChromeStyle.Tone.Reading, click = click)
        toggle = icon(PlaybackControl.Play.icon, PlaybackControl.Play.label) {
            val current = player ?: return@icon
            performPlaybackControl(current, playbackControl(current))
        }
        mute = icon(Icons.drawable.mozac_ic_audio_24, R.string.jian_playback_mute, ::toggleMute)
            .apply { isVisible = false }
        pip = icon(R.drawable.jian_video_pip, R.string.jian_playback_pip) {
            if (!enterPip()) {
                Toast.makeText(this, R.string.jian_playback_pip_unavailable, Toast.LENGTH_SHORT).show()
            }
        }.apply { isVisible = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
        quality = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            mediaStyle()
            minimumHeight = size
            isAllCaps = false
            isVisible = false
            setOnClickListener { chooseQuality() }
        }
        download = JianChromeStyle.icon(this, R.drawable.jian_chrome_download, getString(R.string.jian_playback_download),
            JianChromeStyle.Tone.Download, click = ::offerDownload).apply { isVisible = false }
        more = icon(Icons.drawable.mozac_ic_ellipsis_vertical_24, R.string.jian_hls_more_controls, ::showMoreControls)
            .apply { isVisible = false }
        val qualitySpacing = JianChromeStyle.dp(this, 8)
        controls = object : LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                findViewWithTag<View>("rotate")?.isVisible = landscape
                speedButton.isVisible = landscape && speedAvailable && MeasureSpec.getSize(widthMeasureSpec) > size * 12
                val naturalSize = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                if (qualityAvailable) quality.measure(naturalSize, naturalSize)
                val primaryWidth = size * ((if (pip.isVisible) 2 else 1) + (if (landscape) 2 else 0) + (if (speedButton.isVisible) 2 else 0))
                val menuRequired = speedAvailable || audioAvailable || subtitleAvailable
                val secondaryWidth = (if (landscape && downloadAvailable) size else 0) +
                    (if (qualityAvailable) quality.measuredWidth + qualitySpacing else 0)
                val availableWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
                    else MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
                val showMute = muteAvailable && primaryWidth + secondaryWidth + size +
                    (if (menuRequired) size else 0) <= availableWidth
                val needsMenu = menuRequired || muteAvailable && !showMute
                val compact = primaryWidth + secondaryWidth + (if (needsMenu) size else 0) > availableWidth
                mute.isVisible = showMute
                download.isVisible = landscape && downloadAvailable && !compact
                quality.isVisible = qualityAvailable && !compact
                more.isVisible = needsMenu || compact && (downloadAvailable || qualityAvailable)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            gravity = Gravity.CENTER
            addView(icon(Icons.drawable.mozac_ic_cross_24, R.string.jian_playback_close) { finish() }, size, size)

            addView(mute, size, size)
            addView(pip, size, size)
            addView(download, size, size)
            addView(quality, LinearLayout.LayoutParams(-2, -2).apply {
                marginStart = qualitySpacing
            })
            addView(more, size, size)
        }
        fun dp(n: Int) = JianChromeStyle.dp(this, n)
        fun label(value: String, color: Int, sp: Int, click: (() -> Unit)? = null) = TextView(this).apply {
            text = value
            textSize = sp.toFloat()
            setTextColor(color)
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(16), dp(10), dp(16), dp(10))
            if (click != null) {
                gravity = Gravity.CENTER
                minimumHeight = size
                setOnClickListener { click() }
            }
        }
        val ink = getColor(R.color.jian_browser_ink)
        val titleText = sequenceOf(intent.getStringExtra(FILE_NAME), intent.getStringExtra(PAGE_TITLE),
            intent.data?.lastPathSegment).firstOrNull { !it.isNullOrBlank() } ?: "视频"
        centerButtons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            for (button in listOf(seekBack, toggle, seekForward)) {
                button.imageTintList = ColorStateList.valueOf(Color.WHITE)
                button.tile(if (button === toggle) 0x990d1730.toInt() else 0x55101c30, 32)
                val side = if (button === toggle) dp(56) else size
                addView(button, LinearLayout.LayoutParams(side, side).apply { setMargins(dp(9), 0, dp(9), 0) })
            }
        }
        timeline.progressTintList = ColorStateList.valueOf(Color.WHITE)
        timeline.progressBackgroundTintList = ColorStateList.valueOf(0x55ffffff)
        timeline.thumbTintList = timeline.progressTintList
        elapsed.setTextColor(-1)
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0, 0xb0000000.toInt()))
            addView(timelineRow, -1, -2)
            addView(liveRow, -1, -2)
        }
        stage.addView(centerButtons, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        stage.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        status.setTextColor(-1)
        status.tile(0x99000000.toInt())
        stage.addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(20))
            addView(label(titleText, ink, 17).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
            cacheStatus.gravity = Gravity.START
            cacheStatus.setPadding(dp(16), 0, dp(16), dp(12))
            addView(cacheStatus)
            addView(LinearLayout(context).apply {
                setPadding(dp(16), 0, dp(8), 0)
                saveButton = label("下载视频", -1, 15, ::offerDownload).apply { tile(VIOLET, 12) }
                addView(saveButton, LinearLayout.LayoutParams(0, size, 1f))
                addView(label("全屏", VIOLET, 15) {
                    requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                })
                if (!local && sourceReferrer != null) addView(label("分享", VIOLET, 15) {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, sourceReferrer), "分享网页"))
                })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
            val others = relatedItems().filter { it.url != source }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                tile(-1, 0)
                if (others.isNotEmpty()) addView(label("同页视频   " + others.size, ink, 16))
                others.forEach { item ->
                    val url = item.url
                    addView(label("▶    " + (item.fileName ?: Uri.parse(url).lastPathSegment ?: "视频"), VIOLET, 14) {
                        if (open(this@HlsPlaybackActivity, item, intent.getStringExtra(PAGE_TITLE), related = relatedItems())) finish()
                    }.apply { gravity = Gravity.CENTER_VERTICAL })
                }
                addView(label("下载管理    ›", OCEAN, 16) {
                    com.cookiejarapps.android.smartcookieweb.downloads.JianDownloadsActivity.open(this@HlsPlaybackActivity, false)
                }.apply { gravity = Gravity.CENTER_VERTICAL })
            }, -1, -2)
        }
        infoPanel = android.widget.ScrollView(this).apply { addView(panel) }
        lockButton = label("锁定", -1, 14) { locked = !locked; reveal() }.apply { tile(0x66000000, 24) }
        stage.addView(lockButton, FrameLayout.LayoutParams(-2, size, Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = dp(12) })
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SKY)
            addView(controls, -1, -2)
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(infoPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        controls.addView(label("内置播放", ink, 16).apply { maxLines = 1 }, 1, LinearLayout.LayoutParams(0, size, 1f))
        controls.addView(label("竖屏", VIOLET, 14) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }.apply { tag = "rotate" }, size * 2, size)
        speedButton = label("倍速", VIOLET, 14, ::chooseSpeed).apply { isVisible = false }
        controls.addView(speedButton, 2, LinearLayout.LayoutParams(dp(88), size))
        reveal()
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (isInPictureInPictureMode) view.setPadding(0, 0, 0, 0)
            else view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        render()
    }

    override fun onStart() {
        super.onStart()
        if (!::source.isInitialized) return
        downloadAvailable = !local && MediaDownloads.canSave(this)
        controls.requestLayout()
        failure = null
        attemptedLiveRecovery = false
        videoSize = VideoSize.UNKNOWN
        hasVideoFrame = false
        restoreSpeed = preferredSpeed != 1f
        val stream = preview.stream(hls, local)
        val engine = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(SEEK_INTERVAL_MS)
            .setSeekForwardIncrementMs(SEEK_INTERVAL_MS)
            .build()
        player = engine
        if (pip.isVisible) pipActions = PipActions()
        engine.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_TRACKS_CHANGED) && requestedHeight != 0 && !failed) {
                    val available = videoQualities(player)
                    val target = available.map { it.height }.resolveQuality(requestedHeight)
                    val choice = available.firstOrNull { it.height == target }
                    if (choice != null && choice.override != videoOverride) {
                        videoOverride = choice.override
                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                            .setOverrideForType(choice.override).build()
                    }
                }
                if (events.contains(Player.EVENT_TRACKS_CHANGED) && qualitySwitchPositionMs != C.TIME_UNSET &&
                    (requestedHeight == 0 || videoSize.height == requestedHeight)) {
                    val savedPosition = qualitySwitchPositionMs
                    qualitySwitchPositionMs = C.TIME_UNSET
                    stage.removeCallbacks(qualitySwitchFallback)
                    if (!player.isCurrentMediaItemLive && savedPosition > 0 &&
                        kotlin.math.abs(player.currentPosition - savedPosition) > 1_500) player.seekTo(savedPosition)
                    player.playWhenReady = qualitySwitchPlayWhenReady
                }
                if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) reveal()
                render()
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
                fitVideo()
                updatePipButton()
            }
            override fun onRenderedFirstFrame() {
                hasVideoFrame = true
                updatePipButton()
            }
            override fun onCues(cueGroup: CueGroup) {
                if (player === engine && !subtitlesOff && !failed) subtitles.setCues(cueGroup.cues)
            }
            override fun onPlayerError(error: PlaybackException) {
                if (player === engine) {
                    subtitles.setCues(emptyList())
                    handlePlaybackError(engine, error)
                }
            }
        })
        engine.setAudioAttributes(AudioAttributes.DEFAULT, true)
        if (muted) engine.mute()
        if (videoOverride != null || audioOverride != null || subtitleOverride != null || subtitlesOff) {
            val parameters = engine.trackSelectionParameters.buildUpon()
            videoOverride?.let { parameters.setOverrideForType(it) }
            audioOverride?.let { parameters.setOverrideForType(it) }
            subtitleOverride?.let { parameters.setOverrideForType(it) }
            parameters.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitlesOff)
            engine.trackSelectionParameters = parameters.build()
        }
        engine.setVideoSurfaceView(surface)
        engine.setMediaSource(stream)
        if (position > 0) engine.seekTo(position)
        val savedPoint = resumePoint
        engine.playWhenReady = playOnStart && savedPoint == null
        engine.prepare()
        if (savedPoint != null) {
            resumeDialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.jian_playback_resume_title)
                .setMessage(getString(R.string.jian_playback_resume_message,
                    DateUtils.formatElapsedTime(savedPoint.positionMs / 1000)))
                .setPositiveButton(R.string.jian_playback_resume) { _, _ ->
                    if (player === engine && !isFinishing) {
                        position = savedPoint.positionMs
                        engine.seekTo(position)
                        engine.playWhenReady = playOnStart
                    }
                    resumePoint = null
                    resumeDialog = null
                }
                .setNegativeButton(R.string.jian_playback_restart) { _, _ ->
                    if (player === engine && !isFinishing) {
                        PlaybackResumeStore.clear(this, source)
                        position = 0L
                        engine.seekToDefaultPosition()
                        engine.playWhenReady = playOnStart
                    }
                    resumePoint = null
                    resumeDialog = null
                }
                .create().also { dialog ->
                    dialog.setOnCancelListener {
                        if (player === engine && !isFinishing) {
                            position = savedPoint.positionMs
                            engine.seekTo(position)
                            engine.playWhenReady = playOnStart
                        }
                        resumePoint = null
                        resumeDialog = null
                    }
                    dialog.show()
                }
        }
        render()
    }

    private fun playbackControl(current: Player?) = when {
        failed -> PlaybackControl.Retry
        current?.playWhenReady == true && current.playbackState != Player.STATE_ENDED -> PlaybackControl.Pause
        else -> PlaybackControl.Play
    }

    private fun handlePlaybackError(current: Player, error: PlaybackException) {
        val issue = hlsPlaybackFailure(error.errorCode)
        if (!attemptedLiveRecovery && issue == HlsPlaybackFailure.LiveWindow &&
            current.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION) &&
            current.isCommandAvailable(Player.COMMAND_PREPARE)
        ) {
            attemptedLiveRecovery = true
            current.seekToDefaultPosition()
            current.prepare()
        } else {
            failure = issue
        }
        render()
    }

    private fun performPlaybackControl(current: Player, control: PlaybackControl) {
        when (control) {
            PlaybackControl.Pause -> current.pause()
            PlaybackControl.Play -> {
                if (current.playbackState == Player.STATE_ENDED) current.seekToDefaultPosition()
                current.play()
            }
            PlaybackControl.Retry -> {
                val issue = failure
                failure = null
                if (issue == HlsPlaybackFailure.LiveWindow && current.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) {
                    current.seekToDefaultPosition()
                }
                current.prepare()
                current.play()
            }
            PlaybackControl.Back -> current.seekBack()
            PlaybackControl.Forward -> current.seekForward()
        }
        render()
    }

    private fun canSkipOnDemand(current: Player): Boolean =
        !failed && isOnDemand(current) && current.isCurrentMediaItemSeekable && current.duration > 0 &&
            current.isCommandAvailable(Player.COMMAND_SEEK_BACK) && current.isCommandAvailable(Player.COMMAND_SEEK_FORWARD)

    private fun doubleTapPlayer(): Player? = player?.takeIf {
        hasVideoFrame && !dragging && seekableDuration(it) != null && canSkipOnDemand(it) &&
            (it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_ENDED)
    }

    private fun attachVideoSeekGesture() {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val listener = object : GestureDetector.SimpleOnGestureListener() {
            private var tapPlayer: Player? = null
            var doubleTapPlayer: Player? = null
            private var firstX = 0f
            private var secondX = 0f
            private var secondY = 0f

            override fun onDown(event: MotionEvent): Boolean {
                tapPlayer = if (locked) null else this@HlsPlaybackActivity.doubleTapPlayer()
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (showingControls) { showingControls = false; syncChrome() } else reveal()
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                firstX = event.x
                doubleTapPlayer = tapPlayer
                return true
            }

            override fun onDoubleTapEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        secondX = event.x
                        secondY = event.y
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                        val deltaX = event.x - secondX
                        val deltaY = event.y - secondY
                        if (deltaX * deltaX + deltaY * deltaY > touchSlop * touchSlop) doubleTapPlayer = null
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            val current = doubleTapPlayer
                            doubleTapPlayer = null
                            if (current != null && current === this@HlsPlaybackActivity.doubleTapPlayer() &&
                                event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() &&
                                secondY in 0f..<surface.height.toFloat() && event.y in 0f..<surface.height.toFloat()
                            ) {
                                hlsDoubleTapForward(surface.width, firstX, secondX, event.x)?.let { forward ->
                                    val control = if (forward) PlaybackControl.Forward else PlaybackControl.Back
                                    performPlaybackControl(current, control)
                                    seekFeedback.setImageResource(control.icon)
                                    seekFeedback.isVisible = true
                                    seekFeedback.removeCallbacks(hideSeekFeedback)
                                    seekFeedback.postDelayed(hideSeekFeedback, 650)
                                }
                            }
                        }
                    }
                }
                return true
            }
        }
        val detector = GestureDetector(this, listener)
        surface.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.pointerCount > 1) listener.doubleTapPlayer = null
            detector.onTouchEvent(event)
        }
    }

    private fun enterPip(): Boolean {
        val current = player ?: return false
        val actions = pipActions ?: return false
        val aspect = readyPipAspect(current) ?: return false
        val bounds = Rect().takeIf { surface.getGlobalVisibleRect(it) && !it.isEmpty }
        val ratio = Rational(hlsPipAspectNumerator(aspect), HLS_PIP_ASPECT_SCALE)
        return try {
            try {
                enterPictureInPictureMode(actions.params(current, ratio, bounds))
            } catch (_: IllegalArgumentException) {
                enterPictureInPictureMode(actions.params(current))
            }
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun videoAspect() = hlsDisplayAspect(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)

    private fun readyPipAspect(current: Player?): Double? = videoAspect()?.takeIf {
        hasVideoFrame && !failed && current?.playbackState == Player.STATE_READY &&
            current.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
    }

    private fun updatePipButton() {
        pip.isEnabled = readyPipAspect(player) != null
    }

    private fun HlsMediaPlaylist.SegmentBase.hasEncryption(): Boolean =
        drmInitData != null || fullSegmentEncryptionKeyUri != null ||
            initializationSegment?.let { it.drmInitData != null || it.fullSegmentEncryptionKeyUri != null } == true

    private fun downloadIssue(): Int? {
        if (!hls) return null
        val manifest = player?.currentManifest as? HlsManifest ?: return R.string.jian_hls_download_no_manifest
        val playlist = manifest.mediaPlaylist
        if (!playlist.hasEndTag) return R.string.jian_hls_download_incomplete
        if (playlist.protectionSchemes != null || manifest.multivariantPlaylist.sessionKeyDrmInitData.isNotEmpty() ||
            manifest.multivariantPlaylist.tags.any { it.startsWith("#EXT-X-SESSION-KEY:") } ||
            playlist.segments.any { it.hasEncryption() || it.parts.any { part -> part.hasEncryption() } } ||
            playlist.trailingParts.any { it.hasEncryption() }
        ) return R.string.jian_hls_download_encrypted
        if (playlist.segments.isEmpty()) return R.string.jian_hls_download_incomplete
        return null
    }

    private fun relatedItems() = intent.getParcelableArrayListExtra<Bundle>("related").orEmpty().mapNotNull { data ->
        val url = data.getString("url") ?: return@mapNotNull null
        MediaSniffer.Candidate(url, if (data.getBoolean("hls")) MediaSniffer.Kind.HLS else MediaSniffer.Kind.Video,
            false, data.getString("file"), data.getString("mime"), data.getString("ref"))
    }

    private fun offerDownload() {
        if (local || isInPictureInPictureMode || downloadDialog?.isShowing == true) return
        downloadIssue()?.let { issue ->
            Toast.makeText(this, issue, Toast.LENGTH_SHORT).show()
            return
        }
        val item = MediaSniffer.Candidate(source, if (hls) MediaSniffer.Kind.HLS else MediaSniffer.Kind.Video,
            false, intent.getStringExtra(FILE_NAME), intent.getStringExtra(MEDIA_TYPE), sourceReferrer)
        val manifest = player?.currentManifest as? HlsManifest
        val variants = manifest?.multivariantPlaylist?.let(StreamQuality::variants).orEmpty().filterValues { it != source }
        val qualityChoice = com.cookiejarapps.android.smartcookieweb.downloads.DownloadQuality(variants,
            player?.let { videoQualities(it).firstOrNull { option -> option.override == videoOverride }?.height } ?: 0)
        downloadDialog = showDownloadConfirmation(this, MediaDownloads.proposal(this, item, intent.getStringExtra(PAGE_TITLE)),
            quality = qualityChoice,
            previewInfo = listOfNotNull(player?.videoFormat?.height?.takeIf { it > 0 }?.let { "当前画质    " + it + "p" },
                preview.bytes.get().takeIf { it > 0 }?.let { "试看缓存    " + android.text.format.Formatter.formatShortFileSize(this, it) }).joinToString("\n").ifEmpty { null },
            valid = { !isFinishing && player != null && downloadIssue() == null },
            local = { named, prompt ->
                MediaDownloads.enqueue(this, named, item.kind, qualityChoice.variant)
                prompt.dismiss()
            }, host = null)
    }

    private inner class PipActions {
        private val action = "$packageName.hls.pip.${UUID.randomUUID()}"
        private val pending = mutableMapOf<PlaybackControl, PendingIntent>()
        private val supportsSkipButtons = maxNumPictureInPictureActions >= 3
        private var shownControls: List<PlaybackControl> = emptyList()
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != action || !isInPictureInPictureMode) return
                val current = player ?: return
                val requested = PlaybackControl.entries.getOrNull(intent.getIntExtra(PIP_CONTROL, -1)) ?: return
                if (requested in availableControls(current)) performPlaybackControl(current, requested)
            }
        }

        init {
            ContextCompat.registerReceiver(this@HlsPlaybackActivity, receiver, IntentFilter(action),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }

        private fun availableControls(current: Player): List<PlaybackControl> {
            val primary = playbackControl(current)
            val canSkip = supportsSkipButtons && current.playbackState == Player.STATE_READY && canSkipOnDemand(current)
            return if (canSkip) listOf(PlaybackControl.Back, primary, PlaybackControl.Forward) else listOf(primary)
        }

        private fun remoteAction(control: PlaybackControl): RemoteAction {
            val intent = pending.getOrPut(control) {
                PendingIntent.getBroadcast(this@HlsPlaybackActivity, control.ordinal,
                    Intent(action).setPackage(packageName).putExtra(PIP_CONTROL, control.ordinal),
                    PendingIntent.FLAG_IMMUTABLE)
            }
            val label = getString(control.label)
            return RemoteAction(Icon.createWithResource(this@HlsPlaybackActivity, control.icon), label, label, intent)
        }

        private fun params(controls: List<PlaybackControl>, ratio: Rational? = null, bounds: Rect? = null): PictureInPictureParams {
            shownControls = controls
            return PictureInPictureParams.Builder().setActions(controls.map(::remoteAction)).apply {
                ratio?.let(::setAspectRatio)
                bounds?.let(::setSourceRectHint)
            }.build()
        }

        fun params(current: Player, ratio: Rational? = null, bounds: Rect? = null): PictureInPictureParams =
            params(availableControls(current), ratio, bounds)

        fun update(current: Player) {
            val controls = availableControls(current)
            if (shownControls != controls) setPictureInPictureParams(params(controls))
        }

        fun release() {
            unregisterReceiver(receiver)
            pending.values.forEach { it.cancel() }
        }
    }

    private fun createTimeline(size: Int): LinearLayout {
        fun skipButton(control: PlaybackControl) = JianChromeStyle.icon(
            this, control.icon, getString(control.label), JianChromeStyle.Tone.Reading,
        ) {
            val current = player ?: return@icon
            if (!dragging && seekableDuration(current) != null && canSkipOnDemand(current)) {
                performPlaybackControl(current, control)
            }
        }.apply { isVisible = false }
        seekBack = skipButton(PlaybackControl.Back)
        seekForward = skipButton(PlaybackControl.Forward)
        elapsed = TextView(this).apply {
            gravity = Gravity.END
            setTextColor(getColor(R.color.jian_browser_muted))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        timeline = object : AppCompatSeekBar(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancelledDrag = true
                return super.onTouchEvent(event)
            }
        }.apply {
            max = TIMELINE_STEPS
            minimumHeight = size
            contentDescription = getString(R.string.jian_playback_timeline)
            val tint = ColorStateList.valueOf(getColor(R.color.jian_browser_reading_ink))
            progressTintList = tint
            thumbTintList = tint
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val current = player ?: return
                    val duration = seekableDuration(current) ?: return
                    val target = seekTarget(duration, progress)
                    showTime(target, duration)
                    if (!dragging) current.seekTo(target)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    stage.removeCallbacks(hideControls)
                    dragging = true
                    cancelledDrag = false
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    reveal()
                    dragging = false
                    val current = player
                    val duration = seekableDuration(current)
                    if (!cancelledDrag && current != null && duration != null) {
                        current.seekTo(seekTarget(duration, seekBar.progress))
                    }
                    renderTimeline()
                }
            })
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            val padding = JianChromeStyle.dp(this@HlsPlaybackActivity, 16)
            setPaddingRelative(padding, 0, padding, 0)

            addView(timeline, LinearLayout.LayoutParams(0, -2, 3f))
            addView(elapsed, LinearLayout.LayoutParams(0, -2, 2f))

            isVisible = false
        }
    }

    private fun seekableDuration(current: Player?): Long? {
        if (current == null || failed || isInPictureInPictureMode || current.isCurrentMediaItemLive ||
            !current.isCurrentMediaItemSeekable || !current.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        ) return null
        return current.duration.takeIf { it > 0L }
    }

    private fun seekTarget(duration: Long, progress: Int) =
        (duration * (progress.toDouble() / TIMELINE_STEPS)).toLong()

    private fun showTime(at: Long, duration: Long) {
        val label = getString(R.string.jian_playback_position,
            PlaybackRules.time(at), PlaybackRules.time(duration))
        if (elapsed.text != label) {
            elapsed.text = label
            ViewCompat.setStateDescription(timeline, label)
        }
    }

    private fun createLiveRow(size: Int): LinearLayout {
        liveStatus = TextView(this).apply { setTextColor(getColor(R.color.jian_browser_muted)) }
        goLive = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(R.string.jian_playback_go_live)
            minimumHeight = size
            isAllCaps = false
            setOnClickListener {
                val current = player ?: return@setOnClickListener
                if ((liveDelay(current) ?: 0L) >= LIVE_POSITION_TOLERANCE_MS) current.seekToDefaultPosition()
                renderTimeline()
            }
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = size
            val padding = JianChromeStyle.dp(this@HlsPlaybackActivity, 16)
            setPaddingRelative(padding, 0, padding, 0)
            addView(liveStatus, LinearLayout.LayoutParams(0, -2, 1f).apply {
                marginEnd = JianChromeStyle.dp(this@HlsPlaybackActivity, 8)
            })
            addView(goLive, -2, -2)
            isVisible = false
        }
    }

    private fun liveDelay(current: Player?): Long? {
        if (current == null || failed || isInPictureInPictureMode || !current.isCurrentMediaItemLive ||
            !current.isCurrentMediaItemDynamic || !current.isCurrentMediaItemSeekable ||
            !current.isCommandAvailable(Player.COMMAND_GET_TIMELINE) ||
            !current.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)
        ) return null
        val sourceTimeline = current.currentTimeline
        val index = current.currentMediaItemIndex
        if (index !in 0 until sourceTimeline.windowCount) return null
        val target = sourceTimeline.getWindow(index, liveWindow).defaultPositionMs
        val position = current.currentPosition
        if (target < 0L || position < 0L) return null
        return (target - position).coerceAtLeast(0L)
    }

    private fun renderTimeline() {
        timeline.removeCallbacks(timelineTick)
        val current = player
        val received = preview.bytes.get()
        cacheStatus.isVisible = !isInPictureInPictureMode && !failed && (local || received > 0L)
        if (cacheStatus.isVisible) {
            val label = if (local) getString(R.string.jian_media_local) else getString(R.string.jian_media_preview_status,
                android.text.format.Formatter.formatShortFileSize(this, received))
            val resolution = player?.videoFormat?.height?.takeIf { it > 0 }
            val info = if (resolution != null) "${resolution}p  ·  $label" else label
            if (info != cacheStatus.text) cacheStatus.text = info
        }
        val delay = liveDelay(current)
        liveRow.isVisible = delay != null
        if (delay != null) {
            val behind = delay >= LIVE_POSITION_TOLERANCE_MS
            goLive.isVisible = behind
            val label = if (behind) getString(R.string.jian_hls_live_behind, DateUtils.formatElapsedTime(delay / 1_000))
                else getString(R.string.jian_playback_live_at_edge)
            if (liveStatus.text != label) liveStatus.text = label
        }
        val duration = seekableDuration(current)
        timelineRow.isVisible = duration != null
        val canSkip = duration != null && current != null && canSkipOnDemand(current)
        seekBack.isVisible = canSkip
        seekForward.isVisible = canSkip
        if (duration == null) {
            cancelledDrag = true
        } else if (current != null && !dragging) {
            val at = current.currentPosition.coerceIn(0L, duration)
            timeline.progress = (at.toDouble() / duration * TIMELINE_STEPS).roundToInt()
            timeline.secondaryProgress = (current.bufferedPosition.coerceIn(at, duration).toDouble() / duration * TIMELINE_STEPS).roundToInt()
            showTime(at, duration)
        }
        if ((duration != null || delay != null) && current?.isPlaying == true) timeline.postDelayed(timelineTick, 500)
    }

    private fun videoQualities(current: Player): List<VideoQuality> {
        if (!current.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return emptyList()
        val choices = mutableMapOf<Int, VideoQuality>()
        for (group in current.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (index in 0 until group.length) {
                val format = group.getTrackFormat(index)
                if (!group.isTrackSupported(index) || format.height <= 0 ||
                    format.roleFlags and C.ROLE_FLAG_TRICK_PLAY != 0
                ) continue
                val existing = choices[format.height]
                if (existing == null || existing.bitrate < format.bitrate) {
                    choices[format.height] = VideoQuality(format.height, format.bitrate,
                        TrackSelectionOverride(group.mediaTrackGroup, index))
                }
            }
        }
        return choices.values.sortedByDescending { it.height }
    }

    private fun qualityLabel(choice: VideoQuality?) = if (choice == null) getString(R.string.jian_hls_quality_auto)
        else getString(R.string.jian_playback_resolution, choice.height)

    private fun trackName(format: Format, fallback: Int): String {
        val label = format.label?.take(160)?.filterNot {
            it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
        }?.trim()?.take(60)?.takeIf { it.isNotBlank() }
        val language = format.language?.let(Locale::forLanguageTag)?.takeIf { it.language.isNotEmpty() }
            ?.getDisplayName(resources.configuration.locales[0])
        return label ?: language ?: getString(fallback)
    }

    private fun audioChoices(current: Player): List<TrackChoice> {
        if (!current.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return emptyList()
        return current.currentTracks.groups.mapNotNull { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) return@mapNotNull null
            val supported = (0 until group.length).filter { group.isTrackSupported(it) }
            val first = supported.firstOrNull() ?: return@mapNotNull null
            val selectedTracks = if (group.isAdaptiveSupported) supported else listOf(first)
            TrackChoice(trackName(group.getTrackFormat(first), R.string.jian_hls_audio_track),
                TrackSelectionOverride(group.mediaTrackGroup, selectedTracks))
        }
    }

    private fun subtitleChoices(current: Player): List<TrackChoice> {
        if (!current.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return emptyList()
        return current.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { index ->
                TrackChoice(trackName(group.getTrackFormat(index), R.string.jian_hls_subtitles),
                    TrackSelectionOverride(group.mediaTrackGroup, index))
            }
        }
    }

    private fun trackLabels(choices: List<TrackChoice>): List<String> {
        val totals = choices.groupingBy { it.name }.eachCount()
        val used = mutableMapOf<String, Int>()
        return choices.map { choice ->
            if (totals[choice.name] == 1) choice.name else {
                val number = (used[choice.name] ?: 0) + 1
                used[choice.name] = number
                getString(R.string.jian_hls_track_numbered, choice.name, number)
            }
        }
    }

    private fun chooseAudio() {
        val current = player ?: return
        if (failed || isInPictureInPictureMode || audioDialog?.isShowing == true) return
        val choices = audioChoices(current)
        if (choices.size < 2) return
        val labels = listOf(getString(R.string.jian_hls_quality_auto)) + trackLabels(choices)
        val selected = choices.indexOfFirst { it.override == audioOverride } + 1
        audioDialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_hls_audio_track)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                if (player !== current || failed || isInPictureInPictureMode) return@setSingleChoiceItems
                val choice = choices.getOrNull(index - 1)
                val available = audioChoices(current)
                if (available.size < 2 || (choice != null && choice !in available)) {
                    Toast.makeText(this, R.string.jian_hls_audio_changed, Toast.LENGTH_SHORT).show()
                    return@setSingleChoiceItems
                }
                audioOverride = choice?.override
                val parameters = current.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                choice?.let { parameters.setOverrideForType(it.override) }
                current.trackSelectionParameters = parameters.build()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseSubtitles() {
        val current = player ?: return
        if (failed || isInPictureInPictureMode || subtitleDialog?.isShowing == true) return
        val choices = subtitleChoices(current)
        if (choices.isEmpty()) return
        val labels = listOf(getString(R.string.jian_hls_quality_auto), getString(R.string.jian_hls_subtitles_off)) +
            trackLabels(choices)
        val selected = if (subtitlesOff) 1 else choices.indexOfFirst { it.override == subtitleOverride }
            .takeIf { it >= 0 }?.plus(2) ?: 0
        subtitleDialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_hls_subtitles)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                if (player !== current || failed || isInPictureInPictureMode || index !in labels.indices) return@setSingleChoiceItems
                val choice = choices.getOrNull(index - 2)
                val available = subtitleChoices(current)
                if (available.isEmpty() || (choice != null && choice !in available)) {
                    Toast.makeText(this, R.string.jian_hls_subtitles_changed, Toast.LENGTH_SHORT).show()
                    return@setSingleChoiceItems
                }
                val turnOff = index == 1
                if (subtitlesOff == turnOff && subtitleOverride == choice?.override) return@setSingleChoiceItems
                subtitlesOff = turnOff
                subtitleOverride = choice?.override
                if (turnOff) subtitles.setCues(emptyList())
                val parameters = current.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, turnOff)
                choice?.let { parameters.setOverrideForType(it.override) }
                current.trackSelectionParameters = parameters.build()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun speedLabel(speed: Float) = getString(R.string.jian_playback_rate_value, speedFormatter.format(speed.toDouble()))

    private fun isOnDemand(current: Player): Boolean {
        if (!hls) return current.duration > 0 && !current.isCurrentMediaItemDynamic && !current.isCurrentMediaItemLive
        val manifest = current.currentManifest as? HlsManifest ?: return false
        return !current.isCurrentMediaItemLive && !current.isCurrentMediaItemDynamic && manifest.mediaPlaylist.hasEndTag
    }

    private fun canSetOnDemandSpeed(current: Player): Boolean =
        !failed && isOnDemand(current) && current.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)

    private fun renderSpeed(current: Player?, inPip: Boolean) {
        val onDemand = current != null && canSetOnDemandSpeed(current)
        if (current != null) {
            if (onDemand && restoreSpeed) {
                restoreSpeed = false
                current.setPlaybackSpeed(preferredSpeed)
            } else if (preferredSpeed != 1f && current.isCurrentMediaItemLive) {
                val wasApplied = !restoreSpeed
                preferredSpeed = 1f
                restoreSpeed = false
                if (wasApplied && current.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) current.setPlaybackSpeed(1f)
            }
        }
        val visible = onDemand && !inPip
        if (visible && current != null) speedButton.text = speedLabel(current.playbackParameters.speed)
        if (speedAvailable != visible) {
            speedAvailable = visible
            moreMenu?.dismiss()
            controls.requestLayout()
        }
        if (!visible) speedDialog?.dismiss()
    }

    private fun chooseSpeed() {
        val current = player ?: return
        if (isInPictureInPictureMode || !canSetOnDemandSpeed(current) || speedDialog?.isShowing == true) return
        speedDialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_playback_choose_rate)
            .setSingleChoiceItems(SPEEDS.map(::speedLabel).toTypedArray(), SPEEDS.indexOf(current.playbackParameters.speed)) { dialog, index ->
                dialog.dismiss()
                val selected = SPEEDS.getOrNull(index) ?: return@setSingleChoiceItems
                if (player !== current || isInPictureInPictureMode || !canSetOnDemandSpeed(current)) return@setSingleChoiceItems
                preferredSpeed = selected
                restoreSpeed = false
                current.setPlaybackSpeed(selected)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun canToggleMute(current: Player): Boolean =
        !failed && !isInPictureInPictureMode && current.isCommandAvailable(Player.COMMAND_GET_TRACKS) &&
            current.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) &&
            current.isCommandAvailable(Player.COMMAND_GET_VOLUME) && current.isCommandAvailable(Player.COMMAND_SET_VOLUME)

    private fun toggleMute() {
        val current = player?.takeIf(::canToggleMute) ?: return
        muted = current.volume > 0f
        if (muted) current.mute() else current.unmute()
        renderMute(current)
    }

    private fun muteLabel(current: Player) =
        if (current.volume == 0f) R.string.jian_playback_unmute else R.string.jian_playback_mute

    private fun renderMute(current: Player?) {
        val available = current != null && canToggleMute(current)
        if (muteAvailable != available) {
            muteAvailable = available
            moreMenu?.dismiss()
            controls.requestLayout()
        }
        if (available && current != null) {
            val silent = current.volume == 0f
            val label = getString(muteLabel(current))
            if (mute.contentDescription != label || ViewCompat.getStateDescription(mute) == null) {
                mute.setImageResource(if (silent) Icons.drawable.mozac_ic_audio_muted_24 else Icons.drawable.mozac_ic_audio_24)
                mute.contentDescription = label
                mute.tooltipText = label
                ViewCompat.setStateDescription(mute, getString(
                    if (silent) R.string.jian_playback_muted else R.string.jian_playback_not_muted,
                ))
            }
        }
    }

    private fun showMoreControls() {
        if (!more.isVisible || isInPictureInPictureMode) return
        moreMenu?.dismiss()
        moreMenu = PopupMenu(this, more, Gravity.END).apply {
            player?.takeIf { speedAvailable && canSetOnDemandSpeed(it) }?.let {
                menu.add(0, R.string.jian_playback_choose_rate, 0,
                    getString(R.string.jian_playback_rate, speedLabel(it.playbackParameters.speed)))
            }
            if (audioAvailable) menu.add(0, R.string.jian_hls_audio_track, 1, R.string.jian_hls_audio_track)
            if (subtitleAvailable) menu.add(0, R.string.jian_hls_subtitles, 2, R.string.jian_hls_subtitles)
            if (qualityAvailable && !quality.isVisible) menu.add(0, R.string.jian_playback_quality, 3, quality.contentDescription)
            if (downloadAvailable && !download.isVisible) menu.add(0, R.string.jian_playback_download, 4, R.string.jian_playback_download)
            player?.takeIf { !mute.isVisible && canToggleMute(it) }?.let {
                menu.add(0, R.string.jian_playback_mute, 5, muteLabel(it))
            }
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.string.jian_playback_choose_rate -> chooseSpeed()
                    R.string.jian_hls_audio_track -> chooseAudio()
                    R.string.jian_hls_subtitles -> chooseSubtitles()
                    R.string.jian_playback_quality -> chooseQuality()
                    R.string.jian_playback_download -> offerDownload()
                    R.string.jian_playback_mute -> toggleMute()
                }
                true
            }
        }.also { it.show() }
    }

    private fun chooseQuality() {
        val current = player ?: return
        val choices = videoQualities(current)
        if (failed || isInPictureInPictureMode || choices.size < 2 || qualityDialog?.isShowing == true) return
        val selected = qualitySelectionIndex(
            choices.firstOrNull { it.override == videoOverride }?.height,
            choices.map(VideoQuality::height),
        )
        val labels = listOf(qualityLabel(null)) + choices.map(::qualityLabel)
        qualityDialog = MaterialAlertDialogBuilder(this).setTitle(R.string.jian_playback_quality)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                if (player !== current || failed || isInPictureInPictureMode) return@setSingleChoiceItems
                val choice = choices.getOrNull(index - 1)
                val available = videoQualities(current)
                if (available.size < 2 || (choice != null && choice !in available)) {
                    Toast.makeText(this, R.string.jian_hls_quality_changed, Toast.LENGTH_SHORT).show()
                    return@setSingleChoiceItems
                }
                requestedHeight = choice?.height ?: 0
                videoOverride = choice?.override
                qualitySwitchPositionMs = current.currentPosition.takeIf { !current.isCurrentMediaItemLive } ?: C.TIME_UNSET
                qualitySwitchPlayWhenReady = current.playWhenReady
                val parameters = current.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                choice?.let { parameters.setOverrideForType(it.override) }
                current.trackSelectionParameters = parameters.build()
                if (qualitySwitchPositionMs != C.TIME_UNSET && choice == null) {
                    current.seekTo(qualitySwitchPositionMs)
                    current.playWhenReady = qualitySwitchPlayWhenReady
                    qualitySwitchPositionMs = C.TIME_UNSET
                } else if (qualitySwitchPositionMs != C.TIME_UNSET) {
                    stage.removeCallbacks(qualitySwitchFallback)
                    stage.postDelayed(qualitySwitchFallback, 5_000L)
                }
                render()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun fitVideo() {
        if (stage.width <= 0 || stage.height <= 0) return
        val aspect = videoAspect() ?: return
        val width = minOf(stage.width, (stage.height * aspect).toInt().coerceAtLeast(1))
        val height = minOf(stage.height, (width / aspect).toInt().coerceAtLeast(1))
        for (view in listOf(surface, subtitles)) {
            val params = view.layoutParams
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                view.layoutParams = params
            }
        }
    }

    private fun render() {
        if (!::controls.isInitialized) return
        val current = player
        val inPip = isInPictureInPictureMode
        if (inPip || failed) {
            seekFeedback.removeCallbacks(hideSeekFeedback)
            seekFeedback.isVisible = false
        }
        if (current?.isPlaying != true) showingControls = true
        syncChrome()
        renderTimeline()
        renderSpeed(current, inPip)
        renderMute(current)
        val hasAudioChoices = !inPip && !failed && current != null && audioChoices(current).size > 1
        if (audioAvailable != hasAudioChoices) {
            audioAvailable = hasAudioChoices
            moreMenu?.dismiss()
            controls.requestLayout()
        }
        if (!audioAvailable) audioDialog?.dismiss()
        val hasSubtitles = !inPip && !failed && current != null && subtitleChoices(current).isNotEmpty()
        if (subtitleAvailable != hasSubtitles) {
            subtitleAvailable = hasSubtitles
            moreMenu?.dismiss()
            controls.requestLayout()
        }
        if (!subtitleAvailable) subtitleDialog?.dismiss()
        val choices = if (!inPip && !failed && current != null) videoQualities(current) else emptyList()
        val hasQualityChoices = choices.size > 1
        if (qualityAvailable != hasQualityChoices) {
            qualityAvailable = hasQualityChoices
            controls.requestLayout()
        }
        if (qualityAvailable) {
            val choice = choices.firstOrNull { it.override == videoOverride }
            val mode = qualityLabel(choice)
            val defaultTitle = getString(R.string.jian_playback_quality)
            val title = if (choice == null) defaultTitle else mode
            val widestTitle = choices.fold(Layout.getDesiredWidth(defaultTitle, quality.paint)) { width, option ->
                maxOf(width, Layout.getDesiredWidth(qualityLabel(option), quality.paint))
            }
            val buttonWidth = (ceil(widestTitle).toInt() + quality.compoundPaddingLeft + quality.compoundPaddingRight)
                .coerceAtLeast(JianChromeStyle.dp(this, 48))
            if (quality.minWidth != buttonWidth) {
                quality.minWidth = buttonWidth
                controls.requestLayout()
            }
            if (quality.text != title) {
                quality.text = title
                controls.requestLayout()
            }
            quality.contentDescription = getString(R.string.jian_hls_quality_mode, mode)
        } else qualityDialog?.dismiss()
        status.isVisible = !inPip && (failed || current == null || current.playbackState == Player.STATE_BUFFERING)
        if (status.isVisible) {
            val message = getString(failure?.message ?: R.string.jian_hls_loading)
            if (status.text != message) status.text = message
        }
        updatePipButton()
        toggle.isEnabled = current != null
        val control = playbackControl(current)
        val label = getString(control.label)
        toggle.setImageResource(control.icon)
        toggle.contentDescription = label
        toggle.tooltipText = label
        if (inPip && current != null) pipActions?.update(current)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            moreMenu?.dismiss()
            downloadDialog?.dismiss()
        }
        render()
        ViewCompat.requestApplyInsets(window.decorView)
    }

    override fun onStop() {
        pipActions?.release()
        pipActions = null
        moreMenu?.dismiss()
        moreMenu = null
        qualityDialog?.dismiss()
        qualityDialog = null
        speedDialog?.dismiss()
        speedDialog = null
        audioDialog?.dismiss()
        audioDialog = null
        subtitleDialog?.dismiss()
        subtitleDialog = null
        if (::subtitles.isInitialized) subtitles.setCues(emptyList())
        if (::seekFeedback.isInitialized) {
            seekFeedback.removeCallbacks(hideSeekFeedback)
            seekFeedback.isVisible = false
        }
        downloadDialog?.dismiss()
        downloadDialog = null
        if (::timeline.isInitialized) timeline.removeCallbacks(timelineTick)
        resumeDialog?.dismiss()
        resumeDialog = null
        if (::stage.isInitialized) stage.removeCallbacks(qualitySwitchFallback)
        dragging = false
        cancelledDrag = true
        player?.let { current ->
            position = if (current.isCurrentMediaItemLive) 0L else current.currentPosition
            if (!local && !current.isCurrentMediaItemLive) {
                PlaybackResumeStore.save(this, source, position, current.duration.takeIf { it > 0 } ?: C.TIME_UNSET)
            }
            playOnStart = current.playWhenReady && !failed
            player = null
            current.release()
        }
        if (::stage.isInitialized) stage.removeCallbacks(hideControls)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val current = player
        outState.putLong(POSITION, if (current?.isCurrentMediaItemLive == true) 0L else current?.currentPosition ?: position)
        outState.putBoolean(PLAY, current?.playWhenReady ?: playOnStart)
        outState.putFloat(SPEED, preferredSpeed)
        outState.putInt("qualityHeight", requestedHeight)
        outState.putBoolean(MUTED, muted)
        outState.putBoolean(SUBTITLES_OFF, subtitlesOff)
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val POSITION = "hls_position"
        private const val SOURCE_REFERRER = "hls_source_referrer"
        private const val IS_HLS = "preview_hls"
        private const val FILE_NAME = "preview_file"
        private const val MEDIA_TYPE = "preview_mime"
        private const val PAGE_TITLE = "preview_title"
        private const val PLAY = "hls_play"
        private const val SPEED = "hls_speed"
        private const val MUTED = "hls_muted"
        private const val SUBTITLES_OFF = "hls_subtitles_off"
        private const val PIP_CONTROL = "hls_pip_control"
        private const val SEEK_INTERVAL_MS = 10_000L
        private const val TIMELINE_STEPS = 10_000
        private const val LIVE_POSITION_TOLERANCE_MS = 3_000L
        private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)

        fun open(context: Context, item: MediaSniffer.Candidate, title: String?, positionMs: Long = 0, related: List<MediaSniffer.Candidate> = emptyList(), height: Int = defaultQuality(context)): Boolean {
            val url = JianDownloadHandoff.publicUrl(item.url, false) ?: return false
            return try {
                context.startActivity(Intent(context, HlsPlaybackActivity::class.java).setData(Uri.parse(url)).apply {
                    putParcelableArrayListExtra("related", ArrayList(related.filter {
                        it.url.length + it.referrerUrl.orEmpty().length < 8192
                    }.take(12).map {
                        Bundle().apply {
                            putString("url", it.url)
                            putBoolean("hls", it.kind == MediaSniffer.Kind.HLS)
                            putString("file", it.fileName?.take(256))
                            putString("mime", it.contentType?.take(128))
                            putString("ref", it.referrerUrl)
                        }
                    }))
                    putExtra(IS_HLS, item.kind == MediaSniffer.Kind.HLS)
                    putExtra(MEDIA_TYPE, item.contentType)
                    putExtra(FILE_NAME, item.fileName)
                    putExtra(PAGE_TITLE, title)
                    putExtra(POSITION, positionMs)
                    putExtra("qualityHeight", height)
                    hlsRequestHeaders(item.referrerUrl)["Referer"]?.let { putExtra(SOURCE_REFERRER, it) }
                })
                true
            } catch (_: ActivityNotFoundException) { false }
        }

        fun localIntent(context: Context, uri: Uri): Intent =
            Intent(context, HlsPlaybackActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun hlsDoubleTapForward(width: Int, firstX: Float, secondX: Float, releaseX: Float): Boolean? {
    val rightEdge = width.toFloat()
    if (firstX !in 0f..<rightEdge || secondX !in 0f..<rightEdge || releaseX !in 0f..<rightEdge) return null
    val midpoint = rightEdge / 2f
    val forward = firstX >= midpoint
    return forward.takeIf { (secondX >= midpoint) == forward && (releaseX >= midpoint) == forward }
}

internal const val HLS_PIP_ASPECT_SCALE = 1_000
private const val HLS_PIP_MAX_ASPECT = 2.39

internal fun hlsDisplayAspect(width: Int, height: Int, pixelAspect: Float): Double? {
    if (width <= 0 || height <= 0 || !pixelAspect.isFinite() || pixelAspect <= 0f) return null
    return width.toDouble() * pixelAspect / height
}

internal fun hlsPipAspectNumerator(displayAspect: Double): Int =
    (displayAspect * HLS_PIP_ASPECT_SCALE).roundToInt().coerceIn(
        ceil(HLS_PIP_ASPECT_SCALE / HLS_PIP_MAX_ASPECT).toInt(),
        floor(HLS_PIP_ASPECT_SCALE * HLS_PIP_MAX_ASPECT).toInt(),
    )

internal enum class HlsPlaybackFailure(val message: Int) {
    LiveWindow(R.string.jian_hls_play_live_window),
    Network(R.string.jian_hls_play_network),
    Source(R.string.jian_hls_play_source),
    Format(R.string.jian_hls_play_format),
    Other(R.string.jian_hls_play_failed),
}

internal fun hlsPlaybackFailure(code: Int): HlsPlaybackFailure = when (code) {
    PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> HlsPlaybackFailure.LiveWindow
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> HlsPlaybackFailure.Network
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> HlsPlaybackFailure.Source
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> HlsPlaybackFailure.Format
    else -> HlsPlaybackFailure.Other
}

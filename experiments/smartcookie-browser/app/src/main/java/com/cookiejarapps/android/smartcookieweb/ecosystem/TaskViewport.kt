package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import androidx.core.view.children
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.EngineView
import org.mozilla.geckoview.GeckoDisplay
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/** Main-thread-only display for the single authorized, unselected task. No pixels are retained. */
internal class TaskViewport(private val context: Context) : AutoCloseable {
    private var engineSession: EngineSession? = null
    private var engineView: EngineView? = null
    private var session: GeckoSession? = null
    private var display: GeckoDisplay? = null
    private var images: ImageReader? = null
    private val handler = Handler(Looper.getMainLooper())

    fun update(engine: Engine, state: BrowserState, taskId: String?) {
        val tab = taskId?.let(state::findTab)?.takeIf {
            canUseTaskTab(it.id, state.selectedTabId) && !it.content.private && !it.engineState.crashed &&
                (it.contextId == null || it.isBackgroundTaskTab())
        }
        val next = tab?.engineState?.engineSession
        if (next == null) {
            close()
            return
        }
        if (next === engineSession) {
            resize()
            return
        }
        close()
        try {
            // Use the public EngineView binding, without attaching it to an Android window.
            // Its GeckoView therefore owns no display; this task supplies its own Surface.
            val view = engine.createView(context)
            engineView = view
            view.render(next)
            val gecko = (view.asView() as? android.view.ViewGroup)?.children
                ?.filterIsInstance<GeckoView>()?.singleOrNull()?.session ?: run { close(); return }
            session = gecko
            engineSession = next
            display = gecko.acquireDisplay()
            gecko.setFocused(false)
            resize()
            if (images != null) gecko.setActive(true)
        } catch (_: RuntimeException) {
            close()
        }
    }

    fun resize(force: Boolean = false) {
        val output = display ?: return
        val metrics = context.resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) return
        if (!force && images?.let { it.width == width && it.height == height } == true) return
        try {
            images?.let { output.surfaceDestroyed(); it.close() }
            images = null
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            images = reader
            reader.setOnImageAvailableListener({ source ->
                // Drain compositor buffers, without saving, decoding or exposing screenshots.
                runCatching { source.acquireLatestImage()?.close() }
            }, handler)
            output.surfaceChanged(GeckoDisplay.SurfaceInfo.Builder(reader.surface)
                .size(width, height)
                .newSurfaceProvider { if (display === output) resize(force = true) }
                .build())
        } catch (_: RuntimeException) {
            close()
        }
    }

    override fun close() {
        val gecko = session
        val output = display
        session = null
        display = null
        engineSession = null
        if (output != null) {
            runCatching { output.surfaceDestroyed() }
            runCatching { gecko?.releaseDisplay(output) }
            runCatching { gecko?.setActive(false) }
        }
        images?.close()
        images = null
        engineView?.release()
        engineView = null
    }
}

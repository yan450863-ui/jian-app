package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.cookiejarapps.android.smartcookieweb.R
import mozilla.components.ui.icons.R as Icons
import kotlin.math.abs
import kotlin.math.roundToInt

internal class JianTranslationBubble(
    private val host: ViewGroup,
    private val memory: JianTranslationMemory,
    private val onStop: () -> Unit,
) {
    private val context = host.context
    private val size = (48 * context.resources.displayMetrics.density).roundToInt()
    private val tone = JianChromeStyle.Tone.Reading
    private val container = FrameLayout(context)
    private val button = AppCompatImageButton(context)
    private var stateLabel = 0
    private var parked = false
    private var dragging = false
    private var pressed = false
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private val park = Runnable { parked = true; position() }
    private val hold = Runnable {
        dragging = true
        parked = false
        position()
        startX = button.x
        startY = button.y
        button.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    }

    init {
        val shape = GradientDrawable().apply {
            setColor(context.getColor(tone.fill))
            cornerRadius = size * .34f
        }
        button.background = RippleDrawable(ColorStateList.valueOf(0x26000000), shape, null)
        button.imageTintList = ColorStateList.valueOf(context.getColor(tone.ink))
        button.setImageResource(Icons.drawable.mozac_ic_translate_active_24)
        button.scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        button.setPadding(0, 0, 0, 0)
        button.elevation = context.resources.displayMetrics.density * 4
        button.contentDescription = context.getString(R.string.jian_translation_auto_stop)
        button.setOnClickListener { onStop() }
        button.setOnTouchListener { _, event -> touch(event) }
        container.addView(button, FrameLayout.LayoutParams(size, size))
        host.addView(container, ViewGroup.LayoutParams(-1, -1))
        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
        reveal()
    }

    fun status(resource: Int) {
        if (stateLabel == resource) return
        stateLabel = resource
        val icon = when (resource) {
            R.string.jian_translation_done, R.string.jian_translation_same_language,
            R.string.jian_translation_restored -> Icons.drawable.mozac_ic_checkmark_24
            R.string.jian_translation_checking, R.string.jian_translation_busy -> Icons.drawable.mozac_ic_history_24
            R.string.jian_translation_model -> Icons.drawable.mozac_ic_download_24
            R.string.jian_translation_model_skipped -> Icons.drawable.mozac_ic_translate_24
            else -> Icons.drawable.mozac_ic_warning_24
        }
        button.setImageResource(icon)
        ViewCompat.setStateDescription(button, context.getString(resource))
    }

    fun show(show: Boolean) {
        val visibility = if (show) View.VISIBLE else View.GONE
        if (container.visibility == visibility) return
        container.visibility = visibility
        if (show) reveal() else {
            button.removeCallbacks(park)
            button.removeCallbacks(hold)
            button.isPressed = false
            if (pressed) host.requestDisallowInterceptTouchEvent(false)
            pressed = false
        }
    }

    fun reveal() {
        parked = false
        position()
        button.removeCallbacks(park)
        button.postDelayed(park, 2_000)
    }

    fun close() {
        button.removeCallbacks(park)
        button.removeCallbacks(hold)
        if (pressed) host.requestDisallowInterceptTouchEvent(false)
        host.removeView(container)
    }

    private fun position(requestX: Float? = null, requestY: Float? = null) {
        if (container.width <= 0 || container.height <= 0) return
        val insets = ViewCompat.getRootWindowInsets(container)?.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
        )
        val minX = (insets?.left ?: 0).toFloat()
        val maxX = (container.width - size - (insets?.right ?: 0)).toFloat().coerceAtLeast(minX)
        val minY = (insets?.top ?: 0).toFloat()
        val maxY = (container.height - 2 * size - (insets?.bottom ?: 0)).toFloat().coerceAtLeast(minY)
        val width = maxX - minX
        val height = maxY - minY
        val saved = memory.position
        val x = requestX?.coerceIn(minX, maxX) ?: (minX + width * saved.horizontal)
        val y = requestY?.coerceIn(minY, maxY) ?: (minY + height * saved.vertical)
        if (requestX != null && requestY != null) {
            memory.position = JianTranslationMemory.Position(
                if (width > 0f) (x - minX) / width else saved.horizontal,
                if (height > 0f) (y - minY) / height else saved.vertical,
            )
        }
        val onLeft = x < (minX + maxX) / 2
        val hidden = if (parked) size / 2 else 0
        button.setPadding(if (onLeft) hidden else 0, 0, if (onLeft) 0 else hidden, 0)
        button.x = if (parked) {
            if (onLeft) minX - hidden else maxX + hidden
        } else x
        button.y = y
    }

    private fun touch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                pressed = true
                dragging = false
                button.isPressed = true
                host.requestDisallowInterceptTouchEvent(true)
                button.removeCallbacks(park)
                button.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val deltaX = event.rawX - downX
                val deltaY = event.rawY - downY
                if (dragging) position(startX + deltaX, startY + deltaY)
                else if (maxOf(abs(deltaX), abs(deltaY)) > ViewConfiguration.get(context).scaledTouchSlop) {
                    button.removeCallbacks(hold)
                    button.isPressed = false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val click = event.actionMasked == MotionEvent.ACTION_UP && !dragging && button.isPressed
                button.isPressed = false
                pressed = false
                button.removeCallbacks(hold)
                host.requestDisallowInterceptTouchEvent(false)
                if (click) button.performClick() else reveal()
            }
        }
        return true
    }
}

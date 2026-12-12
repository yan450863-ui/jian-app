package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.res.ColorStateList
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.view.ViewCompat
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
import mozilla.components.ui.icons.R as Icons
import kotlin.math.abs

internal class JianTranslationBubble(
    private val host: ViewGroup,
    private val memory: JianTranslationMemory,
    private val onStop: () -> Unit,
) {
    private val context = host.context
    private val size = JianChromeStyle.dp(context, 48)
    private val margin = JianChromeStyle.dp(context, 8)
    private val toolbarHeight = context.resources.getDimensionPixelSize(R.dimen.browser_toolbar_height)
    private val preferences = UserPreferences(context)
    private val toolbarAtTop get() = !preferences.shouldUseBottomToolbar
    private val tone = JianChromeStyle.Tone.Reading
    private val accessibility = context.getSystemService(AccessibilityManager::class.java)
    private val container = FrameLayout(context)
    private val button = AppCompatImageButton(context)
    private var stateLabel = 0
    private var parked = false
    private var dragging = false
    private var dragPosition: JianTranslationMemory.Position? = null
    private var dragMoved = false
    private var pressed = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val park = Runnable {
        if (canPark()) {
            parked = true
            position()
        }
    }
    private val hold = Runnable {
        if (pressed && button.isPressed) {
            dragging = true
            if (parked) {
                parked = false
                val saved = memory.position
                dragPosition = saved.copy(horizontal = if (saved.horizontal < .5f) 0f else 1f)
                position()
            }
            button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private val touchExplorationListener = AccessibilityManager.TouchExplorationStateChangeListener { reveal() }

    init {
        button.background = JianChromeStyle.background(context, radius = 16, tone = tone)
        button.imageTintList = ColorStateList.valueOf(context.getColor(tone.ink))
        button.scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        button.setPadding(0, 0, 0, 0)
        button.elevation = context.resources.displayMetrics.density * 4
        button.contentDescription = context.getString(R.string.jian_translation_auto_stop)
        status(R.string.jian_translation_checking)
        button.isFocusable = true
        button.setOnFocusChangeListener { _, focused -> if (focused) reveal() else schedulePark() }
        button.setOnClickListener { onStop() }
        button.setOnTouchListener { _, event -> touch(event) }
        ViewCompat.addAccessibilityAction(button, context.getString(R.string.jian_translation_move_left)) { _, _ ->
            moveToEdge(left = true)
        }
        ViewCompat.addAccessibilityAction(button, context.getString(R.string.jian_translation_move_right)) { _, _ ->
            moveToEdge(left = false)
        }
        container.addView(button, FrameLayout.LayoutParams(size, size))
        host.addView(container, ViewGroup.LayoutParams(-1, -1))
        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position() }
        accessibility?.addTouchExplorationStateChangeListener(touchExplorationListener)
        reveal()
    }

    fun status(resource: Int) {
        if (stateLabel == resource) return
        stateLabel = resource
        val icon = when (resource) {
            R.string.jian_translation_done, R.string.jian_translation_same_language,
            R.string.jian_translation_restored -> Icons.drawable.mozac_ic_checkmark_24
            R.string.jian_translation_checking, R.string.jian_translation_busy, R.string.jian_translation_restore_busy,
            R.string.jian_translation_timeout, R.string.jian_translation_restore_timeout -> Icons.drawable.mozac_ic_history_24
            R.string.jian_translation_model -> Icons.drawable.mozac_ic_download_24
            R.string.jian_translation_model_skipped -> Icons.drawable.mozac_ic_translate_24
            else -> Icons.drawable.mozac_ic_warning_24
        }
        button.setImageResource(icon)
        val status = context.getString(resource)
        ViewCompat.setStateDescription(button, status)
        button.tooltipText = context.getString(R.string.jian_translation_bubble_tooltip, status, button.contentDescription)
    }

    fun show(show: Boolean) {
        val visibility = if (show) View.VISIBLE else View.GONE
        if (container.visibility == visibility) return
        container.visibility = visibility
        if (show) reveal() else {
            button.removeCallbacks(park)
            endGesture()
        }
    }

    fun reveal() {
        parked = false
        position()
        schedulePark()
    }

    private fun canPark() = container.visibility == View.VISIBLE && !pressed && !button.isFocused &&
        accessibility?.isTouchExplorationEnabled != true

    private fun schedulePark() {
        button.removeCallbacks(park)
        if (canPark()) button.postDelayed(park, 2_000)
    }

    fun close() {
        show(false)
        accessibility?.removeTouchExplorationStateChangeListener(touchExplorationListener)
        host.removeView(container)
    }

    private fun position(requestX: Float? = null, requestY: Float? = null) {
        if (container.width <= 0 || container.height <= 0) return
        val maxX = (container.width - size).toFloat().coerceAtLeast(0f)
        val verticalRoom = (container.height - size).toFloat().coerceAtLeast(0f)
        val minY = (margin + if (toolbarAtTop) toolbarHeight else 0).toFloat().coerceAtMost(verticalRoom)
        val maxY = (verticalRoom - margin - if (toolbarAtTop) 0 else toolbarHeight).coerceAtLeast(minY)
        val height = maxY - minY
        val saved = dragPosition ?: memory.position
        val x = requestX?.coerceIn(0f, maxX) ?: (maxX * saved.horizontal)
        val y = requestY?.coerceIn(minY, maxY) ?: (minY + height * saved.vertical)
        if (requestX != null && requestY != null) {
            dragPosition = JianTranslationMemory.Position(
                if (maxX > 0f) x / maxX else saved.horizontal,
                if (height > 0f) (y - minY) / height else saved.vertical,
            )
        }
        val onLeft = x < maxX / 2
        val hidden = if (parked) size / 2 else 0
        button.setPadding(if (onLeft) hidden else 0, 0, if (onLeft) 0 else hidden, 0)
        button.x = if (parked) {
            if (onLeft) -hidden.toFloat() else maxX + hidden
        } else x
        button.y = y
    }

    private fun moveToEdge(left: Boolean): Boolean {
        if (pressed || container.width <= 0 || container.height <= 0) return false
        memory.position = memory.position.copy(horizontal = if (left) 0f else 1f)
        reveal()
        return true
    }

    private fun endGesture() {
        button.removeCallbacks(hold)
        button.isPressed = false
        if (pressed) host.requestDisallowInterceptTouchEvent(false)
        pressed = false
        dragging = false
        dragPosition = null
        dragMoved = false
    }

    private fun touch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = downX
                lastY = downY
                pressed = true
                dragging = false
                button.isPressed = true
                host.requestDisallowInterceptTouchEvent(true)
                button.removeCallbacks(park)
                button.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (!pressed) return true
                val deltaX = event.rawX - downX
                val deltaY = event.rawY - downY
                if (dragging) {
                    val stepX = event.rawX - lastX
                    val stepY = event.rawY - lastY
                    if (stepX != 0f || stepY != 0f) {
                        position(button.x + stepX, button.y + stepY)
                        dragMoved = true
                    }
                } else if (maxOf(abs(deltaX), abs(deltaY)) > touchSlop) {
                    button.removeCallbacks(hold)
                    button.isPressed = false
                }
                lastX = event.rawX
                lastY = event.rawY
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                endGesture()
                reveal()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!pressed) return true
                val click = event.actionMasked == MotionEvent.ACTION_UP && !dragging && button.isPressed &&
                    maxOf(abs(event.rawX - downX), abs(event.rawY - downY)) <= touchSlop
                if (event.actionMasked == MotionEvent.ACTION_UP && dragMoved) {
                    dragPosition?.let { memory.position = it }
                }
                endGesture()
                if (click) button.performClick() else reveal()
            }
        }
        return true
    }
}

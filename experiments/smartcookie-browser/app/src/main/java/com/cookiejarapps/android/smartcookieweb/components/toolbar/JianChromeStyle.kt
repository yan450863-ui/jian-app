// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.widget.ImageButton
import androidx.core.content.ContextCompat
import com.cookiejarapps.android.smartcookieweb.R
import kotlin.math.roundToInt

/** Browser surfaces and shared functional color roles. */
internal object JianChromeStyle {
    enum class Tone(val fill: Int, val ink: Int) {
        Reading(R.color.jian_browser_reading_fill, R.color.jian_browser_reading_ink),
        Download(R.color.jian_browser_download_fill, R.color.jian_browser_download_ink),
        Library(R.color.jian_browser_library_fill, R.color.jian_browser_library_ink),
        Extension(R.color.jian_browser_extension_fill, R.color.jian_browser_extension_ink),
        System(R.color.jian_browser_system_fill, R.color.jian_browser_system_ink),
        Private(R.color.jian_browser_private_fill, R.color.jian_browser_private_ink),
    }

    fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    fun color(context: Context, id: Int) = ContextCompat.getColor(context, id)

    fun shape(context: Context, color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
    }

    fun background(context: Context, radius: Int = 12, tone: Tone? = null): android.graphics.drawable.Drawable {
        val fill = tone?.let { color(context, it.fill) } ?: Color.TRANSPARENT
        val states = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), shape(context, Color.TRANSPARENT, radius))
            addState(intArrayOf(android.R.attr.state_focused), shape(context, fill, radius).apply {
                setStroke(dp(context, 2), color(context, R.color.jian_browser_focus))
            })
            addState(intArrayOf(android.R.attr.state_pressed), shape(context, color(context, R.color.jian_browser_pressed), radius))
            addState(intArrayOf(android.R.attr.state_selected), shape(context, color(context, R.color.jian_browser_selected), radius))
            addState(intArrayOf(android.R.attr.state_hovered), shape(context, color(context, R.color.jian_browser_selected), radius))
            addState(intArrayOf(), shape(context, fill, radius))
        }
        return if (ValueAnimator.areAnimatorsEnabled()) {
            RippleDrawable(ColorStateList.valueOf(0x18262626), states, shape(context, Color.WHITE, radius))
        } else states
    }

    fun ink(context: Context) = ColorStateList(
        arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(color(context, R.color.jian_browser_disabled), color(context, R.color.jian_browser_ink))
    )

    fun badgeSize(compact: Boolean) = if (compact) 28 else 32

    fun badge(
        context: Context,
        drawable: Int,
        tone: Tone,
        enabled: Boolean,
        compact: Boolean,
        iconSize: Int = 24,
        selected: Boolean = false,
    ): LayerDrawable? {
        val icon = ContextCompat.getDrawable(context, drawable)?.mutate() ?: return null
        val ink = when {
            !enabled -> R.color.jian_browser_disabled
            selected -> R.color.jian_browser_surface
            else -> tone.ink
        }
        val fill = when {
            !enabled -> android.R.color.transparent
            selected -> tone.ink
            else -> android.R.color.transparent
        }
        val size = dp(context, badgeSize(compact))
        val glyphSize = dp(context, iconSize)
        icon.setTint(color(context, ink))
        return LayerDrawable(arrayOf(shape(context, color(context, fill), 10), icon)).apply {
            setLayerSize(1, glyphSize, glyphSize)
            setLayerGravity(1, android.view.Gravity.CENTER)
            setBounds(0, 0, size, size)
        }
    }

    fun icon(context: Context, drawable: Int, label: String, tone: Tone? = null, iconSize: Int = 24,
        click: () -> Unit) = ImageButton(context).apply {
        val source = ContextCompat.getDrawable(context, drawable)!!
        setImageDrawable(LayerDrawable(arrayOf(source)).apply {
            setLayerSize(0, dp(context, iconSize), dp(context, iconSize))
            setLayerGravity(0, android.view.Gravity.CENTER)
        })
        imageTintList = if (tone == null) ink(context) else ColorStateList.valueOf(color(context, tone.ink))
        contentDescription = label
        tooltipText = label
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        val padding = dp(context, (48 - iconSize) / 2)
        setPadding(padding, padding, padding, padding)
        minimumWidth = dp(context, 48)
        minimumHeight = dp(context, 48)
        background = background(context, tone = tone)
        stateListAnimator = null
        elevation = 0f
        isFocusable = true
        setOnClickListener { click() }
    }
}

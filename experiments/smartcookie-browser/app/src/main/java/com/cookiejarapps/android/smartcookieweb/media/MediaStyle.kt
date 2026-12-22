// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import android.graphics.drawable.GradientDrawable
import android.view.View

internal const val SKY = 0xffffffff.toInt()
internal const val OCEAN = 0xff1868bc.toInt()
internal const val VIOLET = 0xff34475a.toInt()
internal fun com.google.android.material.button.MaterialButton.mediaStyle(primary: Boolean = false) {
    strokeWidth = 0
    cornerRadius = (12 * resources.displayMetrics.density).toInt()
    backgroundTintList = android.content.res.ColorStateList.valueOf(if (primary) VIOLET else 0xfff3f5f8.toInt())
    setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
        intArrayOf(0xff8b98a6.toInt(), if (primary) SKY else VIOLET)))
    textSize = 14f
    letterSpacing = 0f
}
internal fun View.tile(color: Int, radius: Int = 16) {
    background = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * resources.displayMetrics.density
    }
}

package com.cookiejarapps.android.smartcookieweb.browser.bookmark.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.recyclerview.widget.RecyclerView

class BookmarkRecyclerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : RecyclerView(context, attrs) {
    var isReleasingTouch: Boolean = false
        private set

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        isReleasingTouch = event.actionMasked == MotionEvent.ACTION_UP
        return try {
            super.dispatchTouchEvent(event)
        } finally {
            isReleasingTouch = false
        }
    }
}

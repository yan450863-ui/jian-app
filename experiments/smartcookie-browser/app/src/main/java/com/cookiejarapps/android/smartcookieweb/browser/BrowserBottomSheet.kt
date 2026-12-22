package com.cookiejarapps.android.smartcookieweb.browser

import android.app.Dialog
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.ImageButton
import androidx.activity.OnBackPressedCallback
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.recyclerview.widget.RecyclerView
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.components.toolbar.JianChromeStyle
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.R as MaterialResources

abstract class BrowserBottomSheet : BottomSheetDialogFragment() {
    protected open val fullHeight: Boolean = false
    protected open fun preferredHalfBodyHeight(): Int? = null
    protected open val isSheetPrivate: Boolean
        get() = (requireActivity() as BrowserActivity).isJianPrivateMode

    private var resizeCallback: BottomSheetBehavior.BottomSheetCallback? = null
    private var viewportHost: View? = null
    private var viewportUpdate: OneShotPreDrawListener? = null
    private var restoreHalfAfterInput = false
    private val viewportLayoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        scheduleViewportUpdate()
    }

    private fun isTabletWindow() = resources.getBoolean(R.bool.jian_wide_window)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        (super.onCreateDialog(savedInstanceState) as BottomSheetDialog).apply {
            val tablet = isTabletWindow()
            behavior.isFitToContents = false
            behavior.halfExpandedRatio = 0.60f
            behavior.skipCollapsed = true
            behavior.isDraggableOnNestedScroll = false
            behavior.saveFlags = BottomSheetBehavior.SAVE_NONE
            behavior.state = if (fullHeight || tablet) BottomSheetBehavior.STATE_EXPANDED else
                savedInstanceState?.getInt(SHEET_STATE) ?: BottomSheetBehavior.STATE_HALF_EXPANDED
            behavior.isDraggable = !fullHeight && !tablet
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val sheet = dialog as BottomSheetDialog
        val resize = view.findViewById<ImageButton>(R.id.jian_sheet_resize)
        resize?.background = JianChromeStyle.background(view.context)
        resize?.setOnClickListener {
            restoreHalfAfterInput = false
            when (sheet.behavior.state) {
                BottomSheetBehavior.STATE_EXPANDED -> sheet.behavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
                BottomSheetBehavior.STATE_HALF_EXPANDED, BottomSheetBehavior.STATE_COLLAPSED -> expandSheet()
            }
        }
        resize?.isVisible = !fullHeight && !isTabletWindow()
        resize?.let { updateResizeButton(it, sheet.behavior.state) }
        resizeCallback = object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (newState == BottomSheetBehavior.STATE_DRAGGING) restoreHalfAfterInput = false
                resize?.let { updateResizeButton(it, newState) }
                scheduleViewportUpdate()
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
        }.also(sheet.behavior::addBottomSheetCallback)
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            scheduleViewportUpdate()
            insets
        }
        sheet.onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!handleSheetBack()) dismiss()
                }
            },
        )
    }

    override fun onStart() {
        super.onStart()
        updateSheetLayout()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (view != null && dialog?.isShowing == true) updateSheetLayout()
    }

    private fun updateSheetLayout() {
        val sheet = dialog as BottomSheetDialog
        val container = sheet.findViewById<View>(MaterialResources.id.design_bottom_sheet) ?: return
        val tablet = isTabletWindow()
        container.setBackgroundResource(
            when {
                tablet -> R.drawable.jian_navigation_side_sheet_surface
                fullHeight -> R.color.jian_browser_surface
                else -> R.drawable.jian_navigation_sheet_surface
            }
        )
        container.clipToOutline = tablet
        container.layoutParams = (container.layoutParams as CoordinatorLayout.LayoutParams).apply {
            height = ViewGroup.LayoutParams.MATCH_PARENT
            width = if (tablet) sideSheetWidth(container.context) else ViewGroup.LayoutParams.MATCH_PARENT
            gravity = if (tablet) Gravity.END else Gravity.BOTTOM
        }
        sheet.behavior.isDraggable = !fullHeight && !tablet
        if (tablet) {
            restoreHalfAfterInput = false
            expandSheet()
            sheet.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            sheet.window?.setDimAmount(0.18f)
        } else if (fullHeight) {
            sheet.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        } else {
            sheet.window?.setDimAmount(0.32f)
        }
        val insets = ViewCompat.getRootWindowInsets(requireActivity().window.decorView)
        sheet.behavior.expandedOffset = if (fullHeight || tablet) 0 else insets?.getInsets(
            WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
        )?.top ?: 0
        setSheetPrivate(isSheetPrivate)
        val host = container.parent as View
        if (viewportHost !== host) {
            viewportHost?.viewTreeObserver?.removeOnGlobalLayoutListener(viewportLayoutListener)
            viewportHost = host
            host.viewTreeObserver.addOnGlobalLayoutListener(viewportLayoutListener)
        }
        scheduleViewportUpdate()
    }

    override fun onDestroyView() {
        restoreHalfAfterInput = false
        viewportHost?.viewTreeObserver?.removeOnGlobalLayoutListener(viewportLayoutListener)
        viewportHost = null
        viewportUpdate?.removeListener()
        viewportUpdate = null
        view?.let { ViewCompat.setOnApplyWindowInsetsListener(it, null) }
        resizeCallback?.let { (dialog as? BottomSheetDialog)?.behavior?.removeBottomSheetCallback(it) }
        resizeCallback = null
        super.onDestroyView()
    }

    protected fun scheduleViewportUpdate() {
        val content = view ?: return
        val sheet = dialog as? BottomSheetDialog ?: return
        val host = viewportHost ?: return
        if (viewportUpdate != null) return
        viewportUpdate = host.doOnPreDraw {
            viewportUpdate = null
            updateViewport(content, sheet, host)
        }
        host.invalidate()
    }

    private fun updateViewport(content: View, sheet: BottomSheetDialog, host: View) {
        val behavior = sheet.behavior
        val state = behavior.state
        val expanded = state == BottomSheetBehavior.STATE_EXPANDED
        if (!expanded && state != BottomSheetBehavior.STATE_HALF_EXPANDED &&
            state != BottomSheetBehavior.STATE_COLLAPSED) return

        val location = IntArray(2)
        host.getLocationOnScreen(location)
        val hostTop = location[1]
        val window = sheet.window ?: return
        val bottomTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
            WindowInsetsCompat.Type.ime()
        val insets = ViewCompat.getRootWindowInsets(content)
        val windowBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && insets != null) {
            window.windowManager.currentWindowMetrics.bounds.bottom - insets.getInsets(bottomTypes).bottom
        } else {
            Rect().also(content::getWindowVisibleDisplayFrame).bottom
        }
        val visibleBottom = minOf(hostTop + host.height, windowBottom)
        val resize = content.findViewById<ImageButton>(R.id.jian_sheet_resize)
        val toolbar = content.findViewById<View>(R.id.toolbar_appbar)
        val extraResizeHeight = if (resize == null || toolbar.findViewById<View>(R.id.jian_sheet_resize) === resize) 0 else resize.layoutParams.height
        if (!isTabletWindow()) preferredHalfBodyHeight()?.let { bodyHeight ->
            val wanted = toolbar.measuredHeight + extraResizeHeight + bodyHeight +
                (hostTop + host.height - visibleBottom) + JianChromeStyle.dp(content.context, 2)
            val ratio = (wanted.toFloat() / host.height.coerceAtLeast(1)).coerceIn(0.10f, 0.60f)
            if (kotlin.math.abs(behavior.halfExpandedRatio - ratio) > 0.001f) {
                behavior.halfExpandedRatio = ratio
                host.requestLayout()
            }
        }
        val halfTop = hostTop + (host.height * (1f - behavior.halfExpandedRatio)).toInt()
        val minimumHalfHeight = extraResizeHeight + toolbar.measuredHeight + minimumHalfBodyHeight()
        val halfFits = visibleBottom - halfTop >= minimumHalfHeight
        resize?.isVisible = !fullHeight && !isTabletWindow() && halfFits
        if (restoreHalfAfterInput && insets?.isVisible(WindowInsetsCompat.Type.ime()) == false) {
            restoreHalfAfterInput = false
            if (expanded && halfFits) behavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
        }
        if (!halfFits && !expanded) {
            expandSheet()
            return
        }

        content.getLocationOnScreen(location)
        val covered = (location[1] + content.height - visibleBottom).coerceIn(0, content.height)
        if (content.paddingBottom != covered) content.updatePadding(bottom = covered)
    }

    protected abstract fun minimumHalfBodyHeight(): Int

    protected fun halfSheetListHeight(rows: RecyclerView, emptyState: View, minimumRowHeight: Int): Int {
        if (emptyState.isVisible) {
            return maxOf(emptyState.measuredHeight, JianChromeStyle.dp(emptyState.context, 48))
        }
        val firstRow = rows.getChildAt(0)
        val measuredRow = firstRow?.let { rows.layoutManager?.getDecoratedMeasuredHeight(it) } ?: 0
        return rows.paddingTop + maxOf(minimumRowHeight, measuredRow) + rows.paddingBottom
    }

    private fun updateResizeButton(button: ImageButton, state: Int) {
        if (state != BottomSheetBehavior.STATE_EXPANDED && state != BottomSheetBehavior.STATE_HALF_EXPANDED &&
            state != BottomSheetBehavior.STATE_COLLAPSED) return
        val expanded = state == BottomSheetBehavior.STATE_EXPANDED
        button.setImageLevel(if (expanded) 1 else 0)
        val label = getText(if (expanded) R.string.jian_sheet_shrink else R.string.jian_sheet_expand)
        button.contentDescription = label
        button.tooltipText = label
    }

    protected fun expandSheet() {
        (dialog as? BottomSheetDialog)?.behavior?.state = BottomSheetBehavior.STATE_EXPANDED
    }

    protected fun expandSheetForInput(): Boolean {
        val behavior = (dialog as? BottomSheetDialog)?.behavior ?: return false
        val wasHalf = restoreHalfAfterInput || behavior.state == BottomSheetBehavior.STATE_HALF_EXPANDED
        restoreHalfAfterInput = false
        expandSheet()
        return wasHalf
    }

    protected fun restoreHalfSheetAfterInput() {
        restoreHalfAfterInput = true
        scheduleViewportUpdate()
    }

    protected fun setSheetPrivate(isPrivate: Boolean) {
        val window = dialog?.window ?: return
        if (isPrivate) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    protected open fun handleSheetBack() = false

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val state = (dialog as? BottomSheetDialog)?.behavior?.state
        outState.putInt(SHEET_STATE, if (state == BottomSheetBehavior.STATE_EXPANDED) state
            else BottomSheetBehavior.STATE_HALF_EXPANDED)
    }

    private companion object {
        const val SHEET_STATE = "jian_navigation_sheet_state"
    }

    private fun sideSheetWidth(context: android.content.Context): Int {
        val screenWidthDp = context.resources.configuration.screenWidthDp.coerceAtLeast(600)
        val widthDp = if (fullHeight) (screenWidthDp / 2).coerceIn(360, 432)
            else (screenWidthDp * 0.64f).toInt().coerceIn(368, 576)
        return JianChromeStyle.dp(context, widthDp)
    }
}

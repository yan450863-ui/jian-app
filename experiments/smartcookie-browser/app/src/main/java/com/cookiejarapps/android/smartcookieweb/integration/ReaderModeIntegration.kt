package com.cookiejarapps.android.smartcookieweb.integration

import android.content.Context
import com.google.android.material.floatingactionbutton.FloatingActionButton
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.feature.readerview.ReaderViewFeature
import mozilla.components.feature.readerview.view.ReaderViewControlsView
import mozilla.components.support.base.feature.UserInteractionHandler
import mozilla.components.support.base.feature.LifecycleAwareFeature

@Suppress("UndocumentedPublicClass")
class ReaderModeIntegration(
    context: Context,
    engine: Engine,
    private val store: BrowserStore,
    view: ReaderViewControlsView,
    private val readerViewAppearanceButton: FloatingActionButton
) : LifecycleAwareFeature, UserInteractionHandler {

    private val feature = ReaderViewFeature(context, engine, store, view) { _, active ->
        if (active) readerViewAppearanceButton.show() else readerViewAppearanceButton.hide()
    }

    init {
        readerViewAppearanceButton.setOnClickListener { feature.showControls() }
    }

    fun toggle(tabId: String) {
        val tab = store.state.selectedTab?.takeIf { it.id == tabId } ?: return
        if (tab.readerState.active) {
            feature.hideControls()
            feature.hideReaderView()
        } else if (tab.readerState.readerable) {
            feature.showReaderView()
        }
    }

    override fun start() {
        feature.start()
    }

    override fun stop() {
        feature.stop()
    }

    override fun onBackPressed(): Boolean {
        return feature.onBackPressed()
    }
}

package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.util.JsonWriter
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.EngineState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.EngineSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSleepStatusTest {
    private val snapshot = Snapshot()
    private val page = TabSessionState(
        id = "older-page",
        content = ContentState("https://example.test/"),
        engineState = EngineState(engineSessionState = snapshot),
    )

    @Test fun aSnapshotAloneDoesNotMarkAColdTabAsSleeping() {
        val status = TabSleepStatus()
        BrowserStore(BrowserState(tabs = listOf(page)), listOf(status))

        assertTrue(status.ids.value.isEmpty())
        assertFalse(status.recordSuspended(null, snapshot))
        assertFalse(status.recordSuspended(page, Snapshot()))
        assertFalse(status.recordSuspended(page.copy(content = page.content.copy(private = true)), snapshot))
        assertFalse(status.recordSuspended(page.copy(engineState = page.engineState.copy(crashed = true)), snapshot))
        assertTrue(status.ids.value.isEmpty())
        assertTrue(status.recordSuspended(page, snapshot))
        assertEquals(setOf(page.id), status.ids.value)
    }

    @Test fun removingATabClearsOnlyItsMarkAndDoesNotRestoreItOnReopen() {
        val other = page.copy(id = "second-page")
        val status = TabSleepStatus()
        val store = BrowserStore(BrowserState(tabs = listOf(page, other)), listOf(status))
        status.recordSuspended(page, snapshot)
        status.recordSuspended(other, snapshot)

        store.dispatch(TabListAction.RemoveTabAction(page.id))
        assertEquals(setOf(other.id), status.ids.value)
        store.dispatch(TabListAction.AddTabAction(page))
        assertEquals(setOf(other.id), status.ids.value)
    }

    @Test fun clearingHistoryDropsMarksWhoseSnapshotsWereRemoved() {
        val status = TabSleepStatus()
        val store = BrowserStore(BrowserState(tabs = listOf(page)), listOf(status))
        status.recordSuspended(page, snapshot)

        store.dispatch(EngineAction.PurgeHistoryAction)

        assertTrue(status.ids.value.isEmpty())
    }

    private class Snapshot : EngineSessionState {
        override fun writeTo(writer: JsonWriter) = Unit
    }
}

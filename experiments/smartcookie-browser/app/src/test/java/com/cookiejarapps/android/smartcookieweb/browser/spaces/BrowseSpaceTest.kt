// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.spaces

import com.cookiejarapps.android.smartcookieweb.ecosystem.EcosystemPageRead
import com.cookiejarapps.android.smartcookieweb.ecosystem.isBackgroundTaskTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.feature.tabs.TabsUseCases
import org.junit.Assert.*
import org.junit.Test

class BrowseSpaceTest {
    @Test fun onlyExactUserSpaceKeysAreAccepted() {
        assertEquals(BrowseSpace.AI, BrowseSpace.forTask("ai"))
        assertEquals(BrowseSpace.GENERAL, BrowseSpace.forTask("general"))
        listOf(null, "", "AI", "general ", "work", "personal", "temporary", "default").forEach {
            assertNull(BrowseSpace.forTask(it))
        }
    }

    @Test fun rotatingOnePartitionNeverUsesAnotherPartitionOrDefault() {
        BrowseSpace.entries.filterNot { it == BrowseSpace.GENERAL }.forEach { space ->
            val id = space.newContext()
            assertNotEquals(id, space.newContext())
            assertFalse(space.owns(null))
            assertEquals(listOf(space), BrowseSpace.entries.filter { it.owns(id) })
            assertFalse(createTab("https://example.test", contextId = id).isBackgroundTaskTab())
        }
    }

    @Test fun legacyTaskUsesAIContextAndTakeoverPreservesItsPageButRevokesAccess() = runBlocking {
        val context = BrowseSpace.AI.newContext()
        val bridge = EcosystemPageRead(this) { context }
        val general = BrowserStore(BrowserState(restoreComplete = true))
        val ai = BrowserStore(BrowserState(restoreComplete = true), listOf(bridge.protectTaskTab))
        val cases = TabsUseCases(general, Dispatchers.Unconfined, Dispatchers.Unconfined)
        val token = requireNotNull(bridge.openBackground(71, null, ai, cases).second)
        val id = requireNotNull(bridge.temporaryTabId)
        assertSame(ai, bridge.taskStore(general))
        assertTrue(general.state.tabs.isEmpty())
        assertEquals(context, ai.state.findTab(id)?.contextId)
        assertEquals(context, ai.state.selectedTab?.contextId)
        ai.dispatch(TabListAction.SelectTabAction(id))
        assertNotEquals(id, ai.state.selectedTabId)
        assertEquals("BUSY", bridge.openBackground(71, null, general, cases, BrowseSpace.GENERAL).first)
        assertTrue(bridge.takeOver(id))
        assertSame(general, bridge.taskStore(general))
        assertEquals("PERMISSION", bridge.snapshot(71, token, ai).status)
        ai.dispatch(TabListAction.SelectTabAction(id))
        assertEquals(id, ai.state.selectedTabId)
        assertEquals(context, ai.state.selectedTab?.contextId)
    }

    @Test fun unsupportedSpaceAndMisconfiguredAIContextFailBeforeCreatingTabs() = runBlocking {
        val bridge = EcosystemPageRead(this) { BrowseSpace.WORK.newContext() }
        val store = BrowserStore(BrowserState(restoreComplete = true))
        val cases = TabsUseCases(store, Dispatchers.Unconfined, Dispatchers.Unconfined)
        for (space in BrowseSpace.entries.filterNot { it == BrowseSpace.GENERAL }) {
            assertEquals("BAD_ARGS", bridge.openBackground(71, null, store, cases, space).first)
            assertTrue(store.state.tabs.isEmpty())
            assertNull(bridge.taskTab.value)
        }
    }

    @Test fun cancellingTaskLeavesManualAITabsAlone() = runBlocking {
        val bridge = EcosystemPageRead(this)
        val manual = createTab("https://example.test", contextId = BrowseSpace.AI.prefix)
        val ai = BrowserStore(BrowserState(tabs = listOf(manual), selectedTabId = manual.id, restoreComplete = true),
            listOf(bridge.protectTaskTab))
        val cases = TabsUseCases(ai, Dispatchers.Unconfined, Dispatchers.Unconfined)
        val token = requireNotNull(bridge.openBackground(71, null, ai, cases, BrowseSpace.AI).second)
        assertEquals("OK", bridge.revoke(71, token))
        assertEquals(listOf(manual.id), ai.state.tabs.map { it.id })
        assertEquals("PERMISSION", bridge.snapshot(71, token, ai).status)
    }
}

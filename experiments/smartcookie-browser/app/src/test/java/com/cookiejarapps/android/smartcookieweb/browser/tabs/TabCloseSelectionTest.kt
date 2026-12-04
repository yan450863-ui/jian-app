package com.cookiejarapps.android.smartcookieweb.browser.tabs

import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.TabSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabCloseSelectionTest {
    private fun tab(id: String, private: Boolean = false) =
        TabSessionState(id = id, content = ContentState("https://example.test/$id", private = private), createdAt = 0)

    @Test fun selectsTheNextTabInTheSameGroupRatherThanJumpingToTheEnd() {
        val selected = tab("selected")
        val tabs = listOf(tab("previous"), selected, tab("private", true), tab("next"), tab("last"))
        assertEquals("next", tabAfterClosingSelection(tabs, selected, setOf("selected")))
    }

    @Test fun selectsThePreviousSurvivorWhenNoFollowingTabRemains() {
        val selected = tab("selected")
        val tabs = listOf(tab("first"), tab("previous"), selected, tab("next"), tab("private", true))
        assertEquals("previous", tabAfterClosingSelection(tabs, selected, setOf("selected", "next")))
    }

    @Test fun staysInPrivateUntilTheLastPrivateTabCloses() {
        val selected = tab("selected", true)
        val tabs = listOf(tab("private", true), selected, tab("normal"))
        assertEquals("private", tabAfterClosingSelection(tabs, selected, setOf("selected")))
        assertEquals("normal", tabAfterClosingSelection(tabs, selected, setOf("selected", "private")))
        assertNull(tabAfterClosingSelection(tabs, selected, setOf("selected", "private", "normal")))
    }

    @Test fun doesNotEnterPrivateWhenTheLastNormalTabCloses() {
        val selected = tab("selected")
        assertNull(tabAfterClosingSelection(listOf(selected, tab("private", true)), selected, setOf("selected")))
    }

    @Test fun bulkPickerListsOnlyTheCurrentGroupAndSkipsTheTaskTab() {
        val tabs = listOf(tab("normal"), tab("private", true), tab("task"))
        assertEquals(listOf("normal"), TabCloseSelection(tabs, false, "task").candidates.map { it.id })
        val privateSelection = TabCloseSelection(tabs, true, "task")
        assertEquals(listOf("private"), privateSelection.candidates.map { it.id })
        assertNull(privateSelection.resolve(setOf("normal", "private"), tabs, "task"))
    }

    @Test fun bulkCloseKeepsUncheckedTabsAndIgnoresUnrelatedAdditionsAndReordering() {
        val first = tab("first")
        val second = tab("second")
        val unchecked = tab("unchecked")
        val selection = TabCloseSelection(listOf(first, second, unchecked), false, null)
        val live = listOf(tab("new"), second, unchecked, first)
        assertEquals(listOf("first", "second"), selection.resolve(setOf("second", "first"), live, null))
        assertNull(selection.resolve(setOf("new"), live, null))
        assertNull(selection.resolve(emptySet(), live, null))
    }

    @Test fun bulkCloseRejectsTheWholeBatchIfAnApprovedTabChanges() {
        val first = tab("first")
        val second = tab("second")
        val tabs = listOf(first, second)
        val selection = TabCloseSelection(tabs, false, null)
        val ids = setOf("first", "second")
        val navigated = second.copy(content = second.content.copy(url = "https://example.test/another-page"))
        assertNull(selection.resolve(ids, listOf(first, navigated), null))
        assertNull(selection.resolve(ids, listOf(first), null))
        assertNull(selection.resolve(ids, listOf(first, tab("second", true)), null))
        assertNull(selection.resolve(ids, tabs, "second"))
    }

    @Test fun groupCloseRetainsCurrentManualAndTaskTabs() {
        val tabs = listOf(tab("current"), tab("other"), tab("kept"), tab("task"), tab("private", true))
        val keepOpen = setOf("kept")
        val selection = TabCloseSelection(tabs, false, "task", keepOpen)
        assertEquals(listOf("other"), selection.resolveBulk(tabs, "task", keepOpen, "current"))
        assertEquals(listOf("current", "other"), selection.resolveBulk(tabs, "task", keepOpen, null))
        assertNull(selection.resolveBulk(tabs, "task", keepOpen + "other", "current"))
        assertNull(selection.resolveBulk(tabs, null, keepOpen, "current"))
        assertNull(selection.resolveBulk(tabs + tab("new"), "task", keepOpen, "current"))
    }
}

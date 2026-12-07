// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.tabs

import android.util.JsonWriter
import com.squareup.moshi.JsonReader
import mozilla.components.browser.state.state.ContentState
import mozilla.components.browser.state.state.EngineState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.recover.toTabSessionState
import mozilla.components.concept.engine.EngineSessionState
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JianRecentlyClosedTest {
    private var saved: String? = null
    private var time = 100L
    private val page = TabSessionState(
        id = "article",
        content = ContentState("https://example.test/article?q=1#section", title = "演示文章"),
    )

    private fun history() = JianRecentlyClosed(read = { saved }, write = { saved = it }, now = { time })

    @Test fun recreatingHistoryRestoresAddressAndTitleWithNewIndependentIds() {
        history().remember(listOf(page))

        val first = history().snapshot().single()
        val second = history().snapshot().single()
        assertEquals(page.content.url, first.state.url)
        assertEquals(page.content.title, first.state.title)
        assertNotEquals(page.id, first.state.id)
        assertNotEquals(first.state.id, second.state.id)
        assertNull(first.engineSessionState)
        val reopened = first.toTabSessionState()
        assertEquals(page.content.url, reopened.content.url)
        assertFalse(reopened.content.private)
        assertNull(reopened.contextId)
        assertNull(reopened.engineState.engineSessionState)
    }

    @Test fun sameProcessKeepsTheEngineSnapshotButOnlyMinimalMetadataIsSaved() {
        val snapshot = object : EngineSessionState {
            override fun writeTo(writer: JsonWriter) = error("Engine state must not be persisted")
        }
        val source = page.copy(
            parentId = "parent",
            content = page.content.copy(searchTerms = "private form text", hasFormData = true),
            engineState = EngineState(engineSessionState = snapshot),
        )
        val current = history()
        val closed = current.remember(listOf(source)).single()
        assertSame(snapshot, closed.engineSessionState)
        assertSame(closed, current.snapshot().single())

        val root = JsonReader.of(Buffer().writeUtf8(requireNotNull(saved))).readJsonValue() as Map<*, *>
        val record = (root["entries"] as List<*>).single() as Map<*, *>
        assertEquals(setOf("url", "title", "closedAt"), record.keys)
        assertEquals(100.0, record["closedAt"])
        val restored = history().snapshot().single()
        assertNull(restored.state.parentId)
        assertEquals("", restored.state.searchTerm)
        assertFalse(restored.state.hasFormData)
        assertNull(restored.engineSessionState)
    }

    @Test fun privateTaskIsolatedLocalAndInvalidPagesNeverEnterHistoryOrStorage() {
        val excluded = listOf(
            page.copy(id = "private", content = page.content.copy(private = true)),
            page.copy(id = "task"),
            page.copy(id = "isolated", contextId = "container"),
        ) + listOf("about:homepage", "file:///article", "https:///missing-host", "https://user@example.test/")
            .mapIndexed { index, url -> page.copy(id = "invalid-$index", content = page.content.copy(url = url)) }
        val current = history()

        assertTrue(current.remember(excluded, taskTabId = "task").isEmpty())
        assertTrue(current.snapshot().isEmpty())
        assertNull(saved)
        current.remember(excluded + page, taskTabId = "task")
        assertEquals(listOf(page.content.url), history().snapshot().map { it.state.url })
    }

    @Test fun newestTwentyAreKeptInOrderAcrossRecreation() {
        val current = history()
        for (index in 0 until 25) {
            time = index.toLong()
            current.remember(listOf(page.copy(id = "tab-$index", content = page.content.copy(url = "https://example.test/$index"))))
        }
        val expected = (24 downTo 5).map { "https://example.test/$it" }
        assertEquals(expected, current.snapshot().map { it.state.url })
        assertEquals(expected, history().snapshot().map { it.state.url })
    }

    @Test fun rememberingTheSameTabAgainReplacesItsOldAddressAndTime() {
        val current = history()
        current.remember(listOf(page))
        time = 200
        val moved = page.copy(content = page.content.copy(url = "https://example.test/next"))
        current.remember(listOf(moved))
        assertEquals(listOf(moved.content.url), history().snapshot().map { it.state.url })
        current.clearSince(200)
        assertTrue(history().snapshot().isEmpty())
    }

    @Test fun clearSinceIncludesTheBoundaryAndStaysClearedAfterRecreation() {
        val current = history()
        current.remember(listOf(page))
        time = 200
        current.remember(listOf(page.copy(id = "boundary")))
        time = 300
        current.remember(listOf(page.copy(id = "latest")))

        val restarted = history()
        restarted.clearSince(200)
        assertEquals(1, history().snapshot().size)
        restarted.clearSince(0)
        assertNull(saved)
        assertTrue(history().snapshot().isEmpty())
    }

    @Test fun removalRequiresTheCurrentRecordAndPersistsSuccessfulRestore() {
        val current = history()
        val closed = current.remember(listOf(page)).single()
        current.remove(closed.copy())
        assertTrue(current.contains(closed))
        assertEquals(1, history().snapshot().size)
        current.remove(closed)
        assertFalse(current.contains(closed))
        assertNull(saved)
        assertTrue(history().snapshot().isEmpty())
    }

    @Test fun corruptOrUnknownStorageCannotCrashOrRestoreUntrustedRecords() {
        for (value in listOf("", "{", "[]", "{\"schema\":2,\"entries\":[]}", "{\"schema\":1,\"entries\":[]} []")) {
            saved = value
            assertTrue(history().snapshot().isEmpty())
        }
        saved = """{"schema":1,"entries":[
            {"url":"file:///private","title":"local","closedAt":1},
            {"url":"https://example.test/bad-time","title":"bad","closedAt":-1},
            {"url":"https://example.test/fraction","title":"bad","closedAt":1.5},
            {"url":"https://example.test/missing","closedAt":1},
            null,
            {"url":"https://example.test/good","title":"正常","closedAt":10}
        ]}"""
        assertEquals(listOf("https://example.test/good"), history().snapshot().map { it.state.url })
    }

    @Test fun longAddressesStayRecoverableInMemoryWithoutBloatedStorage() {
        val current = history()
        val longPage = page.copy(id = "long", content = page.content.copy(url = "https://example.test/" + "a".repeat(33_000)))
        val closed = current.remember(listOf(longPage)).single()
        assertSame(closed, current.snapshot().single())
        assertNull(saved)
        current.remember(listOf(page.copy(content = page.content.copy(title = "长".repeat(5_000)))))
        assertEquals(page.content.url, history().snapshot().single().state.url)
        assertEquals(4_096, history().snapshot().single().state.title.length)
    }
}

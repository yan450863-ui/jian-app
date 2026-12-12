package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.os.Bundle
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cookiejarapps.android.smartcookieweb.ext.components
import com.cookiejarapps.android.smartcookieweb.browser.spaces.BrowseSpace
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.selector.findTab
import mozilla.components.concept.engine.EngineSession.LoadUrlFlags
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in device smoke: an isolated public example.com tab, never any existing user document. */
@RunWith(AndroidJUnit4::class)
class TaskViewportSmokeTest {
    private fun <T> main(block: suspend () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    @Test fun realBackgroundLayoutScrollBoundaryAndTakeover() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.components
        val owner = Process.myUid()
        val observations = JSONObject()
        var token: String? = null
        var taskId: String? = null
        var failure: Throwable? = null
        val deadline = System.currentTimeMillis() + 45_000
        while (!main { app.store.state.restoreComplete } && System.currentTimeMillis() < deadline) Thread.sleep(100)
        val original = main { app.store.state }
        assertTrue(original.restoreComplete)
        assertNull("Existing authorized tasks must not be disturbed", main { app.ecosystemPageRead.taskTab.value })
        try {
            val (status, granted) = main {
                app.ecosystemPageRead.openBackground(owner,
                    "https://example.com/?jian-viewport-smoke=${UUID.randomUUID()}", app.store, app.tabsUseCases, BrowseSpace.GENERAL)
            }
            assertEquals("LOADING", status)
            token = requireNotNull(granted)
            taskId = main { app.ecosystemPageRead.temporaryTabId }
            val ownedId = requireNotNull(taskId)
            fun snapshot(): PageReadResult = main { app.ecosystemPageRead.snapshot(owner, granted, app.store) }
            fun awaitSnapshot(predicate: (PageReadResult) -> Boolean): PageReadResult {
                val until = System.currentTimeMillis() + 25_000
                var result = snapshot()
                while (!predicate(result) && System.currentTimeMillis() < until) {
                    Thread.sleep(150)
                    result = snapshot()
                }
                observations.put("lastSnapshotStatus", result.status).put("lastTargetState", result.targetState)
                return result
            }
            val initial = awaitSnapshot { it.status == "OK" && it.viewport?.available == true }
            assertEquals("OK", initial.status)
            assertTrue("A real background viewport must exist", initial.viewport?.available == true)
            observations.put("initialViewport", JSONObject(initial.viewport!!.values))
            assertEquals(original.selectedTabId, main { app.store.state.selectedTabId })
            assertNull(main { app.store.state.findTab(ownedId)!!.contextId })

            // Only trusted instrumentation installs this deterministic long document in its own
            // demo tab. The application never exposes script execution through the bridge.
            main {
                app.store.state.findTab(ownedId)!!.engineState.engineSession!!.loadUrl("""
                    javascript:(()=>{
                      document.documentElement.style.cssText='margin:0;scroll-behavior:auto';
                      document.body.style.cssText='margin:0;padding:0';
                      document.body.innerHTML='<a href="/top">Viewport smoke top</a><div id="spacer"></div><a href="/bottom">Viewport smoke bottom</a>';
                      document.getElementById('spacer').style.height=(window.innerHeight+500)+'px';
                      window.scrollTo(0,0);
                    })();void 0
                """.trimIndent(), flags = LoadUrlFlags.select(LoadUrlFlags.ALLOW_JAVASCRIPT_URL))
            }
            val top = awaitSnapshot { it.status == "OK" && it.targets.any { target -> target.label == "Viewport smoke top" } }
            assertEquals("available", top.targetState)
            assertTrue(top.targets.any { it.label == "Viewport smoke top" })
            observations.put("topViewport", JSONObject(top.viewport!!.values))
            fun scroll(delta: Int): PageScrollResult = main { app.ecosystemPageRead.scroll(owner, granted, delta, app.store) }
            val moved = scroll(1000)
            assertEquals("OK", moved.status)
            assertEquals("moved", moved.report?.state)
            assertTrue(moved.report!!.values.getValue("afterY") > moved.report.values.getValue("beforeY"))
            observations.put("moved", JSONObject(moved.report.values).put("scrollState", moved.report.state))
            // A single viewport can exceed 1000 CSS px. Move to the known short fixture's end.
            val remaining = moved.report.values.getValue("maxY") - moved.report.values.getValue("afterY")
            if (remaining > 0.5) assertEquals("moved", scroll(1000).report?.state)
            val boundary = scroll(1000)
            assertEquals("OK", boundary.status)
            assertEquals("at_boundary", boundary.report?.state)
            observations.put("boundary", JSONObject(boundary.report!!.values).put("scrollState", boundary.report.state))
            val bottom = snapshot()
            assertTrue(bottom.targets.any { it.label == "Viewport smoke bottom" })
            assertEquals(original.selectedTabId, main { app.store.state.selectedTabId })
            assertEquals("PERMISSION", main { app.ecosystemPageRead.snapshot(owner + 1, granted, app.store).status })
            assertTrue(main { app.ecosystemPageRead.takeOver(ownedId) })
            assertNull(main { app.ecosystemPageRead.taskTab.value })
            assertNotNull(main { app.store.state.findTab(ownedId) })
            assertEquals("PERMISSION", snapshot().status)
            assertEquals("user_took_over", main {
                app.ecosystemPageRead.readAutomation(owner, granted, JSONObject(), app.store).getString("code")
            })
            assertEquals("not_authorized", main {
                app.ecosystemPageRead.readAutomation(owner + 1, granted, JSONObject(), app.store).getString("code")
            })
            // Rebind the exact same Gecko session after the task display was released.
            main {
                val view = app.engine.createView(instrumentation.targetContext)
                view.render(app.store.state.findTab(ownedId)!!.engineState.engineSession!!)
                view.release()
            }
            observations.put("takeoverReleasedDisplay", true).put("crossUidRejected", true)
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            main {
                token?.let { app.ecosystemPageRead.revoke(owner, it) }
                taskId?.let { id ->
                    // This ID was created by this test, never inferred from a user title.
                    if (app.store.state.findTab(id) != null) app.store.dispatch(TabListAction.RemoveTabAction(id))
                }
            }
            Thread.sleep(150)
            val after = main { app.store.state }
            observations.put("originalTabsPreserved", after.tabs.map { it.id } == original.tabs.map { it.id })
                .put("originalSelectionPreserved", after.selectedTabId == original.selectedTabId)
                .put("success", failure == null)
            failure?.let { observations.put("failure", it.toString()) }
            instrumentation.sendStatus(0, Bundle().apply { putString("taskViewportReport", observations.toString()) })
            assertEquals(original.tabs.map { it.id }, after.tabs.map { it.id })
            assertEquals(original.selectedTabId, after.selectedTabId)
        }
    }
}

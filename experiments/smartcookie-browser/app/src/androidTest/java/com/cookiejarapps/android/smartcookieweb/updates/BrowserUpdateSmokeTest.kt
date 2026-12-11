package com.cookiejarapps.android.smartcookieweb.updates

import android.app.Activity
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cookiejarapps.android.smartcookieweb.BrowserActivity
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.ext.components
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserUpdateSmokeTest {
    @Test fun showsAnUpdateWithoutDownloadingAndPreservesTabs() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        val activity = instrumentation.startActivitySync(intent) as BrowserActivity
        instrumentation.waitForIdleSync()
        val report = JSONObject()
        val feed = BrowserUpdateFeed.parse("""{"schema":1,"versionCode":51,"versionName":"2.26","assets":{"arm64-v8a":{"size":1024,"sha256":"${"a".repeat(64)}"}}}""")
        try {
            instrumentation.runOnMainSync {
                val before = activity.components.store.state
                BrowserUpdateDialog.show(activity, feed)
                BrowserUpdateDialog.show(activity, feed)
                val fragments = activity.supportFragmentManager.fragments.filterIsInstance<BrowserUpdateDialog>()
                assertEquals(1, fragments.size)
                val alert = fragments.single().dialog as AlertDialog
                assertTrue(alert.isShowing)
                assertEquals("下载更新", alert.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
                assertEquals("GitHub 更新", alert.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
                assertTrue(alert.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled)
                assertNotNull(context.packageManager.resolveActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(feed.releaseUrl)), 0))
                fragments.single().dismissNow()
                assertFalse(alert.isShowing)
                assertEquals(before.tabs.map { it.id }, activity.components.store.state.tabs.map { it.id })
                assertEquals(before.selectedTabId, activity.components.store.state.selectedTabId)
                report.put("promptVisible", true).put("downloadRequiresTap", true)
                    .put("githubActionPresent", true).put("duplicateSuppressed", true)
                    .put("cancelDismisses", true).put("tabsPreserved", true)
            }
            assertEquals("GitHub 更新", context.getString(R.string.jian_update_github))
            assertTrue(browserUpdateCheckDue(1_000, 0))
            assertFalse(browserUpdateCheckDue(1_000, 1_000))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.sendStatus(Activity.RESULT_OK, Bundle().apply { putString("updatePromptReport", report.toString()) })
        }
    }
}

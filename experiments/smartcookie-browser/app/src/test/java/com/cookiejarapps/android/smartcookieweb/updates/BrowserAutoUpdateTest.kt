package com.cookiejarapps.android.smartcookieweb.updates

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserAutoUpdateTest {
    private val now = TimeUnit.DAYS.toMillis(100)

    @Test fun firstLaunchCanCheck() {
        assertTrue(browserUpdateCheckDue(now, 0))
    }

    @Test fun repeatedResumesAndRestartsWaitOneDay() {
        assertFalse(browserUpdateCheckDue(now, now))
        assertFalse(browserUpdateCheckDue(now, now - TimeUnit.HOURS.toMillis(23)))
    }

    @Test fun aDayLaterCanCheckAgain() {
        assertTrue(browserUpdateCheckDue(now, now - TimeUnit.DAYS.toMillis(1)))
    }

    @Test fun aResetClockDoesNotDisableFutureChecks() {
        assertTrue(browserUpdateCheckDue(now, now + TimeUnit.HOURS.toMillis(1)))
    }
}

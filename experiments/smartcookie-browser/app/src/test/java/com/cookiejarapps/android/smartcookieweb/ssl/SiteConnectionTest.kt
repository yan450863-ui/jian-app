// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.ssl

import org.junit.Assert.assertEquals
import org.junit.Test

class SiteConnectionTest {
    @Test fun neverReusesPositiveTlsStateForHttpOrAnotherHost() {
        assertEquals(SiteConnection.Status.UNENCRYPTED,
            SiteConnection.forPage("http://example.test", "example.test", true, false).status)
        assertEquals(SiteConnection.Status.UNKNOWN,
            SiteConnection.forPage("https://example.test", "old.example.test", true, false).status)
        assertEquals(SiteConnection.Status.UNKNOWN,
            SiteConnection.forPage("https://example.test", "example.test", true, true).status)
    }

    @Test fun distinguishesEngineVerdictsFromMissingEvidence() {
        assertEquals(SiteConnection.Status.VERIFIED,
            SiteConnection.forPage("https://example.test", "EXAMPLE.test.", true, false).status)
        assertEquals(SiteConnection.Status.UNVERIFIED,
            SiteConnection.forPage("https://example.test", "example.test", false, false).status)
        assertEquals(SiteConnection.Status.UNKNOWN,
            SiteConnection.forPage("https://example.test", "", null, false).status)
        assertEquals(SiteConnection.Status.NOT_APPLICABLE,
            SiteConnection.forPage("about:blank", "example.test", true, false).status)
    }
}

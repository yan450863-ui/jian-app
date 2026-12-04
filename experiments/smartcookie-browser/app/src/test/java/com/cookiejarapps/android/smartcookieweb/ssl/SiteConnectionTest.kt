// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.ssl

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mozilla.components.browser.state.state.createTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun siteDataUsesOnlyTheWebHostAndRejectsLocalOrCredentialBearingUrls() {
        assertEquals("sub.example.test", siteDataHost("https://Sub.Example.Test.:8443/path?refresh=true"))
        listOf("about:home", "http://localhost", "http://127.0.0.1", "http://[::1]", "https://user@other.test/")
            .forEach { assertNull(siteDataHost(it)) }
    }

    @Test fun siteListDeduplicatesDomainsWithoutResolvingPrivateOrIsolatedTabs() = runBlocking {
        val pages = listOf(
            createTab("https://shop.example.test/account"),
            createTab("http://news.example.test/"),
            createTab("https://shop.example.test/other"),
            createTab("https://another.test/out"),
            createTab("https://private.test/", private = true),
            createTab("https://isolated.test/", contextId = "isolated"),
            createTab("about:homepage"),
        )
        val resolved = mutableListOf<String>()
        val sites = siteDataDomains(pages) { host ->
            resolved.add(host)
            if (host.endsWith(".example.test")) "example.test" else host
        }
        assertEquals(listOf("shop.example.test", "news.example.test", "another.test"), resolved)
        assertEquals(listOf("another.test", "example.test"), sites)
    }

    @Test fun acceptsBareSiteAndFullWebUrlForManualCleanup() {
        assertEquals("accounts.example.test", siteDataInputHost(" Accounts.Example.Test. "))
        assertEquals("accounts.example.test", siteDataInputHost("HTTPS://accounts.example.test:8443/login?step=2#here"))
        assertEquals("blog.example.test", siteDataInputHost("http://blog.example.test/"))
    }

    @Test fun refusesAmbiguousOrNonWebCleanupInputs() {
        listOf("", "*.example.test", "example.test/path", "example.test:8443", "ftp://example.test/",
            "https://example.test@other.test/", "https://example.test:99999", "https://example.test:",
            "https://127.0.0.1", "http://localhost", "https://-example.test/", "https://example.test/${"a".repeat(4096)}")
            .forEach { input -> assertNull(input.take(64), siteDataInputHost(input)) }
    }

    @Test fun timeoutDoesNotConfirmThatCleanupCompleted() = runBlocking {
        assertNull(siteControlResult { withTimeout(0) { Unit } })
        assertEquals(Unit, siteControlResult { Unit })
    }
}

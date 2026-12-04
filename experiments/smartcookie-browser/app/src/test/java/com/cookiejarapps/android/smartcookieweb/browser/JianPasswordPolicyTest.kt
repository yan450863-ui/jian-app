package com.cookiejarapps.android.smartcookieweb.browser

import mozilla.components.concept.storage.LoginEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JianPasswordPolicyTest {
    private val site = "https://example.test"
    private val login = LoginEntry(origin = site, formActionOrigin = site, username = "user", password = "sample")

    @Test fun normalizesOnlyDefaultHttpsPortsAndIgnoresPagePaths() {
        assertEquals(site, passwordOrigin("HTTPS://Example.Test:443/account?step=2"))
        assertEquals("$site:8443", passwordOrigin("$site:8443/login"))
        assertEquals("https://[::1]:8443", passwordOrigin("https://[::1]:8443/login"))
    }

    @Test fun rejectsUnencryptedOrMalformedOrigins() {
        listOf("http://example.test", "about:blank", "https://example.test@other.test", "$site:0", "$site:65536")
            .forEach { assertNull(passwordOrigin(it)) }
    }

    @Test fun requiresBothTheLoginAndItsFormActionToMatchTheSecureTopLevelOrigin() {
        assertTrue(maySavePasswordForSite(site, login.copy(formActionOrigin = "$site:443/submit")))
        assertFalse(maySavePasswordForSite(site, login.copy(origin = "https://login.example.test")))
        assertFalse(maySavePasswordForSite(site, login.copy(formActionOrigin = "https://other.test")))
        assertFalse(maySavePasswordForSite(site, login.copy(formActionOrigin = "$site:8443")))
        assertFalse(maySavePasswordForSite(site, login.copy(formActionOrigin = null)))
        assertFalse(maySavePasswordForSite(site, login.copy(httpRealm = "realm")))
        assertFalse(maySavePasswordForSite(site, login.copy(password = "")))
    }
}

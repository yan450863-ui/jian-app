package com.cookiejarapps.android.smartcookieweb.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomepageAddressTest {
    @Test fun normalizesWebsites() {
        assertEquals("https://example.com/a?q=x#p", websiteAddress(" example.com/a?q=x#p "))
        assertEquals("http://localhost:8080/", websiteAddress("http://localhost:8080"))
        assertEquals("https://xn--fsqu00a.xn--0zwm56d/", websiteAddress("例子.测试"))
    }
    @Test fun rejectsInvalidSettings() {
        for (text in listOf("", "not a url", "https://", "ftp://example.com", "https://a@b.com", "x.com:65536", "javascript:alert(1)")) {
            assertNull(text, websiteAddress(text))
        }
    }
    @Test fun invalidStoredChoiceFallsBackToBuiltInPage() {
        assertEquals("about:homepage", newTabAddress(2, ""))
        assertEquals("about:homepage", newTabAddress(99, "example.com"))
        assertEquals("about:blank", newTabAddress(1, "example.com"))
        assertEquals("https://example.com/", newTabAddress(2, "example.com"))
    }
}

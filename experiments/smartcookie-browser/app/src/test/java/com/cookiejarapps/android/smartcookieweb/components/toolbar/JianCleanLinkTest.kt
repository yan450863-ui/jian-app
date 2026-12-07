package com.cookiejarapps.android.smartcookieweb.components.toolbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JianCleanLinkTest {
    @Test fun preservesRawPathDuplicateParametersAndFragment() {
        assertEquals(
            "https://example.test:8443/a%2fb?q=red+blue&q=green%20blue#part%2F2",
            JianCleanLink.withoutTracking(
                "https://example.test:8443/a%2fb?q=red+blue&utm_source=news&q=green%20blue&fbclid=abc#part%2F2",
            ),
        )
    }

    @Test fun removesRepeatedAndEncodedTrackingNames() {
        assertEquals("https://example.test/?q=1",
            JianCleanLink.withoutTracking("https://example.test/?UTM_SOURCE=one&%75tm_source=two&q=1&gclid"))
    }

    @Test fun removesAnEmptyQueryAfterStrippingItsLastParameter() {
        assertEquals("https://example.test/article#part?one",
            JianCleanLink.withoutTracking("https://example.test/article?utm_id=1#part?one"))
    }

    @Test fun leavesAppParametersAndEmbeddedUrlsUntouched() {
        val query = "ref=abc&utm_custom=mode&next=https%3A%2F%2Fother.test%2F%3Futm_source%3Dkeep"
        assertNull(JianCleanLink.withoutTracking("https://example.test/?$query#/?utm_source=route"))
        assertEquals("https://example.test/?$query",
            JianCleanLink.withoutTracking("https://example.test/?$query&utm_medium=email"))
    }

    @Test fun skipsSignedAndTokenizedUrlsEvenWithTrackingParameters() {
        for (key in listOf("X-Amz-Signature", "x-goog-signature", "si%67", "access_token", "Key-Pair-Id")) {
            assertNull(JianCleanLink.withoutTracking("https://example.test/?utm_source=mail&$key=opaque"))
        }
    }

    @Test fun skipsAmbiguousLegacyQuerySeparators() {
        assertNull(JianCleanLink.withoutTracking("https://example.test/?utm_source=news;item=42"))
        assertEquals("https://example.test/?q=a%3Bb",
            JianCleanLink.withoutTracking("https://example.test/?q=a%3Bb&utm_source=news"))
    }

    @Test fun skipsUnsupportedOrMalformedAddresses() {
        for (url in listOf("about:reader?utm_source=a", "https://?utm_source=a", "https://example.test/?utm_source=%",
            "https://name@example.test/?utm_source=a", "https://example.test/#?utm_source=route")) {
            assertNull(JianCleanLink.withoutTracking(url))
        }
    }
}

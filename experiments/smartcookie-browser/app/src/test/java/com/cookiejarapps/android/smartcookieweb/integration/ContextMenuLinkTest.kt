package com.cookiejarapps.android.smartcookieweb.integration

import mozilla.components.concept.engine.HitResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContextMenuLinkTest {
    @Test fun linkedImageOpensItsLinkRatherThanTheImage() {
        val address = "https://example.com/a%20b?from=image#part"
        val hit = HitResult.IMAGE_SRC("https://example.com/picture.webp", address)

        assertEquals(address, hit.webLinkForNewTab())
    }

    @Test fun preservesTheFullHttpAddress() {
        val address = "http://example.com:8080/path?next=%2F#part"

        assertEquals(address, HitResult.UNKNOWN(address).webLinkForNewTab())
    }

    @Test fun rejectsImagesWithoutLinksAndAddressesOutsideHttp() {
        assertNull(HitResult.IMAGE("https://example.com/image.webp", null).webLinkForNewTab())
        for (address in listOf("mailto:user@example.com", "about:blank", "//example.com/", "https:///missing", "https://example com/")) {
            assertNull(HitResult.UNKNOWN(address).webLinkForNewTab())
        }
    }
}

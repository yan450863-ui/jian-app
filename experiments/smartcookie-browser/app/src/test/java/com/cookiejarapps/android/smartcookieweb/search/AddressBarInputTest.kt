package com.cookiejarapps.android.smartcookieweb.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressBarInputTest {
    @Test fun keepsAddressPathQueryAndFragmentAfterTrimmingPaste() {
        val address = "https://example.com/page?view=full#section"
        assertEquals(AddressBarInput(address, true), AddressBarInput.from(" \t$address\n"))
        assertEquals(AddressBarInput("example.com", true), AddressBarInput.from(" example.com "))
    }

    @Test fun keepsKeywordAsSearchAndIgnoresBlankInput() {
        val keyword = "\u7B80\u6D4F\u89C8\u5668 \u4E66\u7B7E"
        assertEquals(AddressBarInput(keyword, false), AddressBarInput.from(" $keyword "))
        assertNull(AddressBarInput.from(" \r\n\t "))
    }

    @Test fun resolvesExistingMozillaShortcutAsAnAddress() {
        assertEquals(AddressBarInput("https://mozilla.org", true), AddressBarInput.from(" moz://a "))
    }

    @Test fun addsTheDefaultSchemeToWebHostsWithAnExplicitPort() {
        val addresses = listOf(
            "router.example:8080/admin?view=full#detail",
            "192.168.0.1:8000/settings",
            "localhost:3000",
            "[::1]:8080/a",
        )
        addresses.forEach { address ->
            assertEquals(AddressBarInput("http://$address", true), AddressBarInput.from(" $address "))
        }
    }

    @Test fun doesNotRewriteExistingSchemesOrAmbiguousAuthorities() {
        val inputs = listOf(
            "https://router.example:8443/admin",
            "tel:12345",
            "router.example:65536/admin",
            "router.example:8080@other.example/admin",
        )
        inputs.forEach { input -> assertEquals(input, AddressBarInput.from(input)?.text) }
    }
}

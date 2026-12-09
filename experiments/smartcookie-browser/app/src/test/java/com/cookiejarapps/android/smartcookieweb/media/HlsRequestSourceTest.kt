// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.media

import org.junit.Assert.*
import org.junit.Test

class HlsRequestSourceTest {
    @Test fun carriesTheActualSourceIncludingItsQueryToManifestAndSegmentRequests() {
        assertEquals(mapOf("Referer" to "https://example.test/watch?ticket=a%2Fb&part=1"),
            hlsRequestHeaders("https://example.test/watch?ticket=a%2Fb&part=1#video"))
    }

    @Test fun absentOrUnsafeSourcesDoNotCreateHeadersOrCredentials() {
        listOf(null, "", "https://user:secret@example.test/", "file:///secret", "https://example.test/\r\nCookie: secret")
            .forEach { assertTrue(hlsRequestHeaders(it).isEmpty()) }
    }
}

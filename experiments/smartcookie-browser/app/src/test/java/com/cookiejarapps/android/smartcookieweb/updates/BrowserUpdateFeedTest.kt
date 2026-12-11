package com.cookiejarapps.android.smartcookieweb.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class BrowserUpdateFeedTest {
    private val hash = "A".repeat(64)
    private val asset = """{"size":146838925,"sha256":"$hash","url":"https://example.org/wrong.apk"}"""
    private val manifest = """{"schema":1,"versionCode":43,"versionName":"2.18","assets":{"arm64-v8a":$asset,"x86_64":$asset}}"""

    @Test fun usesDeviceAbiOrderAndDerivesTrustedReleaseAddress() {
        val feed = BrowserUpdateFeed.parse(manifest)
        assertEquals(43L, feed.versionCode)
        assertEquals(146838925L, feed.assetFor(listOf("x86_64"))?.size)
        assertEquals(hash.lowercase(), feed.assetFor(listOf("x86_64"))?.sha256)
        assertEquals(
            "https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.18/jian-browser-2.18-x86_64.apk",
            feed.assetFor(listOf("x86_64", "arm64-v8a"))?.url,
        )
        assertNull(feed.assetFor(listOf("armeabi-v7a")))
    }

    @Test fun rejectsUnexpectedSchemaVersionOrChecksum() {
        for (invalid in listOf(
            manifest.replace("\"schema\":1", "\"schema\":2"),
            manifest.replace("\"versionCode\":43", "\"versionCode\":43.5"),
            manifest.replace("2.18", "../2.18"),
            manifest.replace(hash, "bad"),
            manifest.replace("146838925", "1000000000"),
        )) assertThrows(IOException::class.java) { BrowserUpdateFeed.parse(invalid) }
    }

    @Test fun arm64OnlyReleaseDoesNotOfferAnUnsupportedPackage() {
        val feed = BrowserUpdateFeed.parse(manifest.replace(",\"x86_64\":$asset", ""))
        assertNull(feed.assetFor(listOf("x86_64")))
        assertEquals("https://github.com/yan450863-ui/jian-app/releases/download/browser-v2.18/jian-browser-2.18-arm64.apk",
            feed.assetFor(listOf("arm64-v8a"))?.url)
    }

    @Test fun releasePageAlwaysBelongsToTheBrowserVersion() {
        val feed = BrowserUpdateFeed.parse(manifest)
        assertEquals("https://github.com/yan450863-ui/jian-app/releases/tag/browser-v2.18", feed.releaseUrl)
    }
}

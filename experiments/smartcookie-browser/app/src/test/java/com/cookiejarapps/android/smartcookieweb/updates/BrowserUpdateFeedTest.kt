package com.cookiejarapps.android.smartcookieweb.updates

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class BrowserUpdateFeedTest {
    private val hash = "A".repeat(64)
    private val asset = """{"size":146838925,"sha256":"$hash","url":"https://example.org/wrong.apk"}"""
    private val manifest = """{"schema":1,"versionCode":43,"versionName":"2.18","assets":{"arm64-v8a":$asset,"x86_64":$asset}}"""

    @Test fun siteFailureKeepsGithubAndPinsFallbackToTheSelectedAsset() = runBlocking {
        val feed = BrowserUpdateFeed.latest { url ->
            BrowserUpdateFeed.parse(if (url == BrowserUpdateFeed.SITE_FEED) "<html>404</html>" else manifest)
        }
        val apk = requireNotNull(feed.assetFor(listOf("arm64-v8a")))
        val calls = mutableListOf<String>()
        feed.downloadFromSources(apk) { url ->
            calls += url
            if (calls.size == 1) throw IOException("interrupted")
        }
        assertEquals(listOf(apk.url, BrowserUpdateFeed.SITE_APK), calls)
    }

    @Test fun siteWorksAloneAndBadApkRetriesGithub() = runBlocking {
        val feed = BrowserUpdateFeed.latest { url ->
            if (url == BrowserUpdateFeed.URL) throw IOException("offline")
            BrowserUpdateFeed.parse(manifest)
        }
        val apk = requireNotNull(feed.assetFor(listOf("arm64-v8a")))
        val calls = mutableListOf<String>()
        feed.downloadFromSources(apk) { url ->
            calls += url
            if (calls.size == 1) throw BrowserUpdater.InvalidApk()
        }
        assertEquals(listOf(BrowserUpdateFeed.SITE_APK, apk.url), calls)
    }

    @Test fun higherCodeWinsRegardlessOfWhichSourceLags() = runBlocking {
        for (latest in listOf(BrowserUpdateFeed.SITE_FEED, BrowserUpdateFeed.URL)) {
            val feed = BrowserUpdateFeed.latest { url ->
                BrowserUpdateFeed.parse(if (url == latest) manifest.replace("43,", "44,") else manifest)
            }
            assertEquals(44L, feed.versionCode)
        }
    }

    @Test fun conflictingOrUnavailableSourcesDoNotOfferAnUpdate() {
        assertThrows(IOException::class.java) {
            runBlocking { BrowserUpdateFeed.latest { throw IOException("offline") } }
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                BrowserUpdateFeed.latest { url ->
                    BrowserUpdateFeed.parse(if (url == BrowserUpdateFeed.URL) manifest else manifest.replace(hash, "b".repeat(64)))
                }
            }
        }
    }

    @Test fun cancellationDoesNotStartAnotherDownload() {
        var attempts = 0
        val feed = BrowserUpdateFeed.parse(manifest)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                feed.downloadFromSources(requireNotNull(feed.assetFor(listOf("arm64-v8a")))) {
                    attempts++
                    throw CancellationException()
                }
            }
        }
        assertEquals(1, attempts)
    }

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

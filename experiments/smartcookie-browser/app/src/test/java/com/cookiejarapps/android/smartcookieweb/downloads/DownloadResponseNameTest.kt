// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import com.cookiejarapps.android.smartcookieweb.downloads.ac.ext.withResponse
import java.lang.reflect.Proxy
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.support.utils.DownloadFileUtils
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadResponseNameTest {
    private val files = Proxy.newProxyInstance(DownloadFileUtils::class.java.classLoader, arrayOf(DownloadFileUtils::class.java)) {
        _, method, _ -> if (method.name == "guessFileName") "server name.mp4" else error(method.name)
    } as DownloadFileUtils
    private val headers = MutableHeaders("Content-Type" to "video/mp4")

    @Test fun manuallyChosenPercentSequencesAreNeverDecodedAgain() {
        val source = DownloadState("https://example.test/file", fileName = "100%2F ready.mp4", directoryPath = "/downloads")
        assertEquals("100%2F ready.mp4", source.withResponse(headers, files, null).fileName)
    }
    @Test fun missingNamesStillUseTheServerGuess() {
        val source = DownloadState("https://example.test/file", directoryPath = "/downloads")
        assertEquals("server name.mp4", source.withResponse(headers, files, null).fileName)
    }
}

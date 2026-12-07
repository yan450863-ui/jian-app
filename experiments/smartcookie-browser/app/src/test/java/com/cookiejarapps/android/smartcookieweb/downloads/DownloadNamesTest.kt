// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.downloads

import org.junit.Assert.*
import org.junit.Test

class DownloadNamesTest {
    @Test fun serverNameWinsAndKeepsItsCaseAndUnicode() {
        assertEquals("演示 Film.MP4", DownloadNames.suggestion("https://cdn.test/123", "演示 Film.MP4", "Other", "video/mp4"))
    }
    @Test fun genericAndOpaqueEndpointsUsePageTitleAndRealFormat() {
        assertEquals("旅行_第一集.mp4", DownloadNames.suggestion("https://cdn.test/index?token=secret", null, "旅行/第一集", "video/mp4"))
        assertEquals("Film.webm", DownloadNames.suggestion("https://cdn.test/0123456789abcdef12345678", null, "Film", "video/webm"))
    }
    @Test fun urlDecodingDoesNotChangePlusAndDoesNotExposeQuery() {
        assertEquals("A+B 中文.mp3", DownloadNames.suggestion("https://cdn.test/A+B%20%E4%B8%AD%E6%96%87.mp3?name=secret", null, null, "audio/mpeg"))
    }
    @Test fun hlsAlwaysUsesPlaylistExtensionRatherThanPretendingToRemux() {
        assertEquals("Film.m3u8", DownloadNames.suggestion("https://cdn.test/index", "Film.mp4", "Page", "text/plain", hls = true))
    }
    @Test fun editingABasenameKeepsTheExtensionAndLiteralPercentSequences() {
        assertEquals("新名字.mp4", DownloadNames.edited("新名字", "old.mp4"))
        assertEquals("100%2F Ready.mp4", DownloadNames.edited("100%2F Ready.mp4", "old.mp4"))
    }
    @Test fun unsafeNamesAndOversizeUtf8InputAreRejected() {
        for (name in listOf("", "..", "a/b", "a\\b", "a\u0000b", "a\u202Eb", "a?b", "file.", "中".repeat(81))) assertNull(DownloadNames.valid(name))
        assertNotNull(DownloadNames.valid("中".repeat(80)))
    }
    @Test fun generatedLongNamesKeepTheFormatAndSurrogatePairs() {
        val name = DownloadNames.suggestion("https://cdn.test/index", null, "😀".repeat(100), "video/mp4")
        assertTrue(name.endsWith(".mp4"))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 240)
        assertFalse(name.contains('\uFFFD'))
    }
}

package com.cookiejarapps.android.smartcookieweb.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsDoubleTapSeekTest {
    @Test fun bothTapsInOneHalfChooseThatDirection() {
        assertEquals(false, hlsDoubleTapForward(200, 34f, 38f, 40f))
        assertEquals(true, hlsDoubleTapForward(200, 150f, 146f, 145f))
    }

    @Test fun crossingTheMidlineWhileTappingDoesNotSeek() {
        assertNull(hlsDoubleTapForward(200, 99f, 101f, 102f))
        assertNull(hlsDoubleTapForward(200, 102f, 101f, 98f))
    }

    @Test fun tapsOutsideTheVideoDoNotSeek() {
        assertNull(hlsDoubleTapForward(200, 185f, 192f, 200f))
        assertNull(hlsDoubleTapForward(200, -1f, 2f, 3f))
        assertNull(hlsDoubleTapForward(200, Float.NaN, 4f, 5f))
        assertNull(hlsDoubleTapForward(0, 0f, 0f, 0f))
    }
}

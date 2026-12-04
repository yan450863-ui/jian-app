package com.cookiejarapps.android.smartcookieweb.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsPipAspectTest {
    @Test fun fitsPortraitLandscapeAndNonSquarePixels() {
        assertEquals(563, hlsPipAspectNumerator(requireNotNull(hlsDisplayAspect(1080, 1920, 1f))))
        assertEquals(1778, hlsPipAspectNumerator(requireNotNull(hlsDisplayAspect(1920, 1080, 1f))))
        assertEquals(1500, hlsPipAspectNumerator(requireNotNull(hlsDisplayAspect(720, 480, 1f))))
        assertEquals(1875, hlsPipAspectNumerator(requireNotNull(hlsDisplayAspect(720, 480, 1.25f))))
    }

    @Test fun keepsRequestedWindowWithinAndroidLimits() {
        assertEquals(419, hlsPipAspectNumerator(0.1))
        assertEquals(419, hlsPipAspectNumerator(1.0 / 2.39))
        assertEquals(2390, hlsPipAspectNumerator(2.39))
        assertEquals(2390, hlsPipAspectNumerator(10.0))
    }

    @Test fun rejectsMissingOrInvalidVideoDimensions() {
        assertNull(hlsDisplayAspect(0, 1080, 1f))
        assertNull(hlsDisplayAspect(1920, 0, 1f))
        assertNull(hlsDisplayAspect(1920, 1080, Float.NaN))
        assertNull(hlsDisplayAspect(1920, 1080, Float.POSITIVE_INFINITY))
        assertNull(hlsDisplayAspect(1920, 1080, -1f))
    }
}

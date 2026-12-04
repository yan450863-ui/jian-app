package com.cookiejarapps.android.smartcookieweb.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflineReadingPositionTest {
    @Test fun restoresTheSameProportionAfterAViewportChange() {
        val position = requireNotNull(offlineReadingPosition(750, 3000))
        assertEquals(1500, offlineReadingOffset(position, 6000))
    }

    @Test fun aDocumentThatCannotScrollDoesNotReplaceThePreviousPosition() {
        assertNull(offlineReadingPosition(0, 0))
        assertNull(offlineReadingPosition(0, -200))
    }

    @Test fun overscrollAndInvalidSavedValuesStayWithinTheDocument() {
        assertEquals(0, offlineReadingPosition(-20, 800))
        assertEquals(10_000, offlineReadingPosition(900, 800))
        assertEquals(800, offlineReadingOffset(Int.MAX_VALUE, 800))
        assertEquals(0, offlineReadingOffset(-10, 800))
    }

    @Test fun listProgressStaysHiddenNearTheStartAndReaches100OnlyAtTheEnd() {
        assertNull(offlineReadingPercent(-1))
        assertNull(offlineReadingPercent(99))
        assertEquals(1, offlineReadingPercent(100))
        assertEquals(42, offlineReadingPercent(4250))
        assertEquals(99, offlineReadingPercent(9999))
        assertEquals(100, offlineReadingPercent(10_000))
    }
}

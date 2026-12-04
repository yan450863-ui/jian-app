package com.cookiejarapps.android.smartcookieweb.components.toolbar

import org.junit.Assert.assertEquals
import org.junit.Test

class JianToolPanelHeightTest {
    @Test fun prefersAFullTouchTargetOverTheSoftHeightCap() {
        assertEquals(48, singleColumnMenuHeight(48, 15, 36, 80))
    }

    @Test fun leavesPartOfTheNextItemVisibleWhenThereIsRoom() {
        assertEquals(66, singleColumnMenuHeight(48, 15, 66, 110))
    }

    @Test fun doesNotExceedEitherTheActualWindowOrTheContent() {
        assertEquals(40, singleColumnMenuHeight(48, 15, 36, 40))
        assertEquals(48, singleColumnMenuHeight(48, 1, 110, 120))
    }

    @Test fun compactGridAddsASecondRowOnlyAfterReservingTheFooter() {
        assertEquals(1, compactMenuRows(rowHeight = 48, fixedHeight = 49, preferredHeight = 144))
        assertEquals(2, compactMenuRows(rowHeight = 48, fixedHeight = 49, preferredHeight = 145))
    }

    @Test fun compactGridKeepsOneFullRowAndAccountsForLargerText() {
        assertEquals(1, compactMenuRows(rowHeight = 48, fixedHeight = 49, preferredHeight = 70))
        assertEquals(1, compactMenuRows(rowHeight = 56, fixedHeight = 49, preferredHeight = 154))
        assertEquals(2, compactMenuRows(rowHeight = 56, fixedHeight = 49, preferredHeight = 240))
    }
}

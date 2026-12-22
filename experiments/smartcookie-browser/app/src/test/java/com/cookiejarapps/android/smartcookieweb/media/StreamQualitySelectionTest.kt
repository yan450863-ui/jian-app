package com.cookiejarapps.android.smartcookieweb.media

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamQualitySelectionTest {
    @Test fun automaticModeSelectsTheAutomaticOption() {
        assertEquals(0, qualitySelectionIndex(null, listOf(1080, 720, 480)))
    }

    @Test fun manualModeSelectsItsExactResolution() {
        assertEquals(2, qualitySelectionIndex(720, listOf(1080, 720, 480)))
    }

    @Test fun unavailableResolutionFallsBackToAutomatic() {
        assertEquals(0, qualitySelectionIndex(900, listOf(1080, 720, 480)))
    }

    @Test fun explicitPreferenceChoosesTheHighestAvailableTrackAtOrBelowIt() {
        assertEquals(720, listOf(1080, 720, 480).resolveQuality(900))
    }

    @Test fun maximumPreferenceChoosesTheHighestAvailableTrack() {
        assertEquals(1080, listOf(1080, 720, 480).resolveQuality(-1))
    }
}

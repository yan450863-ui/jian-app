package com.cookiejarapps.android.smartcookieweb.media

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test

class HlsPlaybackFailureTest {
    @Test fun onlyExpiredLivePositionsUseLiveRecovery() {
        assertEquals(HlsPlaybackFailure.LiveWindow, hlsPlaybackFailure(PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW))
        assertEquals(HlsPlaybackFailure.Other, hlsPlaybackFailure(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE))
    }

    @Test fun networkAndSourceFailuresAreSeparated() {
        assertEquals(HlsPlaybackFailure.Network, hlsPlaybackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(HlsPlaybackFailure.Network, hlsPlaybackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        assertEquals(HlsPlaybackFailure.Source, hlsPlaybackFailure(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertEquals(HlsPlaybackFailure.Source, hlsPlaybackFailure(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED))
    }

    @Test fun malformedOrUnsupportedStreamsGetAFormatFailure() {
        assertEquals(HlsPlaybackFailure.Format, hlsPlaybackFailure(PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED))
        assertEquals(HlsPlaybackFailure.Format, hlsPlaybackFailure(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(HlsPlaybackFailure.Other, hlsPlaybackFailure(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
    }
}

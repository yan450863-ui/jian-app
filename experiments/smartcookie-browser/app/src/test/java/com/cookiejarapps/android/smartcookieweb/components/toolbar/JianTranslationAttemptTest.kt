package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.concept.engine.translate.TranslationEngineState
import mozilla.components.concept.engine.translate.TranslationError
import mozilla.components.concept.engine.translate.TranslationPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JianTranslationAttemptTest {
    private val pair = TranslationPair("en", "zh")

    @Test fun aLateSuccessMustMatchTheRequestedLanguages() {
        val attempt = JianTranslationAttempt(pair, null)
        val busy = TranslationsState(isTranslateProcessing = true)
        assertNull(attempt.observe(busy))
        attempt.markTimedOut()
        assertNull(attempt.observe(busy))

        val otherPair = TranslationEngineState(requestedTranslationPair = TranslationPair("en", "fr"))
        val translated = TranslationsState(isTranslated = true, translationEngineState = otherPair)
        assertNull(attempt.observe(translated))
        val requested = TranslationEngineState(requestedTranslationPair = pair)
        assertEquals(JianTranslationAttempt.Outcome.Success, attempt.observe(translated.copy(translationEngineState = requested)))
    }

    @Test fun onlyDownloadEnabledTranslationCarriesAnApprovalCandidate() {
        assertNull(JianTranslationAttempt(pair, null).approvedDownloadPair)
        assertNull(JianTranslationAttempt(null, null, allowDownload = true).approvedDownloadPair)
        assertEquals(pair, JianTranslationAttempt(pair, null, allowDownload = true).approvedDownloadPair)
    }

    @Test fun unchangedOldErrorIsIgnoredUntilTheEngineHasProcessedTheAttempt() {
        val error = TranslationError.CouldNotTranslateError(IllegalStateException())
        val attempt = JianTranslationAttempt(pair, error)
        val failed = TranslationsState(translationError = error)
        assertNull(attempt.observe(failed))
        assertNull(attempt.observe(failed.copy(isTranslateProcessing = true)))
        attempt.markTimedOut()

        assertEquals(JianTranslationAttempt.Outcome.Failure, attempt.observe(failed))
    }

    @Test fun timedOutRestoreKeepsListeningAndCannotRetryWhileEitherOperationIsBusy() {
        val attempt = JianTranslationAttempt(null, null)
        val idle = TranslationsState(isTranslated = true)
        assertFalse(attempt.canRetry(idle))
        attempt.markTimedOut()
        assertTrue(attempt.canRetry(idle))
        assertFalse(attempt.canRetry(idle.copy(isTranslateProcessing = true)))
        val restoring = idle.copy(isRestoreProcessing = true)
        assertFalse(attempt.canRetry(restoring))
        assertNull(attempt.observe(restoring))
        assertEquals(JianTranslationAttempt.Outcome.Success, attempt.observe(TranslationsState()))
    }
}

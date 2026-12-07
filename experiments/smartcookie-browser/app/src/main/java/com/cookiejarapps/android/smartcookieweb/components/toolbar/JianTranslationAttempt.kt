package com.cookiejarapps.android.smartcookieweb.components.toolbar

import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.concept.engine.translate.TranslationError
import mozilla.components.concept.engine.translate.TranslationPair

internal class JianTranslationAttempt(
    private val pair: TranslationPair?,
    private val initialError: TranslationError?,
    allowDownload: Boolean = false,
) {
    val restoring get() = pair == null
    val approvedDownloadPair = pair.takeIf { allowDownload }
    var timedOut = false
        private set
    private var observed = false

    fun markTimedOut() {
        timedOut = true
    }

    fun canRetry(state: TranslationsState): Boolean =
        timedOut && !state.isTranslateProcessing && !state.isRestoreProcessing

    fun observe(state: TranslationsState): Outcome? {
        val processing = if (restoring) state.isRestoreProcessing else state.isTranslateProcessing
        val error = state.translationError
        if (processing || error != initialError) observed = true
        if (processing) return null

        val reached = if (restoring) !state.isTranslated else
            state.isTranslated && state.translationEngineState?.requestedTranslationPair == pair
        return when {
            error == null && reached -> Outcome.Success
            error != null && observed -> Outcome.Failure
            else -> null
        }
    }

    enum class Outcome { Success, Failure }
}

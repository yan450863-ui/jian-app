package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Context
import android.net.Uri
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.cookiejarapps.android.smartcookieweb.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import mozilla.components.browser.state.action.TranslationsAction
import mozilla.components.browser.state.state.SessionState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.TranslationError
import mozilla.components.concept.engine.translate.TranslationOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.Locale

internal class JianPageTranslation(
    private val anchor: View,
    private val store: BrowserStore,
    private val engine: () -> Engine,
    private val memory: JianTranslationMemory,
    private val currentSession: () -> SessionState?,
) {
    private val context = anchor.context
    private var dialog: AlertDialog? = null
    private var lookup: Job? = null
    private var page: Page? = null
    private var operation: Operation? = null
    private var operationTimeout: Job? = null
    private var feedback: Snackbar? = null
    private var bubble: JianTranslationBubble? = null
    private var autoScope: CoroutineScope? = null
    private var autoPage: Page? = null
    private var pendingDetection: Job? = null
    private var autoAttempted = false
    private val document = JianTranslationDocument()

    val isAutoEnabled: Boolean get() = autoScope != null

    fun onSessionChanged(session: SessionState?) {
        val ready = document.accepts(session?.engineState?.engineSession, session?.content?.url,
            session?.content?.loading == true, session?.translationsState?.translationEngineState)
        val visiblePage = pageFor(session)
        if (page != null && page != visiblePage) {
            clearPage()
        }
        if (operation == null) advanceAuto(session, visiblePage, ready)
        val pending = operation ?: return
        val state = session?.translationsState ?: return
        val processing = if (pending.restore) state.isRestoreProcessing else state.isTranslateProcessing
        val error = state.translationError
        val pair = state.translationEngineState?.requestedTranslationPair
        val pairMatches = pair?.fromLanguage == pending.source && pair?.toLanguage == pending.target
        if (processing || error != pending.initialError) pending.observed = true
        when {
            !processing && error == null && (if (pending.restore) !state.isTranslated else state.isTranslated && pairMatches) -> {
                finishOperation()
                notify(if (pending.restore) R.string.jian_translation_restored else R.string.jian_translation_done)
            }
            error != null && !processing && pending.observed -> {
                finishOperation()
                notify(if (pending.restore) R.string.jian_translation_restore_failed else R.string.jian_translation_failed)
            }
        }
    }

    fun open(scope: CoroutineScope) {
        if (isAutoEnabled) {
            bubble?.reveal()
            if (autoAttempted && operation == null && lookup?.isActive != true && dialog?.isShowing != true) {
                retryCurrent(scope)
            }
            return
        }
        val host = anchor.rootView.findViewById<ViewGroup>(R.id.browserLayout) ?: return
        memory.enabled = true
        autoScope = scope
        bubble = JianTranslationBubble(host, memory, ::close)
        onSessionChanged(currentSession())
    }

    private fun retryCurrent(scope: CoroutineScope) {
        clearPage()
        autoPage = null
        autoScope = scope
        onSessionChanged(currentSession())
    }

    fun chooseSettings(scope: CoroutineScope) {
        val selected = pageFor(currentSession())
        val restore = selected != null && currentSession()?.translationsState?.isTranslated == true
        showTargetPicker(context, engine(), scope, onChanged = {
            if (isAutoEnabled) retryCurrent(scope)
        }, onRestore = if (restore && selected != null) ({
            close()
            page = selected
            submit(scope, selected)
        }) else null)
    }

    fun close() {
        memory.enabled = false
        detach()
    }

    fun detach() {
        autoScope = null
        autoPage = null
        bubble?.close()
        bubble = null
        clearPage()
    }

    private fun clearPage() {
        page = null
        pendingDetection?.cancel()
        pendingDetection = null
        finishOperation()
        lookup?.cancel()
        lookup = null
        dialog?.dismiss()
        dialog = null
        feedback?.dismiss()
        feedback = null
    }

    private fun advanceAuto(session: SessionState?, selected: Page?, ready: Boolean) {
        val scope = autoScope ?: return
        bubble?.show(session is TabSessionState && !session.readerState.active && isWebPage(session.content.url))
        if (autoPage != selected) {
            autoPage = selected
            autoAttempted = false
            if (selected != null && session != null) notifyRecent(selected, session, ready)
            else bubble?.status(R.string.jian_translation_checking)
        }
        if (selected == null || session == null || autoAttempted || operation != null) return
        page = selected
        val state = session.translationsState
        if (state.isTranslateProcessing || state.isRestoreProcessing) return
        val detected = state.translationEngineState?.detectedLanguages?.documentLangTag?.takeIf { ready && it.isNotBlank() }
        if (detected == null) {
            if (pendingDetection == null) pendingDetection = scope.launch {
                delay(8_000)
                if (isCurrent(selected)) notify(R.string.jian_translation_detection_missing)
            }
            return
        }
        pendingDetection?.cancel()
        pendingDetection = null
        autoAttempted = true
        load(scope, selected, R.string.jian_translation_languages_failed) {
            if (awaitResult(engine()::isTranslationsEngineSupported) != true) {
                notify(R.string.jian_translation_unsupported)
                return@load
            }
            val languages = awaitResult(engine()::getSupportedTranslationLanguages)
            if (!isCurrent(selected)) return@load
            val live = currentSession()?.translationsState ?: return@load
            if (live.isTranslateProcessing || live.isRestoreProcessing) {
                autoAttempted = false
                return@load
            }
            val source = findLanguage(languages.fromLanguages.orEmpty(), detected)
            val target = targetLanguage(context, languages.toLanguages.orEmpty())
            when {
                source == null || target == null -> notify(R.string.jian_translation_languages_failed)
                live.isTranslated && live.translationEngineState?.requestedTranslationPair?.toLanguage == target.code ->
                    notify(R.string.jian_translation_done)
                source.code.equals(target.code, true) -> {
                    if (live.isTranslated) submit(scope, selected) else notify(R.string.jian_translation_same_language)
                }
                else -> {
                    val size = awaitResult<Long?> { success, error ->
                        engine().getTranslationsPairDownloadSize(source.code, target.code, success, error)
                    }
                    presentModel(scope, selected, source, target, size)
                }
            }
        }
    }

    private fun notifyRecent(selected: Page, session: SessionState, ready: Boolean) {
        val status = if (selected.privateMode) null else memory.status(selected.tabId, selected.url, selected.target)
        val translated = ready && session.translationsState.isTranslated
        if (status == R.string.jian_translation_done && !translated) {
            bubble?.status(R.string.jian_translation_checking)
            return
        }
        bubble?.status(status ?: R.string.jian_translation_checking)
    }

    private fun presentModel(scope: CoroutineScope, page: Page, source: Language, target: Language, size: Long?) {
        if (!isCurrent(page)) return
        when {
                size == null || size < 0 -> notify(R.string.jian_translation_size_failed)
                size == 0L -> submit(scope, page, source.code, target.code)
                else -> {
                    bubble?.status(R.string.jian_translation_model)
                    show(page, MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.jian_translation_model)
                    .setMessage(context.getString(R.string.jian_translation_model_size, Formatter.formatFileSize(context, size)))
                    .setPositiveButton(R.string.jian_translation_download) { _, _ ->
                        submit(scope, page, source.code, target.code, allowDownload = true)
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> notify(R.string.jian_translation_model_skipped) }
                    .setOnCancelListener { if (isCurrent(page)) notify(R.string.jian_translation_model_skipped) })
                }
        }
    }

    private fun submit(scope: CoroutineScope, page: Page, source: String? = null, target: String? = null,
        allowDownload: Boolean = false) {
        if (!isCurrent(page)) return
        val state = currentSession()?.translationsState ?: return
        if (operation != null || state.isTranslateProcessing || state.isRestoreProcessing) return
        val action = if (source != null && target != null) {
            TranslationsAction.TranslateAction(page.tabId, source, target, TranslationOptions(allowDownload))
        } else {
            TranslationsAction.TranslateRestoreAction(page.tabId)
        }
        operation = Operation(page, source, target, state.translationError, action is TranslationsAction.TranslateRestoreAction)
        store.dispatch(action)
        notify(R.string.jian_translation_busy)
        operationTimeout = scope.launch {
            delay(120_000)
            if (operation != null && isCurrent(page)) {
                operation = null
                notify(R.string.jian_translation_timeout)
            }
            operationTimeout = null
        }
    }

    private fun finishOperation() {
        operation = null
        operationTimeout?.cancel()
        operationTimeout = null
    }

    private fun load(scope: CoroutineScope, selected: Page, failure: Int, block: suspend () -> Unit) {
        if (!isCurrent(selected)) return
        lookup?.cancel()
        lookup = scope.launch {
            try {
                withTimeout(20_000) { block() }
            } catch (_: TimeoutCancellationException) {
                if (isCurrent(selected)) notify(failure)
            } catch (_: TranslationLookupFailure) {
                if (isCurrent(selected)) notify(failure)
            }
        }
    }

    private suspend fun <T> awaitResult(request: ((T) -> Unit, (Throwable) -> Unit) -> Unit): T =
        suspendCancellableCoroutine { continuation ->
            request({ if (continuation.isActive) continuation.resume(it) }, {
                if (continuation.isActive) continuation.resumeWithException(TranslationLookupFailure())
            })
        }

    private fun show(selected: Page, builder: MaterialAlertDialogBuilder) {
        if (!isCurrent(selected)) return
        feedback?.dismiss()
        dialog?.dismiss()
        dialog = builder.show().also { next ->
            next.setOnDismissListener { if (dialog === next) dialog = null }
        }
    }

    private fun notify(resource: Int) {
        if (!anchor.isAttachedToWindow || page != null && page != pageFor(currentSession())) return
        val selected = page
        if (bubble != null && selected != null) {
            bubble?.status(resource)
            if (!selected.privateMode && resource in stableStatuses) {
                memory.remember(selected.tabId, selected.url, selected.target, resource)
            }
            if (resource in setOf(R.string.jian_translation_checking, R.string.jian_translation_busy,
                    R.string.jian_translation_done, R.string.jian_translation_model_skipped)) return
        }
        feedback?.dismiss()
        feedback = Snackbar.make(anchor, resource, Snackbar.LENGTH_LONG).apply { show() }
    }

    private fun isCurrent(selected: Page) = anchor.isAttachedToWindow && page == selected && selected == pageFor(currentSession())

    private fun pageFor(session: SessionState?): Page? {
        val tab = session as? TabSessionState ?: return null
        if (tab.content.loading || tab.readerState.active || !isWebPage(tab.content.url)) return null
        val engineSession = tab.engineState.engineSession ?: return null
        return Page(tab.id, tab.content.url, engineSession, tab.content.private, preferredTarget(context))
    }

    private data class Page(val tabId: String, val url: String, val session: EngineSession, val privateMode: Boolean, val target: String)

    private class Operation(val page: Page, val source: String?, val target: String?, val initialError: TranslationError?,
        val restore: Boolean, var observed: Boolean = false)

    private class TranslationLookupFailure : RuntimeException()

    companion object {
        private const val LAST_TARGET = "last_target"
        private val stableStatuses = setOf(R.string.jian_translation_done, R.string.jian_translation_same_language,
            R.string.jian_translation_model_skipped, R.string.jian_translation_restored,
            R.string.jian_translation_failed, R.string.jian_translation_restore_failed)

        fun isWebPage(url: String): Boolean = Uri.parse(url).scheme in listOf("http", "https")

        private fun findLanguage(languages: List<Language>, tag: String): Language? =
            languages.firstOrNull { it.code.equals(tag, true) }
                ?: languages.firstOrNull { it.code.substringBefore('-').equals(tag.substringBefore('-'), true) }

        private fun preferredTarget(context: Context): String =
            context.getSharedPreferences("jian_translation", Context.MODE_PRIVATE).getString(LAST_TARGET, null)
                ?: Locale.getDefault().toLanguageTag()

        private fun targetLanguage(context: Context, languages: List<Language>): Language? {
            val tag = preferredTarget(context)
            return findLanguage(languages, tag) ?: findLanguage(languages, "en") ?: languages.firstOrNull()
        }

        fun showTargetPicker(context: Context, engine: Engine, scope: CoroutineScope,
            onChanged: () -> Unit = {}, onRestore: (() -> Unit)? = null) {
            scope.launch {
                val languages = try {
                    withTimeout(20_000) {
                        suspendCancellableCoroutine { continuation ->
                            engine.getSupportedTranslationLanguages({
                                if (continuation.isActive) continuation.resume(it.toLanguages.orEmpty())
                            }, {
                                if (continuation.isActive) continuation.resume(emptyList<Language>())
                            })
                        }
                    }
                } catch (_: TimeoutCancellationException) { emptyList() }
                if (languages.isEmpty()) {
                    Toast.makeText(context, R.string.jian_translation_languages_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val targets = languages.distinctBy { it.code }
                val current = targetLanguage(context, targets)
                val builder = MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.jian_translation_target)
                    .setSingleChoiceItems(targets.map { it.localizedDisplayName ?: it.code }.toTypedArray(),
                        targets.indexOf(current)) { dialog, index ->
                        context.getSharedPreferences("jian_translation", Context.MODE_PRIVATE).edit()
                            .putString(LAST_TARGET, targets[index].code).apply()
                        dialog.dismiss()
                        onChanged()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                if (onRestore != null) builder.setNeutralButton(R.string.jian_translation_restore) { _, _ -> onRestore() }
                builder.show()
            }
        }
    }
}

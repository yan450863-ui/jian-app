package com.cookiejarapps.android.smartcookieweb.components.toolbar

import android.content.Context
import android.content.DialogInterface
import android.net.Uri
import android.text.format.Formatter
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.cookiejarapps.android.smartcookieweb.R
import com.cookiejarapps.android.smartcookieweb.browser.SwipeGestureLayout
import com.cookiejarapps.android.smartcookieweb.preferences.UserPreferences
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
import mozilla.components.browser.state.state.TranslationsState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.translate.Language
import mozilla.components.concept.engine.translate.TranslationOptions
import mozilla.components.concept.engine.translate.TranslationPair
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
    private val preferences = context.getSharedPreferences("jian_translation", Context.MODE_PRIVATE)
    private val approvals = JianTranslationModelApprovals(
        read = { preferences.getBoolean(it, false) },
        write = { preferences.edit().putBoolean(it, true).apply() },
    )
    private var dialog: AlertDialog? = null
    private var targetPicker: AlertDialog? = null
    private var lookup: Job? = null
    private var page: Page? = null
    private var operation: JianTranslationAttempt? = null
    private var operationTimeout: Job? = null
    private var feedback: Snackbar? = null
    private var feedbackPage: Page? = null
    private var feedbackHost: SwipeGestureLayout? = null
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
        if (feedback != null && feedbackPage != visiblePage) dismissFeedback()
        if (page != null && page != visiblePage) {
            clearPage()
        }
        if (operation == null) advanceAuto(session, visiblePage, ready)
        val pending = operation ?: return
        val state = session?.translationsState ?: return
        val result = when (pending.observe(state)) {
            JianTranslationAttempt.Outcome.Success -> {
                visiblePage?.let { selected ->
                    pending.approvedDownloadPair?.let { approvals.remember(it, selected.privateMode) }
                }
                if (pending.restoring) R.string.jian_translation_restored else R.string.jian_translation_done
            }
            JianTranslationAttempt.Outcome.Failure ->
                if (pending.restoring) R.string.jian_translation_restore_failed else R.string.jian_translation_failed
            null -> return
        }
        finishOperation()
        notify(result)
    }

    fun request(scope: CoroutineScope) {
        val tab = currentSession() as? TabSessionState
        if (tab != null && !tab.content.private) {
            memory.forgetSkippedModel(tab.id, tab.content.url, preferredTarget(context))
        }
        open(scope)
    }

    fun open(scope: CoroutineScope) {
        if (isAutoEnabled) {
            bubble?.reveal()
            val attemptedOrTimedOut = autoAttempted || pendingDetection?.isCompleted == true || operation?.timedOut == true
            val mayRetry = operation == null || mayRetryOperation()
            if (attemptedOrTimedOut && mayRetry && lookup?.isActive != true &&
                dialog?.isShowing != true && targetPicker?.isShowing != true) {
                retryCurrent(scope)
            }
            return
        }
        val host = anchor.rootView.findViewById<ViewGroup>(R.id.browserLayout) ?: return
        if (mayRetryOperation()) finishOperation()
        memory.enabled = true
        autoScope = scope
        bubble = JianTranslationBubble(host, memory) {
            close()
            notify(R.string.jian_translation_auto_stopped)
        }
        operation?.let { bubble?.status(operationStatus(it)) }
        onSessionChanged(currentSession())
    }

    private fun mayRetryOperation(): Boolean {
        val pending = operation ?: return false
        val state = currentSession()?.translationsState ?: return false
        return pending.canRetry(state)
    }

    private fun retryCurrent(scope: CoroutineScope) {
        clearPage()
        autoPage = null
        autoScope = scope
        onSessionChanged(currentSession())
    }

    fun chooseSettings(scope: CoroutineScope) {
        if (targetPicker?.isShowing == true) return
        if (lookup?.isActive == true) {
            lookup?.cancel()
            lookup = null
            autoAttempted = false
        }
        val selected = pageFor(currentSession())
        val restore = selected != null && currentSession()?.translationsState?.isTranslated == true
        targetPicker = showTargetPicker(context, engine(), scope, onChanged = {
            if (isAutoEnabled) retryCurrent(scope)
        }, onClosed = {
            if (targetPicker?.isShowing != true) {
                targetPicker = null
                if (isAutoEnabled) onSessionChanged(currentSession())
            }
        }, onRestore = if (restore && selected != null) ({
            if (selected == pageFor(currentSession()) && currentSession()?.translationsState?.isTranslated == true) {
                close()
                page = selected
                submit(scope, selected)
            }
        }) else null)
    }

    fun close() {
        memory.enabled = false
        detach()
    }

    fun detach() {
        autoScope = null
        autoPage = null
        approvals.clearPrivate()
        targetPicker?.dismiss()
        targetPicker = null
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
        dismissFeedback()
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
        if (selected == null || session == null || autoAttempted || operation != null || targetPicker?.isShowing == true) return
        page = selected
        val state = session.translationsState
        if (reportEngineWork(state)) return
        val detected = state.translationEngineState?.detectedLanguages?.documentLangTag?.takeIf { ready && it.isNotBlank() }
        if (detected == null) {
            if (pendingDetection == null) pendingDetection = scope.launch {
                delay(8_000)
                if (isCurrent(selected)) notify(R.string.jian_translation_detection_missing)
            }
            return
        }
        val detectionHadTimedOut = pendingDetection?.isCompleted == true
        pendingDetection?.cancel()
        pendingDetection = null
        if (detectionHadTimedOut) dismissFeedback()
        autoAttempted = true
        load(scope, selected, R.string.jian_translation_languages_failed) {
            if (awaitResult(engine()::isTranslationsEngineSupported) != true) {
                notify(R.string.jian_translation_unsupported)
                return@load
            }
            val languages = awaitResult(engine()::getSupportedTranslationLanguages)
            if (!isCurrent(selected)) return@load
            val live = currentSession()?.translationsState ?: return@load
            if (reportEngineWork(live)) {
                autoAttempted = false
                return@load
            }
            val source = findTranslationLanguage(languages.fromLanguages.orEmpty(), detected)
            val target = targetLanguage(context, languages.toLanguages.orEmpty())
            when {
                source == null || target == null -> notify(R.string.jian_translation_languages_failed)
                live.isTranslated && live.translationEngineState?.requestedTranslationPair?.toLanguage == target.code ->
                    notify(R.string.jian_translation_done)
                source.code.equals(target.code, true) -> {
                    if (live.isTranslated) submit(scope, selected) else notify(R.string.jian_translation_same_language)
                }
                approvals.allows(TranslationPair(source.code, target.code), selected.privateMode) ->
                    submit(scope, selected, source.code, target.code, allowDownload = true)
                else -> {
                    val size = awaitResult<Long?> { success, error ->
                        engine().getTranslationsPairDownloadSize(source.code, target.code, success, error)
                    }
                    presentModel(scope, selected, source, target, size)
                }
            }
        }
    }

    private fun reportEngineWork(state: TranslationsState): Boolean {
        val status = when {
            state.isRestoreProcessing -> R.string.jian_translation_restore_busy
            state.isTranslateProcessing -> R.string.jian_translation_busy
            else -> return false
        }
        pendingDetection?.cancel()
        pendingDetection = null
        notify(status)
        return true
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
        val model = TranslationPair(source.code, target.code)
        fun skipModel() {
            if (isCurrent(page)) notify(R.string.jian_translation_model_skipped, model)
        }
        when {
            size == null || size < 0 -> notify(R.string.jian_translation_size_failed)
            size == 0L -> submit(scope, page, source.code, target.code)
            !page.privateMode && memory.skippedModel(page.tabId, page.url, page.target) == model -> skipModel()
            else -> {
                bubble?.status(R.string.jian_translation_model)
                show(page, MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.jian_translation_model)
                    .setMessage(context.getString(R.string.jian_translation_model_size, Formatter.formatFileSize(context, size)))
                    .setPositiveButton(R.string.jian_translation_download) { _, _ ->
                        submit(scope, page, source.code, target.code, allowDownload = true)
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> skipModel() }
                    .setOnCancelListener { skipModel() })
            }
        }
    }

    private fun submit(scope: CoroutineScope, page: Page, source: String? = null, target: String? = null,
        allowDownload: Boolean = false) {
        if (!isCurrent(page)) return
        val state = currentSession()?.translationsState ?: return
        if (operation != null || state.isTranslateProcessing || state.isRestoreProcessing) return
        val pair = if (source != null && target != null) TranslationPair(source, target) else null
        val action = if (source != null && target != null) {
            TranslationsAction.TranslateAction(page.tabId, source, target, TranslationOptions(allowDownload))
        } else {
            TranslationsAction.TranslateRestoreAction(page.tabId)
        }
        val attempt = JianTranslationAttempt(pair, state.translationError, allowDownload)
        operation = attempt
        store.dispatch(action)
        notify(operationStatus(attempt))
        operationTimeout = scope.launch {
            delay(120_000)
            if (operation === attempt && isCurrent(page)) {
                attempt.markTimedOut()
                notify(operationStatus(attempt))
            }
            operationTimeout = null
        }
    }

    private fun operationStatus(attempt: JianTranslationAttempt): Int = when {
        attempt.timedOut && attempt.restoring -> R.string.jian_translation_restore_timeout
        attempt.timedOut -> R.string.jian_translation_timeout
        attempt.restoring -> R.string.jian_translation_restore_busy
        else -> R.string.jian_translation_busy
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
        dismissFeedback()
        dialog?.dismiss()
        dialog = builder.show().also { next ->
            next.setOnDismissListener { if (dialog === next) dialog = null }
        }
    }

    private fun notify(resource: Int, skippedModel: TranslationPair? = null) {
        if (!anchor.isAttachedToWindow || page != null && page != pageFor(currentSession())) return
        dismissFeedback()
        val selected = page
        if (bubble != null && selected != null) {
            bubble?.status(resource)
            if (!selected.privateMode && resource in stableStatuses) {
                memory.remember(selected.tabId, selected.url, selected.target, resource, skippedModel)
            }
            when (resource) {
                R.string.jian_translation_checking,
                R.string.jian_translation_busy,
                R.string.jian_translation_restore_busy,
                R.string.jian_translation_done,
                R.string.jian_translation_same_language,
                R.string.jian_translation_model_skipped -> return
            }
        }
        val canRetry = resource == R.string.jian_translation_detection_missing && selected != null
        val notice = Snackbar.make(anchor, resource, if (canRetry) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT).apply {
            if (anchor.isVisible && UserPreferences(context).toolbarPosition == ToolbarPosition.BOTTOM.ordinal) {
                setAnchorView(anchor)
                setAnchorViewLayoutListenerEnabled(true)
            }
            if (canRetry && selected != null) {
                setAction(R.string.jian_translation_retry) {
                    if (isCurrent(selected) && pendingDetection?.isCompleted == true) autoScope?.let(::request)
                }
            }
            addCallback(object : Snackbar.Callback() {
                override fun onDismissed(transientBottomBar: Snackbar, event: Int) {
                    if (feedback === transientBottomBar) clearFeedback()
                }
            })
        }
        feedback = notice
        feedbackPage = pageFor(currentSession())
        feedbackHost = generateSequence(anchor) { it.parent as? View }.filterIsInstance<SwipeGestureLayout>().firstOrNull()
        val location = IntArray(2)
        feedbackHost?.onFeedbackTouchDown = { event: MotionEvent ->
            val view = notice.view
            view.getLocationOnScreen(location)
            if (!notice.isShown || event.rawX < location[0] || event.rawX >= location[0] + view.width ||
                event.rawY < location[1] || event.rawY >= location[1] + view.height) {
                dismissFeedback()
            }
        }
        notice.show()
    }

    private fun dismissFeedback() {
        feedback?.dismiss()
        clearFeedback()
    }

    private fun clearFeedback() {
        feedback = null
        feedbackPage = null
        feedbackHost?.onFeedbackTouchDown = null
        feedbackHost = null
    }

    private fun isCurrent(selected: Page) = anchor.isAttachedToWindow && page == selected && selected == pageFor(currentSession())

    private fun pageFor(session: SessionState?): Page? {
        val tab = session as? TabSessionState ?: return null
        if (tab.content.loading || tab.readerState.active || !isWebPage(tab.content.url)) return null
        val engineSession = tab.engineState.engineSession ?: return null
        return Page(tab.id, translationPageUrl(tab.content.url), engineSession, tab.content.private, preferredTarget(context))
    }

    private data class Page(val tabId: String, val url: String, val session: EngineSession, val privateMode: Boolean, val target: String)

    private class TranslationLookupFailure : RuntimeException()

    companion object {
        private const val LAST_TARGET = "last_target"
        private val stableStatuses = setOf(R.string.jian_translation_done, R.string.jian_translation_same_language,
            R.string.jian_translation_model_skipped, R.string.jian_translation_restored,
            R.string.jian_translation_failed, R.string.jian_translation_restore_failed)

        fun isWebPage(url: String): Boolean = Uri.parse(url).scheme in listOf("http", "https")

        private fun savedTarget(context: Context): String? =
            context.getSharedPreferences("jian_translation", Context.MODE_PRIVATE).getString(LAST_TARGET, null)

        private fun preferredTarget(context: Context): String = savedTarget(context) ?: Locale.getDefault().toLanguageTag()

        fun targetPreferenceLabel(context: Context): String {
            val tag = savedTarget(context) ?: return context.getString(R.string.jian_translation_system_language)
            return Locale.forLanguageTag(tag).getDisplayName(context.resources.configuration.locales[0])
                .ifBlank { tag }
        }

        private fun targetLanguage(context: Context, languages: List<Language>): Language? {
            val tag = preferredTarget(context)
            return findTranslationLanguage(languages, tag) ?: findTranslationLanguage(languages, "en") ?: languages.firstOrNull()
        }

        fun showTargetPicker(
            context: Context,
            engine: Engine,
            scope: CoroutineScope,
            onChanged: () -> Unit = {},
            onClosed: () -> Unit = {},
            onRestore: (() -> Unit)? = null,
        ): AlertDialog {
            val builder = MaterialAlertDialogBuilder(context)
            val status = TextView(builder.context).apply {
                val horizontal = JianChromeStyle.dp(context, 24)
                val vertical = JianChromeStyle.dp(context, 12)
                setPadding(horizontal, vertical, horizontal, vertical)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val choices = ArrayAdapter<CharSequence>(builder.context,
                androidx.appcompat.R.layout.select_dialog_singlechoice_material, android.R.id.text1).apply {
                add(context.getString(R.string.jian_translation_system_language))
            }
            var targets = emptyList<Language>()
            val initialChoice = if (savedTarget(context) == null) 0 else -1
            builder.setTitle(R.string.jian_translation_target)
                .setView(status)
                .setSingleChoiceItems(choices, initialChoice) { dialog, index ->
                    val target = if (index == 0) null
                        else targets.getOrNull(index - 1)?.code ?: return@setSingleChoiceItems
                    val previous = preferredTarget(context)
                    context.getSharedPreferences("jian_translation", Context.MODE_PRIVATE).edit().apply {
                        if (target == null) remove(LAST_TARGET) else putString(LAST_TARGET, target)
                    }.apply()
                    dialog.dismiss()
                    if (previous != preferredTarget(context)) onChanged()
                }
                .setPositiveButton(R.string.jian_translation_retry, null)
                .setNegativeButton(android.R.string.cancel, null)
            if (onRestore != null) builder.setNeutralButton(R.string.jian_translation_restore) { _, _ -> onRestore() }

            val picker = builder.show()
            val retry = picker.getButton(DialogInterface.BUTTON_POSITIVE)
            var loading: Job? = null
            fun loadTargets() {
                retry.isVisible = false
                status.setText(R.string.jian_translation_languages_loading)
                loading = scope.launch {
                    targets = loadPickerLanguages(engine).distinctBy { it.code }
                    if (!picker.isShowing) return@launch
                    if (targets.isEmpty()) {
                        status.setText(R.string.jian_translation_languages_failed)
                        retry.isVisible = true
                    } else {
                        choices.addAll(targets.map { it.localizedDisplayName ?: it.code })
                        status.isVisible = false
                        val saved = savedTarget(context)
                        val checkedIndex = if (saved == null) 0 else {
                            targets.indexOf(findTranslationLanguage(targets, saved)).takeIf { it >= 0 }?.plus(1) ?: -1
                        }
                        if (checkedIndex >= 0) {
                            picker.listView.setItemChecked(checkedIndex, true)
                            picker.listView.setSelection(checkedIndex)
                        }
                    }
                }
            }
            picker.setOnDismissListener {
                loading?.cancel()
                onClosed()
            }
            retry.setOnClickListener { loadTargets() }
            loadTargets()
            return picker
        }

        private suspend fun loadPickerLanguages(engine: Engine): List<Language> = try {
            withTimeout(20_000) {
                suspendCancellableCoroutine { continuation ->
                    engine.getSupportedTranslationLanguages({
                        if (continuation.isActive) continuation.resume(it.toLanguages.orEmpty())
                    }, {
                        if (continuation.isActive) continuation.resume(emptyList())
                    })
                }
            }
        } catch (_: TimeoutCancellationException) {
            emptyList()
        }
    }
}

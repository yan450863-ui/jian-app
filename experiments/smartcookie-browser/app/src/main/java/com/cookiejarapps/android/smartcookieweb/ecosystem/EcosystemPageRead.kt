package com.cookiejarapps.android.smartcookieweb.ecosystem

import android.os.SystemClock
import com.cookiejarapps.android.smartcookieweb.browser.spaces.BrowseSpace
import com.cookiejarapps.android.smartcookieweb.ssl.SiteConnection
import java.net.URI
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.selector.findTab
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.action.EngineAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.window.WindowRequest
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import mozilla.components.lib.state.Middleware
import mozilla.components.feature.tabs.TabsUseCases
import org.json.JSONObject

internal class EcosystemPageRead(
    private val scope: CoroutineScope,
    private val viewport: TaskViewport? = null,
    private val aiContext: () -> String = { BrowseSpace.AI.prefix },
) {
    private var extension: WebExtension? = null
    private val attached = Collections.newSetFromMap(WeakHashMap<EngineSession, Boolean>())
    private val grants = PageReadGrants<PageReadDocument>(SystemClock::elapsedRealtime)
    private var pending: Capture? = null
    private var control: Control? = null
    private var draining: Control? = null
    private var drainReply: CompletableDeferred<Boolean>? = null
    private var opening: BackgroundOpen? = null
    @Volatile private var ownedTab: BackgroundOpen? = null
    val temporaryTabId: String? get() = ownedTab?.tabId
    fun taskStore(general: BrowserStore): BrowserStore = ownedTab?.store ?: general
    private var lastOpenFailure: BackgroundOpen? = null
    // Keep only the last handoff identity, never its page or website data.
    private var lastTakeover: Pair<Int, String>? = null
    private val mutableTaskTab = MutableStateFlow<String?>(null)
    val taskTab = mutableTaskTab.asStateFlow()
    private var preview: TaskPreview? = null

    val protectTaskTab = taskTabProtection({ taskTab.value }) { request ->
        scope.launch { request.prepare()?.close() }
    }

    // GeckoWebExtension wraps the native port again for each onPortMessage callback.
    // Check the registered connection and sender, then match the per-request nonce below.
    private fun PageReadDocument.acceptsReplyFrom(incoming: Port): Boolean =
        incoming.engineSession === session && extension?.getConnectedPort(PORT, session) === port &&
            incoming.senderUrl() == boundSender

    private val messages = object : MessageHandler {
        override fun onPortMessage(message: Any, port: Port) {
            val data = message as? JSONObject ?: return
            scope.launch {
                val stopping = draining
                if (stopping != null && data.optString("barrier") == stopping.token &&
                    stopping.page.acceptsReplyFrom(port)) {
                    completeDrain(stopping)
                    return@launch
                }
                val capture = pending ?: return@launch
                if (!capture.page.acceptsReplyFrom(port) || data.optString("id") != capture.id ||
                    !matchesReadDocument(capture.page.url, port.senderUrl(), data.optString("url"), capture.page.boundSender)) return@launch
                capture.reply.complete(data)
            }
        }

        override fun onPortDisconnected(port: Port) {
            scope.launch {
                control?.takeIf { it.page.port === port }?.invalidateSnapshot()
                draining?.takeIf { it.page.port === port }?.let { completeDrain(it) }
            }
        }
    }

    fun start(engine: Engine, store: BrowserStore, aiStore: BrowserStore) {
        engine.installBuiltInWebExtension(
            "jian-ecosystem-read@jianbrowser.app", "resource://android/assets/extensions/jian-ecosystem-read/",
            { installed -> scope.launch {
                extension = installed
                store.flow().combine(aiStore.flow()) { general, ai ->
                    (general.tabs + ai.tabs).filter { !it.content.private && (it.contextId == null || it.id == temporaryTabId) }
                        .mapNotNull { it.engineState.engineSession }
                }.distinctUntilChanged().collect { sessions ->
                    sessions.forEach { session ->
                        if (attached.add(session)) installed.registerContentMessageHandler(session, PORT, messages)
                    }
                }
            } },
            { _ -> },
        )
        scope.launch {
            combine(store.flow(), aiStore.flow(), taskTab) { _, _, taskId -> taskId }.collect { taskId ->
                val current = taskStore(store)
                viewport?.update(engine, current.state, taskId)
                control?.let { active ->
                    if (!isControlCurrent(active, current)) stopControl()
                    else if (!isCurrent(active.page, current)) active.invalidateSnapshot()
                }
                draining?.takeIf { onlyNewDocumentRemains(it.page, current) }?.let { completeDrain(it) }
            }
        }
    }

    fun issue(uid: Int, tab: TabSessionState): String? {
        val document = documentFor(tab) ?: return null
        val token = grants.issue(uid, document)
        scope.launch {
            delay(PageReadGrants.TTL_MS)
            grants.expire(token)
        }
        return token
    }

    fun issueControl(uid: Int, tab: TabSessionState, store: BrowserStore): String? = synchronized(store) {
        if (taskTab.value != null || !canUseTaskTab(tab.id, store.state.selectedTabId)) return@synchronized null
        val live = store.state.findTab(tab.id) ?: return@synchronized null
        if (live.content.url != tab.content.url || live.engineState.engineSession !== tab.engineState.engineSession) return@synchronized null
        val page = documentFor(live) ?: return@synchronized null
        val token = UUID.randomUUID().toString()
        startControl(uid, token, page)
        token
    }

    fun openBackground(uid: Int, address: String?, store: BrowserStore, tabs: TabsUseCases,
                       space: BrowseSpace = BrowseSpace.AI): Pair<String, String?> {
        val contextId = when (space) {
            BrowseSpace.AI -> aiContext().also { if (!BrowseSpace.AI.owns(it)) return "BAD_ARGS" to null }
            BrowseSpace.GENERAL -> null
            else -> return "BAD_ARGS" to null
        }
        val url = backgroundTaskUrl(address) ?: return "BAD_ARGS" to null
        val blank = url == BLANK_TASK_URL
        val origin = if (blank) BLANK_TASK_URL else backgroundOrigin(url) ?: return "BAD_ARGS" to null
        if (!store.state.restoreComplete) return "STARTING" to null
        if (taskTab.value != null) return "BUSY" to null
        // Mozilla selects the first tab even when select is false. Leave home selected on a fresh install.
        if (store.state.selectedTabId == null) {
            if (contextId == null) tabs.addTab("about:homepage", selectTab = true, startLoading = false)
            else store.dispatch(TabListAction.AddTabAction(createTab(BLANK_TASK_URL, contextId = contextId), select = true))
        }
        // Task identity belongs to the tab, not Gecko's website-data container.
        val tab = createTab(url = url, id = BACKGROUND_CONTEXT + UUID.randomUUID(), contextId = contextId)
        val task = BackgroundOpen(uid, UUID.randomUUID().toString(), tab.id, origin, store)
        ownedTab = task
        mutableTaskTab.value = tab.id
        store.dispatch(TabListAction.AddTabAction(tab, select = false))
        if (blank) {
            task.job = scope.launch {
                delay(TaskControlLease.IDLE_MS)
                if (ownedTab === task) closeOwnedTab(task)
            }
            return "LOADING" to task.token
        }
        opening = task
        store.dispatch(EngineAction.LoadUrlAction(tab.id, url))
        task.job = scope.launch {
            val page = withTimeoutOrNull(18_000L) {
                while (true) {
                    delay(100L)
                    val live = store.state.findTab(tab.id) ?: return@withTimeoutOrNull null
                    if (live.engineState.crashed || !canUseTaskTab(tab.id, store.state.selectedTabId) ||
                        backgroundOrigin(live.content.url) == null) return@withTimeoutOrNull null
                    documentFor(live, background = true)?.let { return@withTimeoutOrNull it }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }
            opening = null
            if (page == null) {
                lastOpenFailure = task
                closeOwnedTab(task)
            } else {
                startControl(uid, task.token, page)
            }
        }
        return "LOADING" to task.token
    }

    private fun startControl(uid: Int, token: String, page: PageReadDocument) {
        lastTakeover = null
        val active = Control(uid, token, page)
        control = active
        mutableTaskTab.value = page.tabId
        scope.launch {
            while (control === active && active.lease.remaining > 0) delay(active.lease.remaining)
            if (control === active) stopControl()
        }
    }

    private fun documentFor(tab: TabSessionState, background: Boolean = false, previous: PageReadDocument? = null): PageReadDocument? {
        if (!canRead(tab, background)) return null
        val session = tab.engineState.engineSession ?: return null
        val port = extension?.getConnectedPort(PORT, session) ?: return null
        val url = tab.content.url
        // A history.pushState navigation retains the extension port and its original sender URL.
        val bound = previous?.takeIf { it.tabId == tab.id && it.session === session && it.port === port }?.boundSender
        if (!matchesReadDocument(url, port.senderUrl(), url, bound)) return null
        val document = PageReadDocument(tab.id, url, session, port, port.senderUrl())
        session.register(document)
        return document
    }

    suspend fun read(uid: Int, grant: String, store: BrowserStore): PageReadResult {
        if (pending != null) return PageReadResult("BUSY")
        val page = grants.take(uid, grant) ?: return PageReadResult("PERMISSION")
        try {
            if (!isCurrent(page, store)) return PageReadResult("PERMISSION")
            val data = request(page, JSONObject()) ?: return PageReadResult("BUSY")
            val text = data.readText() ?: return PageReadResult("INTERNAL")
            return if (isCurrent(page, store)) PageReadResult("OK", text) else PageReadResult("PERMISSION")
        } finally {
            page.close()
        }
    }

    suspend fun snapshot(uid: Int, token: String, store: BrowserStore): PageReadResult {
        if (opening?.matches(uid, token) == true) return PageReadResult("LOADING")
        if (lastOpenFailure?.matches(uid, token) == true) return PageReadResult("LOAD_FAILED")
        ownedTab?.takeIf { it.origin == BLANK_TASK_URL && it.matches(uid, token) }?.let { task ->
            val tab = store.state.findTab(task.tabId) ?: return PageReadResult("LOADING")
            if (!tab.isBackgroundTaskTab() || tab.content.url != BLANK_TASK_URL ||
                !canUseTaskTab(task.tabId, store.state.selectedTabId)) return PageReadResult("PERMISSION")
            preview = TaskPreview(task.token, "", System.currentTimeMillis())
            return PageReadResult("OK", "", task.token, nextAction = "jian_browser_open")
        }
        val active = currentControl(uid, token, store) ?: return PageReadResult("PERMISSION")
        if (pending != null) return PageReadResult("BUSY")
        if (!refreshDocument(active, store)) return PageReadResult("LOADING")
        viewport?.resize()
        active.invalidateSnapshot()
        val snapshot = UUID.randomUUID().toString()
        val data = request(active.page, JSONObject().put("op", "snapshot").put("snapshot", snapshot))
            ?: return PageReadResult("BUSY")
        if (currentControl(uid, token, store) !== active) return PageReadResult("PERMISSION")
        if (!isCurrent(active.page, store)) return PageReadResult("LOADING")
        val text = data.readText() ?: return PageReadResult("INTERNAL")
        val targets = data.optJSONArray("targets") ?: return PageReadResult("INTERNAL")
        val rows = (0 until minOf(targets.length(), 24)).mapNotNull { index ->
            val item = targets.optJSONObject(index) ?: return@mapNotNull null
            val kind = item.optString("kind")
            val label = cleanLabel(item.optString("label"))
            if (kind !in setOf("link", "button") || label.isBlank()) return@mapNotNull null
            PageTarget(index.toString(), kind, label)
        }
        active.snapshot = snapshot
        active.targets = rows.associateBy(PageTarget::id)
        active.lease.renew()
        preview = TaskPreview(snapshot, text, System.currentTimeMillis())
        val reported = data.optString("targetState")
        val targetState = when {
            rows.isNotEmpty() -> "available"
            reported in setOf("viewport_unavailable", "document_not_ready") -> reported
            else -> "no_safe_visible_targets"
        }
        return PageReadResult("OK", text, snapshot, rows, targetState = targetState,
            viewport = PageViewportReport.parse(data.observations(PageViewportReport.fields)))
    }

    suspend fun scroll(uid: Int, token: String, deltaY: Int, store: BrowserStore): PageScrollResult {
        val active = currentControl(uid, token, store) ?: return PageScrollResult("PERMISSION")
        if (pending != null) return PageScrollResult("BUSY")
        if (!refreshDocument(active, store)) return PageScrollResult("LOADING")
        viewport?.resize()
        active.invalidateSnapshot()
        val timeLeft = active.lease.remaining
        if (timeLeft <= 0) return PageScrollResult("PERMISSION")
        val data = mutate(active, JSONObject().put("op", "scroll").put("deltaY", deltaY)
            .put("expiresAt", System.currentTimeMillis() + minOf(750L, timeLeft))) ?: return PageScrollResult("BUSY")
        if (currentControl(uid, token, store) !== active) return PageScrollResult("PERMISSION")
        if (!isCurrent(active.page, store)) return PageScrollResult("LOADING")
        if (!data.optBoolean("ok")) return PageScrollResult("STALE")
        val observations = data.observations(PageScrollReport.fields).plus("scrollState" to data.opt("scrollState"))
        val report = PageScrollReport.parse(observations, deltaY) ?: return PageScrollResult("INTERNAL")
        return if (active.lease.renew()) PageScrollResult("OK", report) else PageScrollResult("STALE")
    }

    suspend fun readAutomation(uid: Int, token: String, options: JSONObject, store: BrowserStore): JSONObject {
        if (opening?.matches(uid, token) == true) return JSONObject().put("status", "loading")
        if (lastOpenFailure?.matches(uid, token) == true) return automationFailure("browser_load_failed")
        val active = currentControl(uid, token, store) ?: return lostAutomationControl(uid, token)
        if (pending != null || !refreshDocument(active, store)) return JSONObject().put("status", "loading")
        viewport?.resize()
        active.invalidateSnapshot()
        val snapshot = UUID.randomUUID().toString()
        val data = request(active.page, JSONObject().put("op", "automation_snapshot").put("snapshot", snapshot).put("options", options))
            ?: return JSONObject().put("status", "loading")
        if (currentControl(uid, token, store) !== active) return lostAutomationControl(uid, token)
        if (!isCurrent(active.page, store)) return JSONObject().put("status", "loading")
        val page = data.optJSONObject("automation") ?: return automationFailure("browser_page_unavailable")
        if (!page.optBoolean("ok")) return page.put("source", "jian_browser")
        if (page.optString("snapshotId") != snapshot || page.optString("documentId").length !in 1..256 ||
            page.optLong("revision", -1) < 0 || page.optString("text").length > MAX_CHARS) return automationFailure("invalid_snapshot")
        val elements = page.optJSONArray("elements") ?: return automationFailure("invalid_snapshot")
        if (elements.length() > 200) return automationFailure("invalid_snapshot")
        val rows = (0 until elements.length()).mapNotNull { index ->
            val item = elements.optJSONObject(index) ?: return@mapNotNull null
            val id = item.optInt("id").takeIf { it > 0 } ?: return@mapNotNull null
            PageTarget(id.toString(), cleanLabel(item.optString("role")), cleanLabel(item.optString("name")), item.toString())
        }
        active.snapshot = snapshot
        active.targets = rows.associateBy(PageTarget::id)
        active.automationSnapshot = page
        if (!active.lease.renew()) return automationFailure("not_authorized")
        preview = TaskPreview(snapshot, page.optString("text"), System.currentTimeMillis())
        return page.put("source", "jian_browser").put("sessionId", token)
            .put("capabilities", org.json.JSONArray(automationActions.toList()))
    }

    private fun lostAutomationControl(uid: Int, token: String): JSONObject =
        if (lastTakeover == (uid to token)) automationFailure("user_took_over")
            .put("error", "用户已在简浏览器接管页面。请停止本次操作，不要重试或切换浏览器。")
        else automationFailure("not_authorized").put("error", "当前浏览授权已结束，请停止本次操作。")

    fun prepareAction(uid: Int, token: String, snapshot: String, target: String?, command: JSONObject,
                      store: BrowserStore): Pair<String, String?> {
        val active = currentControl(uid, token, store) ?: return "PERMISSION" to null
        if (pending != null || active.action != null) return "BUSY" to null
        if (!isCurrent(active.page, store) || active.snapshot != snapshot || active.automationSnapshot == null) return "STALE" to null
        val action = command.optString("action")
        val row = target?.takeIf(String::isNotEmpty)?.let { active.targets[it] ?: return "STALE" to null }
        if (row == null && action !in setOf("scroll", "back")) return "BAD_ARGS" to null
        if (row != null) {
            val metadata = JSONObject(row.metadata ?: return "STALE" to null)
            if (metadata.optBoolean("needsUser")) return "MANUAL" to null
            val actions = metadata.optJSONArray("actions") ?: return "UNSUPPORTED" to null
            if ((0 until actions.length()).none { actions.optString(it) == action }) return "UNSUPPORTED" to null
        }
        val consent = AutomationConsent(UUID.randomUUID().toString(), token, snapshot, row, command,
            active.origin.orEmpty(), minOf(active.lease.expires, SystemClock.elapsedRealtime() + 60_000))
        active.action = consent
        return "OK" to consent.grant
    }

    fun peekAction(uid: Int, grant: String, store: BrowserStore): AutomationConsent? {
        val active = control?.takeIf { it.uid == uid } ?: return null
        val consent = active.action?.takeIf { it.grant == grant && !it.claimed } ?: return null
        if (currentControl(uid, active.token, store) == null || !isCurrent(active.page, store) ||
            active.snapshot != consent.snapshot || SystemClock.elapsedRealtime() >= consent.expires) return null
        return consent
    }

    fun claimAction(uid: Int, grant: String, store: BrowserStore): AutomationConsent? = peekAction(uid, grant, store)?.also { it.claimed = true }

    fun dismissAction(uid: Int, consent: AutomationConsent) {
        control?.takeIf { it.uid == uid && it.token == consent.session && it.action === consent }?.action = null
    }

    suspend fun confirmAction(uid: Int, consent: AutomationConsent, store: BrowserStore): JSONObject {
        val active = currentControl(uid, consent.session, store) ?: return automationFailure("not_authorized", "rejected")
        if (pending != null || active.action !== consent || !consent.claimed || !isCurrent(active.page, store) ||
            active.snapshot != consent.snapshot || SystemClock.elapsedRealtime() >= consent.expires) return automationFailure("stale_snapshot", "stale")
        val action = consent.command.optString("action")
        if (action == "click" || action == "back" || consent.command.optBoolean("submit")) {
            active.navigationUntil = SystemClock.elapsedRealtime() + 20_000L
        }
        active.invalidateSnapshot()
        val command = JSONObject(consent.command.toString()).put("op", "automation_action").put("snapshot", consent.snapshot)
            .put("expiresAt", System.currentTimeMillis() + minOf(750L, consent.expires - SystemClock.elapsedRealtime()))
        consent.target?.let { command.put("target", it.id.toInt()) }
        val data = mutate(active, command)
        val result = data?.optJSONObject("automation") ?: JSONObject().put("ok", true).put("status", "dispatched")
            .put("dispatched", true).put("verified", false).put("effect", "dispatch_unconfirmed")
        if (result.optBoolean("ok")) active.lease.renew()
        return result.put("action", action).put("source", "jian_browser").put("sessionId", consent.session)
    }

    fun prepareClick(uid: Int, token: String, snapshot: String, target: String, store: BrowserStore): Pair<String, String?> {
        val active = currentControl(uid, token, store) ?: return "PERMISSION" to null
        if (pending != null) return "BUSY" to null
        if (!isCurrent(active.page, store)) return "STALE" to null
        if (active.click?.let { it.claimed && SystemClock.elapsedRealtime() < it.expires } == true) return "BUSY" to null
        val row = active.targets[target]?.takeIf { active.snapshot == snapshot } ?: return "STALE" to null
        val click = ClickConsent(UUID.randomUUID().toString(), token, snapshot, row, readableOrigin(active.page.url).orEmpty(),
            minOf(active.lease.expires, SystemClock.elapsedRealtime() + 60_000L))
        active.click = click
        return "OK" to click.grant
    }

    fun peekClick(uid: Int, grant: String, store: BrowserStore): ClickConsent? {
        val active = control?.takeIf { it.uid == uid } ?: return null
        val click = active.click?.takeIf { it.grant == grant && !it.claimed } ?: return null
        if (currentControl(uid, active.token, store) == null || !isCurrent(active.page, store) ||
            SystemClock.elapsedRealtime() >= click.expires) return null
        return click
    }

    fun claimClick(uid: Int, grant: String, store: BrowserStore): ClickConsent? =
        peekClick(uid, grant, store)?.also { it.claimed = true }

    fun dismissClick(uid: Int, click: ClickConsent) {
        val active = control?.takeIf { it.uid == uid && it.token == click.session } ?: return
        if (active.click === click) active.click = null
    }

    suspend fun confirmClick(uid: Int, click: ClickConsent, store: BrowserStore): String {
        val active = currentControl(uid, click.session, store) ?: return "PERMISSION"
        if (pending != null) return "BUSY"
        if (active.click !== click || !click.claimed || !isCurrent(active.page, store) ||
            SystemClock.elapsedRealtime() >= click.expires) return "STALE"
        val timeLeft = click.expires - SystemClock.elapsedRealtime()
        if (timeLeft <= 0) return "STALE"
        active.invalidateSnapshot()
        val result = mutate(active, JSONObject().put("op", "click").put("snapshot", click.snapshot)
            .put("target", click.target.id.toInt()).put("expiresAt", System.currentTimeMillis() + minOf(750L, timeLeft)))
            ?: return "UNKNOWN"
        return if (result.optBoolean("ok") && active.lease.renew()) "OK" else "STALE"
    }

    fun revoke(uid: Int, token: String): String {
        opening?.takeIf { it.matches(uid, token) }?.let {
            opening = null
            it.job?.cancel()
            closeOwnedTab(it)
            return "OK"
        }
        ownedTab?.takeIf { it.origin == BLANK_TASK_URL && it.matches(uid, token) }?.let {
            closeOwnedTab(it)
            return "OK"
        }
        val active = control ?: return "PERMISSION"
        if (active.uid != uid || active.token != token) return "PERMISSION"
        stopControl()
        return "OK"
    }

    fun hasAuthorization(uid: Int, store: BrowserStore): Boolean = grants.hasUnexpired(uid) ||
        ownedTab?.let { it.uid == uid && (opening === it || it.origin == BLANK_TASK_URL) } == true ||
        control?.let { it.uid == uid && isControlCurrent(it, store) } == true

    fun clearAuthorizations(): Boolean {
        val clearedGrants = grants.clear()
        pending?.reply?.complete(null)
        val task = opening ?: ownedTab?.takeIf { it.origin == BLANK_TASK_URL }
        if (task != null) {
            opening = null
            closeOwnedTab(task)
        }
        return stopControl() || task != null || clearedGrants
    }

    fun stopControl(): Boolean {
        val active = control ?: return false
        control = null
        draining = active
        pending?.takeIf { it.page === active.page }?.reply?.complete(null)
        if (active.mustDrain) scope.launch { awaitDrain(active) } else completeDrain(active)
        return true
    }

    fun previewFor(tabId: String): TaskPreview? = preview.takeIf { taskTab.value == tabId }

    suspend fun takeOver(tabId: String): Boolean {
        if (taskTab.value != tabId) return true
        lastTakeover = ownedTab?.takeIf { it.tabId == tabId }?.let { it.uid to it.token }
            ?: control?.takeIf { it.page.tabId == tabId }?.let { it.uid to it.token }
            ?: draining?.takeIf { it.page.tabId == tabId }?.let { it.uid to it.token }
        val creating = opening
        if (creating?.tabId == tabId) {
            viewport?.close()
            opening = null
            ownedTab = null
            creating.job?.cancel()
            mutableTaskTab.value = null
            return true
        }
        val owned = ownedTab?.takeIf { it.tabId == tabId }
        if (owned?.origin == BLANK_TASK_URL) {
            owned.keepOnRelease = true
            closeOwnedTab(owned)
            return true
        }
        owned?.keepOnRelease = true
        stopControl()
        val stopping = draining ?: return true
        return stopping.page.tabId == tabId && awaitDrain(stopping)
    }

    private suspend fun awaitDrain(stopping: Control): Boolean {
        if (draining !== stopping) return true
        val reply = drainReply ?: CompletableDeferred<Boolean>().also { signal ->
            drainReply = signal
            scope.launch {
                try {
                    stopping.page.port.postMessage(JSONObject().put("op", "barrier").put("id", stopping.token)
                        .put("url", stopping.page.url))
                    withTimeoutOrNull(1_100) { signal.await() }
                } catch (_: IllegalStateException) { }
                if (drainReply === signal) drainReply = null
                signal.complete(false)
            }
        }
        return reply.await() || draining !== stopping
    }

    private fun completeDrain(stopping: Control) {
        if (draining !== stopping) return
        draining = null
        val reply = drainReply
        drainReply = null
        stopping.page.close()
        viewport?.close()
        preview = null
        val owned = ownedTab?.takeIf { it.tabId == stopping.page.tabId }
        if (owned != null) closeOwnedTab(owned) else mutableTaskTab.value = null
        reply?.complete(true)
    }

    private fun closeOwnedTab(task: BackgroundOpen) {
        task.job?.cancel()
        viewport?.close()
        if (!task.keepOnRelease) task.store.dispatch(TabListAction.RemoveTabAction(task.tabId))
        ownedTab = null
        preview = null
        mutableTaskTab.value = null
    }

    fun backgroundOriginFor(session: EngineSession): String? = ownedTab?.takeIf { task ->
        task.store.state.findTab(task.tabId)?.engineState?.engineSession === session
    }?.origin

    private fun onlyNewDocumentRemains(page: PageReadDocument, store: BrowserStore): Boolean {
        val tab = store.state.findTab(page.tabId) ?: return true
        if (tab.engineState.engineSession !== page.session || tab.engineState.crashed) return true
        val port = extension?.getConnectedPort(PORT, page.session)
        return page.invalidated && port != null && port !== page.port
    }

    private fun currentControl(uid: Int, token: String, store: BrowserStore): Control? {
        val active = control?.takeIf { it.uid == uid && it.token == token } ?: return null
        if (!isControlCurrent(active, store)) {
            stopControl()
            return null
        }
        return active
    }

    private fun isControlCurrent(active: Control, store: BrowserStore): Boolean {
        val tab = store.state.findTab(active.page.tabId) ?: return false
        val nextOrigin = readableOrigin(tab.content.url)
        if (nextOrigin != active.origin) {
            if (SystemClock.elapsedRealtime() >= active.navigationUntil || nextOrigin?.startsWith("https://") != true) return false
            active.origin = nextOrigin
            ownedTab?.takeIf { it.tabId == tab.id }?.origin = nextOrigin
        }
        return active.lease.remaining > 0 && canUseTaskTab(tab.id, store.state.selectedTabId) &&
            !tab.content.private && !tab.engineState.crashed && tab.engineState.engineSession === active.page.session &&
            nextOrigin == active.origin
    }

    /** Navigation in the authorized tab keeps its lease, while all old document targets expire. */
    private fun refreshDocument(active: Control, store: BrowserStore): Boolean {
        if (isCurrent(active.page, store)) return true
        val tab = store.state.findTab(active.page.tabId) ?: return false
        val page = documentFor(tab, background = ownedTab?.tabId == tab.id, previous = active.page) ?: return false
        active.invalidateSnapshot()
        active.page.close()
        active.page = page
        active.navigationUntil = 0
        return true
    }

    private suspend fun mutate(active: Control, command: JSONObject): JSONObject? {
        active.mustDrain = true
        val result = request(active.page, command)
        if (result != null) active.mustDrain = false
        return result
    }

    private suspend fun request(page: PageReadDocument, command: JSONObject): JSONObject? {
        val capture = Capture(UUID.randomUUID().toString(), page)
        pending = capture
        return try {
            page.port.postMessage(command.put("id", capture.id).put("url", page.url))
            withTimeoutOrNull(950) { capture.reply.await() }
        } catch (_: IllegalStateException) {
            null
        } finally {
            if (pending === capture) pending = null
        }
    }

    private fun JSONObject.readText(): String? = (opt("body") as? String)?.takeIf { it.length <= MAX_CHARS }

    private fun JSONObject.observations(fields: List<String>): Map<String, Any?> = fields.associateWith { opt(it) }

    private fun isCurrent(page: PageReadDocument, store: BrowserStore): Boolean {
        val current = store.state.findTab(page.tabId) ?: return false
        return !page.invalidated && canRead(current, ownedTab?.tabId == page.tabId) && current.content.url == page.url &&
            current.engineState.engineSession === page.session && extension?.getConnectedPort(PORT, page.session) === page.port
    }

    private class Capture(val id: String, val page: PageReadDocument) {
        val reply = CompletableDeferred<JSONObject?>()
    }

    private class BackgroundOpen(val uid: Int, val token: String, val tabId: String, var origin: String, val store: BrowserStore) {
        var job: Job? = null
        var keepOnRelease = false
        fun matches(uid: Int, token: String) = this.uid == uid && this.token == token
    }

    private class Control(val uid: Int, val token: String, var page: PageReadDocument) {
        var origin = readableOrigin(page.url)
        val lease = TaskControlLease(SystemClock::elapsedRealtime)
        var snapshot: String? = null
        var targets = emptyMap<String, PageTarget>()
        var click: ClickConsent? = null
        var automationSnapshot: JSONObject? = null
        var action: AutomationConsent? = null
        var navigationUntil = 0L
        var mustDrain = false

        fun invalidateSnapshot() {
            snapshot = null
            targets = emptyMap()
            click = null
            automationSnapshot = null
            action = null
        }
    }

    companion object {
        private const val PORT = "jianEcosystemRead"
        const val MAX_CHARS = 65_536
        const val MAX_BYTES = 262_144

        fun canRead(tab: TabSessionState, background: Boolean = false): Boolean {
            val content = tab.content
            if (content.private || (if (background) !tab.isBackgroundTaskTab() ||
                    (tab.contextId != null && !BrowseSpace.AI.owns(tab.contextId))
                    else tab.contextId != null || tab.isBackgroundTaskTab())) return false
            if (content.loading || content.isPdf ||
                tab.readerState.active || tab.engineState.crashed || tab.engineState.engineSession == null ||
                readableOrigin(content.url) == null
            ) return false
            if (content.url.startsWith("http:", ignoreCase = true)) return true
            val security = content.securityInfo as? SecurityInfo.Secure ?: return false
            return SiteConnection.forPage(content.url, security.host, true, false).status == SiteConnection.Status.VERIFIED
        }
    }
}

private const val BACKGROUND_CONTEXT = "sugardot-background-"
internal const val BLANK_TASK_URL = "about:blank"

internal fun TabSessionState.isBackgroundTaskTab(): Boolean =
    id.startsWith(BACKGROUND_CONTEXT) || contextId?.startsWith(BACKGROUND_CONTEXT) == true

internal fun backgroundOrigin(url: String): String? = readableOrigin(url)?.takeIf { it.startsWith("https://") }

internal fun backgroundTaskUrl(url: String?): String? =
    if (url.isNullOrEmpty()) BLANK_TASK_URL else url.takeIf { backgroundOrigin(it) != null }

internal data class TaskPreview(val snapshot: String, val text: String, val capturedAt: Long)

internal fun canUseTaskTab(tabId: String, selectedId: String?): Boolean = selectedId != null && tabId != selectedId

internal fun taskTabProtection(taskTabId: () -> String?, discardWindow: (WindowRequest) -> Unit): Middleware<BrowserState, BrowserAction> =
    { store, next, action ->
        val protected = taskTabId()
        if (protected == null) next(action)
        else when (action) {
            is TabListAction.SelectTabAction -> if (action.tabId != protected) next(action) else Unit
            is TabListAction.RemoveTabAction -> next(action.copy(
                selectParentIfExists = action.selectParentIfExists && store.state.findTab(action.tabId)?.parentId != protected,
                excludedFallbackTabIds = action.excludedFallbackTabIds + protected,
            ))
            is TabListAction.RemoveTabsAction -> next(action.copy(excludedFallbackTabIds = action.excludedFallbackTabIds + protected))
            is ContentAction.UpdateWindowRequestAction ->
                if (action.sessionId == protected && action.windowRequest.type == WindowRequest.Type.OPEN) {
                    discardWindow(action.windowRequest)
                } else next(action)
            else -> next(action)
        }
    }

internal data class PageTarget(val id: String, val kind: String, val label: String, val metadata: String? = null)
internal data class PageReadResult(val status: String, val text: String? = null, val snapshot: String? = null,
    val targets: List<PageTarget> = emptyList(), val nextAction: String? = null, val targetState: String? = null,
    val viewport: PageViewportReport? = null)

internal class ClickConsent(val grant: String, val session: String, val snapshot: String, val target: PageTarget,
    val origin: String, val expires: Long) {
    var claimed = false
}

internal class AutomationConsent(val grant: String, val session: String, val snapshot: String, val target: PageTarget?,
    val command: JSONObject, val origin: String, val expires: Long) {
    var claimed = false
}

internal fun cleanLabel(label: String): String = label
    .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.take(180).trim()

internal fun validScrollDelta(deltaY: Int): Boolean = deltaY in -1000..1000 && deltaY != 0

internal fun readableOrigin(url: String): String? {
    if (url.length !in 1..4096) return null
    val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
    val scheme = uri.scheme?.lowercase()
    val host = uri.host ?: return null
    if (scheme !in setOf("http", "https") || uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0) return null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    return "$scheme://$host$port"
}

internal fun matchesReadDocument(expected: String, sender: String, document: String, boundSender: String? = null): Boolean {
    val origin = readableOrigin(expected) ?: return false
    return expected == document && (expected.substringBefore('#') == sender.substringBefore('#') ||
        (sender == boundSender && readableOrigin(sender) == origin))
}

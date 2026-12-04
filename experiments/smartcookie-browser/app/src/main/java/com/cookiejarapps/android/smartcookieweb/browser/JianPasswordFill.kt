package com.cookiejarapps.android.smartcookieweb.browser

import com.cookiejarapps.android.smartcookieweb.ssl.SiteConnection
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.state.SecurityInfo
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.json.JSONObject

internal class JianPasswordFill(private val scope: CoroutineScope, private val passwords: JianPasswords) {
    enum class Result { FILLED, NO_FORM, UNAVAILABLE }

    private class Request(val id: String, val url: String, val session: EngineSession, val isCurrent: () -> Boolean) {
        val prepared = CompletableDeferred<Boolean>()
        val applied = CompletableDeferred<Boolean>()
    }

    private var installed: CompletableDeferred<WebExtension?>? = null
    private var pending: Request? = null
    private val attached = Collections.newSetFromMap(WeakHashMap<EngineSession, Boolean>())
    private val messages = object : MessageHandler {
        override fun onPortMessage(message: Any, port: Port) {
            val data = message as? JSONObject ?: return
            scope.launch {
                val request = pending ?: return@launch
                if (!request.isCurrent() || port.engineSession !== request.session || data.optString("id") != request.id ||
                    !matchesFillDocument(request.url, port.senderUrl(), data.optString("url"))) return@launch
                when (data.optString("phase")) {
                    "prepared" -> request.prepared.complete(data.optBoolean("ok"))
                    "applied" -> request.applied.complete(data.optBoolean("ok"))
                }
            }
        }
    }

    fun start(engine: Engine, store: BrowserStore) {
        if (installed != null) return
        val ready = CompletableDeferred<WebExtension?>()
        installed = ready
        engine.installBuiltInWebExtension("jian-password-fill@jianbrowser.app",
            "resource://android/assets/extensions/jian-password-fill/", { ready.complete(it) }, { ready.complete(null) })
        scope.launch {
            val extension = ready.await() ?: return@launch
            store.flow().map { state ->
                state.tabs.filter { !it.content.private && it.contextId == null }.mapNotNull { it.engineState.engineSession }
            }.distinctUntilChanged().collect { sessions ->
                sessions.forEach { session ->
                    if (attached.add(session)) extension.registerContentMessageHandler(session, PORT, messages)
                }
            }
        }
    }

    suspend fun fill(page: TabSessionState, accountId: String, current: () -> TabSessionState?): Result {
        val site = passwordFillSite(page) ?: return Result.UNAVAILABLE
        val session = page.engineState.engineSession ?: return Result.UNAVAILABLE
        if (pending != null) return Result.UNAVAILABLE
        val url = page.content.url
        fun isCurrent(): Boolean = current()?.let {
            it.id == page.id && it.engineState.engineSession === session && it.content.url == url &&
                it.content.loadRequest == page.content.loadRequest && passwordFillSite(it) == site
        } == true

        val request = Request(UUID.randomUUID().toString(), url, session, ::isCurrent)
        pending = request
        try {
            val extension = withTimeoutOrNull(2_500) { installed?.await() } ?: return Result.UNAVAILABLE
            val port = withTimeoutOrNull(1_500) {
                var candidate = extension.getConnectedPort(PORT, session)
                while (candidate == null && isCurrent()) {
                    delay(60)
                    candidate = extension.getConnectedPort(PORT, session)
                }
                candidate
            } ?: return Result.UNAVAILABLE
            if (!isCurrent() || !matchesFillDocument(url, port.senderUrl(), url)) return Result.UNAVAILABLE
            port.postMessage(JSONObject().put("phase", "prepare").put("id", request.id).put("url", url))
            val prepared = withTimeoutOrNull(1_500) { request.prepared.await() } ?: return Result.UNAVAILABLE
            if (!prepared) return Result.NO_FORM
            if (!isCurrent()) return Result.UNAVAILABLE
            val login = withTimeoutOrNull(2_000) { passwords.accountForFill(accountId, site) } ?: return Result.UNAVAILABLE
            if (!isCurrent() || extension.getConnectedPort(PORT, session) !== port) return Result.UNAVAILABLE
            port.postMessage(JSONObject().put("phase", "apply").put("id", request.id).put("url", url)
                .put("username", login.username).put("password", login.password))
            return when (withTimeoutOrNull(1_500) { request.applied.await() }) {
                true -> Result.FILLED
                false -> Result.NO_FORM
                null -> Result.UNAVAILABLE
            }
        } finally {
            pending = null
        }
    }

    private companion object {
        const val PORT = "jianPasswordFill"
    }
}

internal fun passwordFillSite(page: TabSessionState): String? {
    if (page.content.private || page.contextId != null || page.engineState.crashed || page.content.loading ||
        page.readerState.active || page.content.isPdf) return null
    val security = page.content.securityInfo as? SecurityInfo.Secure ?: return null
    val url = page.content.url
    if (SiteConnection.forPage(url, security.host, true, false).status != SiteConnection.Status.VERIFIED) return null
    return passwordOrigin(url)
}

internal fun matchesFillDocument(expected: String, sender: String, document: String): Boolean =
    passwordOrigin(expected) != null && expected == document && expected.substringBefore('#') == sender.substringBefore('#')

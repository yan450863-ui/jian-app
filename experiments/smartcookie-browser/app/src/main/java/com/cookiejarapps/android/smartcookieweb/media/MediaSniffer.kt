package com.cookiejarapps.android.smartcookieweb.media

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.concept.engine.Engine
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.MessageHandler
import mozilla.components.concept.engine.webextension.Port
import mozilla.components.concept.engine.webextension.WebExtension
import mozilla.components.lib.state.ext.flow
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap

internal class MediaSniffer(private val scope: CoroutineScope) {
    enum class Kind { HLS, DASH, Video, Audio, Segment }

    data class Candidate(val url: String, val kind: Kind, val playing: Boolean)

    data class Snapshot(
        val media: List<Candidate>,
        val pieces: List<Candidate>,
        val blob: Boolean,
        val protected: Boolean,
        val hasPlayback: Boolean,
    )

    data class Player(
        val frameId: String,
        val id: String,
        val playing: Boolean,
        val rate: Double,
        val seekable: Boolean,
        val position: Double?,
        val duration: Double?,
    )
    data class Playback(val player: Player?, val error: String?)

    private data class Request(
        val session: EngineSession,
        val url: String,
        val reply: CompletableDeferred<JSONObject?>,
    )

    private val installed = CompletableDeferred<WebExtension?>()
    private var started = false
    private val attached = Collections.newSetFromMap(WeakHashMap<EngineSession, Boolean>())
    private val pending = mutableMapOf<String, Request>()
    private val messages = object : MessageHandler {
        override fun onPortMessage(message: Any, port: Port) {
            val data = message as? JSONObject ?: return
            scope.launch {
                val task = pending[data.optString("id")] ?: return@launch
                if (port.engineSession !== task.session || data.optString("url") != task.url ||
                    !sameOrigin(port.senderUrl(), task.url)) return@launch
                task.reply.complete(data.optJSONObject("result"))
            }
        }
    }

    fun start(engine: Engine, store: BrowserStore) {
        if (started) return
        started = true
        engine.installBuiltInWebExtension("jian-media-sniffer@jianbrowser.app",
            "resource://android/assets/extensions/jian-media-sniffer/",
            { installed.complete(it) }, { installed.complete(null) })
        scope.launch {
            val extension = installed.await() ?: return@launch
            store.flow().map { state ->
                state.tabs.filterNot { it.content.private }.mapNotNull { it.engineState.engineSession }
            }.distinctUntilChanged().collect { sessions ->
                sessions.forEach { attach(extension, it) }
            }
        }
    }

    private fun attach(extension: WebExtension, session: EngineSession) {
        if (attached.add(session)) extension.registerContentMessageHandler(session, PORT, messages)
    }

    suspend fun snapshot(tab: TabSessionState, current: () -> TabSessionState?): Snapshot? =
        request(tab, current, JSONObject().put("action", "snapshot"))?.let { result ->
            val protected = result.optBoolean("protected")
            Snapshot(
                if (protected) emptyList() else parse(result.optJSONArray("media"), 20),
                if (protected) emptyList() else parse(result.optJSONArray("pieces"), 8),
                result.optBoolean("blob"), protected, result.optBoolean("hasPlayback"),
            )
        }

    suspend fun playback(
        tab: TabSessionState,
        current: () -> TabSessionState?,
        player: Player? = null,
        command: String? = null,
        value: Double? = null,
    ): Playback? {
        val message = if (player == null) JSONObject().put("action", "queryPlayback") else JSONObject()
            .put("action", "controlPlayback").put("frameId", player.frameId).put("playerId", player.id)
            .put("command", command).put("value", value)
        val result = request(tab, current, message) ?: return null
        val updated = result.optJSONObject("player")?.let {
            val frameId = it.optString("frameId")
            val id = it.optString("id")
            val rate = it.optDouble("rate")
            if (frameId.toLongOrNull()?.let { number -> number in 0..9_007_199_254_740_991L } != true ||
                id.length !in 1..64 || !rate.isFinite() || rate <= 0) null
            else Player(frameId, id, it.optBoolean("playing"), rate, it.optBoolean("seekable"),
                it.optDouble("position").takeIf { seconds -> seconds.isFinite() && seconds >= 0 },
                it.optDouble("duration").takeIf { seconds -> seconds.isFinite() && seconds > 0 })
        }
        return Playback(updated, result.optString("error").ifEmpty { null })
    }

    private suspend fun request(tab: TabSessionState, current: () -> TabSessionState?, message: JSONObject): JSONObject? {
        if (!matches(tab, current())) return null
        val session = tab.engineState.engineSession ?: return null
        val extension = withTimeoutOrNull(2500) { installed.await() } ?: return null
        if (!matches(tab, current())) return null
        attach(extension, session)
        val port = withTimeoutOrNull(1400) {
            var connection = extension.getConnectedPort(PORT, session)
            while (connection == null && matches(tab, current())) {
                delay(70)
                connection = extension.getConnectedPort(PORT, session)
            }
            connection
        } ?: return null
        if (!matches(tab, current())) return null
        val requestId = UUID.randomUUID().toString()
        val task = Request(session, tab.content.url, CompletableDeferred())
        pending[requestId] = task
        return try {
            try {
                port.postMessage(message.put("id", requestId).put("url", task.url))
            } catch (_: IllegalStateException) {
                return null
            }
            val result = withTimeoutOrNull(1600) { task.reply.await() }
            result.takeIf { matches(tab, current()) }
        } finally {
            pending.remove(requestId)
        }
    }

    private fun parse(values: JSONArray?, limit: Int): List<Candidate> = buildList {
        if (values == null) return@buildList
        for (index in 0 until minOf(limit, values.length())) {
            val item = values.optJSONObject(index) ?: continue
            val url = item.optString("url")
            val kind = Kind.entries.firstOrNull { it.name == item.optString("kind") } ?: continue
            if (isHttp(url)) add(Candidate(url, kind, item.optBoolean("playing")))
        }
    }

    companion object {
        private const val PORT = "jianMediaSniffer"

        private fun sameOrigin(first: String, second: String): Boolean {
            val source = runCatching { URI(first) }.getOrNull() ?: return false
            val page = runCatching { URI(second) }.getOrNull() ?: return false
            fun port(url: URI) = if (url.port >= 0) url.port else if (url.scheme.equals("https", true)) 443 else 80
            return source.host != null && source.host.equals(page.host, true) &&
                source.scheme.equals(page.scheme, true) && port(source) == port(page)
        }

        private fun isHttp(url: String): Boolean {
            if (url.length !in 1..4096 || url.any { it <= ' ' }) return false
            val uri = Uri.parse(url)
            return uri.scheme in listOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
        }

        fun canOpen(tab: TabSessionState): Boolean = !tab.content.private && !tab.readerState.active &&
            tab.engineState.engineSession != null && isHttp(tab.content.url)

        fun matches(tab: TabSessionState, current: TabSessionState?): Boolean = current != null &&
            canOpen(current) && tab.id == current.id && tab.content.url == current.content.url &&
            tab.content.loadRequest == current.content.loadRequest &&
            tab.engineState.engineSession === current.engineState.engineSession
    }
}

package com.cookiejarapps.android.smartcookieweb.media

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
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

    data class Candidate(val url: String, val kind: Kind, val playing: Boolean,
        val fileName: String? = null, val contentType: String? = null, val referrerUrl: String? = null,
        val height: Int = 0, val seconds: Long = 0, val bytes: Long = 0)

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
        val video: Boolean,
        val quality: Int?,
        val qualities: List<Int>,
        val muted: Boolean?,
        val liveLag: Double?,
    ) {
        fun sameTarget(other: Player?) = other?.id == id && other.frameId == frameId
    }
    data class Playback(val player: Player?, val error: String?, val downloadUrl: String? = null)
    data class PlaybackChoices(val players: List<Player>, val error: String?)
    data class VideoEvent(val session: EngineSession, val url: String, val action: String,
        val playerId: String, val source: String?)
    val videoEvents = MutableSharedFlow<VideoEvent>(extraBufferCapacity = 8)

    private data class Request(
        val session: EngineSession,
        val url: String,
        val reply: CompletableDeferred<JSONObject?>,
    )

    val enabled = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var control: Port? = null
    private fun syncControl() {
        try { control?.postMessage(JSONObject().put("enabled", enabled.value)) }
        catch (_: IllegalStateException) { control = null }
    }
    fun setActive(value: Boolean) {
        enabled.value = value
        syncControl()
        if (!value) pending.values.forEach { it.reply.complete(null) }
    }

    private val installed = CompletableDeferred<WebExtension?>()
    private var started = false
    private val attached = Collections.newSetFromMap(WeakHashMap<EngineSession, Boolean>())
    private val pending = mutableMapOf<String, Request>()
    private val messages = object : MessageHandler {
        override fun onPortMessage(message: Any, port: Port) {
            val data = message as? JSONObject ?: return
            scope.launch {
                if (data.has("event")) {
                    val session = port.engineSession ?: return@launch
                    val url = data.optString("url")
                    val event = data.optString("event")
                    if (!enabled.value && event != "toolbox") return@launch
                    if (event !in setOf("toolbox", "changed", "preview", "download", "choose") || !isHttp(url) ||
                        !sameOrigin(port.senderUrl(), url)) return@launch
                    videoEvents.tryEmit(VideoEvent(session, url, event, data.optString("playerId").take(64),
                        data.optString("source").takeIf(::isHttp)))
                    return@launch
                }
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
            extension.registerBackgroundMessageHandler("jianSnifferControl", object : MessageHandler {
                override fun onPortConnected(port: Port) { control = port; syncControl() }
                override fun onPortDisconnected(port: Port) { if (control === port) control = null }
            })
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

    suspend fun snapshot(tab: TabSessionState, current: () -> TabSessionState?, focusUrl: String? = null,
        shortcuts: Boolean? = null): Snapshot? =
        request(tab, current, JSONObject().put("action", "snapshot").put("focusUrl", focusUrl)
            .put("shortcuts", shortcuts))?.let { result ->
            val protected = result.optBoolean("protected")
            Snapshot(
                if (protected) emptyList() else parse(result.optJSONArray("media"), 20),
                if (protected) emptyList() else parse(result.optJSONArray("pieces"), 8),
                result.optBoolean("blob"), protected, result.optBoolean("hasPlayback"),
            )
        }

    suspend fun playbackChoices(tab: TabSessionState, current: () -> TabSessionState?): PlaybackChoices? {
        val result = request(tab, current, JSONObject().put("action", "queryPlayback")) ?: return null
        val choices = result.optJSONArray("players")?.let { players ->
            List(minOf(8, players.length())) { index -> parsePlayer(players.optJSONObject(index)) }
                .filterNotNull().distinctBy { it.frameId to it.id }
        } ?: listOfNotNull(parsePlayer(result.optJSONObject("player")))
        return PlaybackChoices(choices, result.optString("error").ifEmpty { null })
    }

    suspend fun playback(
        tab: TabSessionState,
        current: () -> TabSessionState?,
        player: Player,
        command: String,
        value: Double? = null,
    ): Playback? {
        val message = JSONObject()
            .put("action", "controlPlayback").put("frameId", player.frameId).put("playerId", player.id)
            .put("command", command).put("value", value)
        val result = request(tab, current, message) ?: return null
        val updated = parsePlayer(result.optJSONObject("player"))
        if (updated != null) {
            val sameTarget = if (command == "qualityStatus") {
                updated.frameId == player.frameId && updated.id != player.id && result.optString("previousPlayerId") == player.id
            } else player.sameTarget(updated)
            if (!sameTarget) return Playback(null, "changed")
        }
        val downloadUrl = result.optString("downloadUrl").takeIf { command == "downloadSource" && updated != null && isHttp(it) }
        return Playback(updated, result.optString("error").ifEmpty { null }, downloadUrl)
    }

    suspend fun awaitPlaybackQuality(tab: TabSessionState, current: () -> TabSessionState?, player: Player): Playback {
        val result = withTimeoutOrNull(10_000) {
            var update: Playback?
            do {
                delay(300)
                update = playback(tab, current, player, "qualityStatus")
            } while (update?.error == "qualityPending")
            update
        }
        return result ?: Playback(null, "qualityFailed")
    }

    private fun parsePlayer(value: JSONObject?): Player? {
        if (value == null) return null
        val frameId = value.optString("frameId")
        val id = value.optString("id")
        val rate = value.optDouble("rate")
        if (frameId.toLongOrNull()?.let { it in 0..9_007_199_254_740_991L } != true ||
            id.length !in 1..64 || !rate.isFinite() || rate <= 0) return null
        val qualities = value.optJSONArray("qualities")?.let { array ->
            List(minOf(8, array.length())) { array.optInt(it) }.filter { it in 144..4320 }.distinct()
        }.orEmpty()
        return Player(frameId, id, value.optBoolean("playing"), rate, value.optBoolean("seekable"),
            value.optDouble("position").takeIf { it.isFinite() && it >= 0 },
            value.optDouble("duration").takeIf { it.isFinite() && it > 0 }, value.optBoolean("video"),
            value.optInt("quality").takeIf { it in 144..4320 }, qualities, value.opt("muted") as? Boolean,
            value.optDouble("liveLag").takeIf { it.isFinite() && it >= 0 })
    }

    private suspend fun request(tab: TabSessionState, current: () -> TabSessionState?, message: JSONObject): JSONObject? {
        if (!enabled.value || !matches(tab, current())) return null
        val session = tab.engineState.engineSession ?: return null
        val extension = withTimeoutOrNull(2500) { installed.await() } ?: return null
        if (!enabled.value || !matches(tab, current())) return null
        attach(extension, session)
        val port = withTimeoutOrNull(1400) {
            var connection = extension.getConnectedPort(PORT, session)
            while (connection == null && matches(tab, current())) {
                delay(70)
                connection = extension.getConnectedPort(PORT, session)
            }
            connection
        } ?: return null
        if (!enabled.value || !matches(tab, current())) return null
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
            result.takeIf { enabled.value && matches(tab, current()) }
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
            if (isHttp(url)) add(Candidate(url, kind, item.optBoolean("playing"),
                item.optString("fileName").takeIf { it.isNotBlank() && it.length <= 4096 },
                item.optString("contentType").takeIf { it.matches(Regex("[a-z0-9!#\\$&^_.+-]+/[a-z0-9!#\\$&^_.+-]+")) },
                item.optString("referrerUrl").takeIf(::isHttp), item.optInt("height"),
                item.optLong("duration"), item.optLong("bytes")))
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

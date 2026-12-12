package com.cookiejarapps.android.smartcookieweb.ecosystem

import java.util.UUID
import mozilla.components.concept.engine.EngineSession
import mozilla.components.concept.engine.webextension.Port

internal class PageReadDocument(val tabId: String, val url: String, val session: EngineSession, val port: Port, val boundSender: String) :
    EngineSession.Observer, AutoCloseable {
    @Volatile
    var invalidated = false
        private set

    override fun close() { session.unregister(this) }
    override fun onLocationChange(url: String, hasUserGesture: Boolean) { invalidated = true }
    override fun onLoadingStateChange(loading: Boolean) { if (loading) invalidated = true }
    override fun onLoadUrl() { invalidated = true }
    override fun onLoadData() { invalidated = true }
    override fun onNavigateBack() { invalidated = true }
    override fun onNavigateForward() { invalidated = true }
    override fun onGotoHistoryIndex() { invalidated = true }
    override fun onCrash() { invalidated = true }
    override fun onProcessKilled() { invalidated = true }
}

internal class PageReadGrants<Document : AutoCloseable>(private val now: () -> Long) {
    private data class Grant<Document>(val uid: Int, val deadline: Long, val document: Document)
    private val entries = LinkedHashMap<String, Grant<Document>>()

    fun issue(uid: Int, document: Document): String {
        if (entries.size >= 8) expire(entries.keys.first())
        return UUID.randomUUID().toString().also { entries[it] = Grant(uid, now() + TTL_MS, document) }
    }

    fun take(uid: Int, token: String): Document? {
        val grant = entries[token] ?: return null
        if (now() >= grant.deadline) {
            expire(token)
            return null
        }
        if (grant.uid != uid) return null
        entries.remove(token)
        return grant.document
    }

    fun expire(token: String) { entries.remove(token)?.document?.close() }

    fun hasUnexpired(uid: Int): Boolean = entries.values.any { it.uid == uid && now() < it.deadline }

    fun clear(): Boolean {
        if (entries.isEmpty()) return false
        entries.keys.toList().forEach(::expire)
        return true
    }

    companion object { const val TTL_MS = 60_000L }
}

/** Successful task operations renew an idle lease; an expired lease cannot be revived. */
internal class TaskControlLease(private val now: () -> Long) {
    var expires: Long = now() + IDLE_MS
        private set
    val remaining: Long get() = (expires - now()).coerceAtLeast(0)
    fun renew(): Boolean {
        if (remaining == 0L) return false
        expires = now() + IDLE_MS
        return true
    }
    companion object { const val IDLE_MS = 5 * 60_000L }
}

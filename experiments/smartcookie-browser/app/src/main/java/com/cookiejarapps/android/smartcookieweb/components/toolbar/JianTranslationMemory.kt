package com.cookiejarapps.android.smartcookieweb.components.toolbar

import androidx.lifecycle.ViewModel

internal class JianTranslationMemory : ViewModel() {
    var enabled = false
    var position = Position(.95f, .58f)
    private val recent = LinkedHashMap<Pair<String, String>, Result>(6, .75f, true)

    fun remember(tabId: String, url: String, target: String, status: Int) {
        recent[tabId to url] = Result(target, status)
        if (recent.size > 5) recent.remove(recent.keys.first())
    }

    fun status(tabId: String, url: String, target: String): Int? {
        return recent[tabId to url]?.takeIf { it.target == target }?.status
    }

    data class Position(val horizontal: Float, val vertical: Float)

    private data class Result(val target: String, val status: Int)
}

internal class JianTranslationDocument {
    private var session: Any? = null
    private var url: String? = null
    private var loading = false
    private var lastReport: Any? = null
    private var staleReport: Any? = null

    fun accepts(session: Any?, url: String?, loading: Boolean, report: Any?): Boolean {
        val documentUrl = url?.substringBefore('#')
        if (this.session !== session) {
            staleReport = if (loading) report else null
        } else if (!this.loading && (loading || this.url != documentUrl)) {
            staleReport = lastReport
        }
        this.session = session
        this.url = documentUrl
        this.loading = loading
        lastReport = report
        return !loading && report != null && report !== staleReport
    }
}

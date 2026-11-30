package com.cookiejarapps.android.smartcookieweb.components.toolbar

import androidx.lifecycle.ViewModel

internal class JianTranslationMemory : ViewModel() {
    var enabled = false
    private val recent = LinkedHashMap<Pair<String, String>, Int>(6, .75f, true)

    fun remember(tabId: String, url: String, status: Int) {
        recent[tabId to url] = status
        if (recent.size > 5) recent.remove(recent.keys.first())
    }

    fun status(tabId: String, url: String) = recent[tabId to url]
}

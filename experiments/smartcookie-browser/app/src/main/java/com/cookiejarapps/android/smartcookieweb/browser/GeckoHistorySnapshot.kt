package com.cookiejarapps.android.smartcookieweb.browser

import android.util.JsonWriter
import java.io.IOException
import java.io.Writer
import mozilla.components.browser.engine.gecko.GeckoEngineSessionState
import org.json.JSONException
import org.json.JSONObject
import org.mozilla.geckoview.GeckoSession

internal fun GeckoEngineSessionState.readHistory(): GeckoSession.SessionState? = try {
    val buffer = HistoryBuffer()
    JsonWriter(buffer).use(::writeTo)
    GeckoSession.SessionState.fromString(JSONObject(buffer.toString()).getString("GECKO_STATE"))
} catch (_: IOException) {
    null
} catch (_: JSONException) {
    null
} catch (_: RuntimeException) {
    null
}

private class HistoryBuffer : Writer() {
    private val buffer = StringBuilder()

    override fun write(cbuf: CharArray, off: Int, len: Int) {
        if (len > 1_048_576 - buffer.length) throw IOException("Tab snapshot exceeds inspection limit")
        buffer.append(cbuf, off, len)
    }

    override fun flush() = Unit
    override fun close() = Unit
    override fun toString(): String = buffer.toString()
}

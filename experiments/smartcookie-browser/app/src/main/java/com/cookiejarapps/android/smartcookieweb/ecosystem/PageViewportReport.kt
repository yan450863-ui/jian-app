package com.cookiejarapps.android.smartcookieweb.ecosystem

internal data class PageViewportReport(val values: Map<String, Double>) {
    val available: Boolean get() = values.getValue("viewportWidth") > 0 && values.getValue("viewportHeight") > 0

    companion object {
        val fields = listOf("viewportWidth", "viewportHeight", "scrollX", "scrollY", "scrollMaxX", "scrollMaxY")
        fun parse(data: Map<String, Any?>): PageViewportReport? = observedNumbers(data, fields)?.let(::PageViewportReport)
    }
}

internal data class PageScrollReport(val state: String, val values: Map<String, Double>) {
    companion object {
        val fields = listOf("viewportWidth", "viewportHeight", "beforeX", "beforeY", "afterX", "afterY", "maxX", "maxY")

        fun parse(data: Map<String, Any?>, deltaY: Int): PageScrollReport? {
            val state = data["scrollState"] as? String ?: return null
            if (state !in setOf("moved", "at_boundary", "no_movement", "viewport_unavailable", "document_not_ready")) return null
            // Layout failures may have only partial observations. Do not fill absent fields with zeros.
            if (state in setOf("viewport_unavailable", "document_not_ready")) {
                return PageScrollReport(state, fields.mapNotNull { key ->
                    observedNumber(data[key])?.let { key to it }
                }.toMap())
            }
            val values = observedNumbers(data, fields) ?: return null
            if (values.getValue("viewportWidth") <= 0 || values.getValue("viewportHeight") <= 0) return null
            val after = values.getValue("afterY")
            val displacement = after - values.getValue("beforeY")
            val still = kotlin.math.abs(displacement) <= 0.5
            val moved = !still && displacement * deltaY > 0
            val boundary = if (deltaY < 0) after <= 0.5 else after >= values.getValue("maxY") - 0.5
            val observed = if (moved) "moved" else if (still && boundary) "at_boundary" else "no_movement"
            return PageScrollReport(observed, values)
        }
    }
}

internal data class PageScrollResult(val status: String, val report: PageScrollReport? = null)

private fun observedNumbers(data: Map<String, Any?>, fields: List<String>): Map<String, Double>? {
    val values = fields.associateWith { observedNumber(data[it]) ?: return null }
    return values
}

private fun observedNumber(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it >= 0 }

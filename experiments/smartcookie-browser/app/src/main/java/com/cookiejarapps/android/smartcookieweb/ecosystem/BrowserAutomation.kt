package com.cookiejarapps.android.smartcookieweb.ecosystem

import org.json.JSONObject

internal val automationActions = setOf("click", "type", "select", "check", "press", "scroll", "back")

internal fun automationReadOptions(raw: String?): JSONObject? = runCatching {
    require(raw != null && raw.length <= 8192)
    val options = JSONObject(raw)
    require(options.keys().asSequence().all { it in setOf("maxChars", "scope", "section", "query", "role", "limit", "cursor", "condition") })
    require(options.optInt("maxChars", 2500) in 500..40000 && options.optInt("limit", 48) in 1..200)
    require(options.optString("scope", "page") in setOf("page", "viewport"))
    require(options.optString("section", "overview") in setOf("overview", "body", "popup", "forms"))
    require(options.optString("query").length <= 160 && options.optString("role").length <= 32 && options.optString("cursor").length <= 4096)
    options.optJSONObject("condition")?.let { condition ->
        require(condition.keys().asSequence().all { it in setOf("text", "elementId", "state", "documentId") })
        require(condition.optString("text").length <= 160 && condition.optString("documentId").length <= 256)
        require(!condition.has("elementId") || condition.optInt("elementId") > 0)
        require(condition.optString("state", "visible") in setOf("visible", "enabled", "selected", "expanded"))
    }
    options
}.getOrNull()

internal fun automationCommand(raw: String?): JSONObject? = runCatching {
    require(raw != null && raw.length <= 65536)
    val command = JSONObject(raw)
    require(command.keys().asSequence().all { it in setOf("action", "value", "submit") })
    require(command.optString("action") in automationActions)
    require(!command.has("value") || command.opt("value") is String || command.opt("value") is Boolean || command.opt("value") is Number)
    require(command.optString("value").length <= 16000)
    require(!command.has("submit") || command.opt("submit") is Boolean)
    command
}.getOrNull()

internal fun automationFailure(code: String, status: String = "error"): JSONObject = JSONObject()
    .put("ok", false).put("status", status).put("code", code).put("source", "jian_browser")
    .put("dispatched", false).put("verified", false)

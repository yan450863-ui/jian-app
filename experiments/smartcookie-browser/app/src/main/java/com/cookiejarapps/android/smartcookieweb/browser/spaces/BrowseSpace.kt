// SPDX-License-Identifier: Apache-2.0
package com.cookiejarapps.android.smartcookieweb.browser.spaces

import java.util.UUID

/** A null Gecko context belongs exclusively to everyday browsing. */
internal enum class BrowseSpace(val key: String) {
    GENERAL("general"), AI("ai"), PERSONAL("personal"), WORK("work"), TEMPORARY("temporary");

    val prefix get() = "jian-space-" + key + "-v1"

    fun newContext(): String {
        require(this != GENERAL)
        return "$prefix-${UUID.randomUUID()}"
    }

    fun owns(id: String?): Boolean = if (this == GENERAL) id == null else
        id == prefix || id?.startsWith("$prefix-") == true

    companion object {
        fun forTask(key: String?): BrowseSpace? = when (key) {
            AI.key -> AI
            GENERAL.key -> GENERAL
            else -> null
        }
    }
}

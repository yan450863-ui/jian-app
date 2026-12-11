package com.cookiejarapps.android.smartcookieweb.ecosystem

internal enum class ExistingTabGrantRoute { GRANT_INACTIVE, HANDOFF_SELECTED, STALE }

/** Never switch away from a newly-selected tab that was not labeled for handoff. */
internal fun existingTabGrantRoute(
    target: String, offeredSelected: String?, liveSelected: String?,
): ExistingTabGrantRoute = when {
    liveSelected == null -> ExistingTabGrantRoute.STALE
    target != liveSelected -> ExistingTabGrantRoute.GRANT_INACTIVE
    target == offeredSelected -> ExistingTabGrantRoute.HANDOFF_SELECTED
    else -> ExistingTabGrantRoute.STALE
}

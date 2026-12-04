package com.cookiejarapps.android.smartcookieweb.offline

import kotlin.math.roundToInt

private const val POSITION_STEPS = 10_000

internal data class OfflineReadingCheckpoint(val revision: Long, val position: Int)

internal fun offlineReadingRestorePosition(revision: Long, stored: Int, checkpoint: OfflineReadingCheckpoint?): Int =
    checkpoint?.takeIf { it.revision == revision && it.position in 0..POSITION_STEPS }?.position
        ?: stored.coerceIn(0, POSITION_STEPS)

internal fun offlineReadingPosition(offset: Int, scrollableHeight: Int): Int? {
    if (scrollableHeight <= 0) return null
    return (offset.coerceIn(0, scrollableHeight).toDouble() / scrollableHeight * POSITION_STEPS).roundToInt()
}

internal fun offlineReadingOffset(position: Int, scrollableHeight: Int): Int =
    (position.coerceIn(0, POSITION_STEPS).toDouble() / POSITION_STEPS * scrollableHeight.coerceAtLeast(0)).roundToInt()

internal fun offlineReadingPercent(position: Int): Int? =
    (position.coerceIn(0, POSITION_STEPS) / (POSITION_STEPS / 100)).takeIf { it > 0 }

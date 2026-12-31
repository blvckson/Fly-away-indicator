package com.blvckson.flyawayindicator

/**
 * Keeps the scoring clock anchored to the first live evidence observed by the
 * service. The arm timestamp is retained separately for policies that are
 * intentionally defined relative to the moment a round becomes active.
 */
internal object IndicatorRoundTimingPolicy {
    fun roundStartAtMs(firstLiveObservedAtMs: Long, armedAtMs: Long): Long =
        firstLiveObservedAtMs.takeIf { it > 0L && it <= armedAtMs } ?: armedAtMs

    fun elapsedMs(nowMs: Long, startAtMs: Long): Long =
        (nowMs - startAtMs).coerceAtLeast(0L)
}

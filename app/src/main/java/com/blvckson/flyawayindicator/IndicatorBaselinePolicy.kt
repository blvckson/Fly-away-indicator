package com.blvckson.flyawayindicator

/**
 * Robust opening-baseline aggregation for the visual warning score.
 *
 * A single capture transition can create an extreme candidate value during the
 * first baseline window. A median prevents that isolated frame from inflating
 * the baseline and suppressing otherwise corroborated later-flight evidence.
 */
internal object IndicatorBaselinePolicy {
    fun median(samples: Iterable<Double>): Double {
        val sorted = samples.filter { it.isFinite() }.sorted()
        if (sorted.isEmpty()) return 0.0
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }
}

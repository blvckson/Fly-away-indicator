package com.blvckson.flyawayindicator

/**
 * A bounded, latest-only handoff from screen capture to frame analysis.
 *
 * At most one frame waits behind the frame currently being processed. If analysis
 * falls behind, the older waiting frame is discarded rather than allowing an
 * unbounded queue to build up and increasing the age of every later observation.
 */
internal class LatestFrameQueue<T : Any>(
    private val scheduleDrain: (() -> Unit) -> Unit,
    private val discard: (T) -> Unit,
    private val process: (T) -> Unit,
    private val onFailure: (Throwable) -> Unit = {}
) {
    private val lock = Any()
    private var pending: T? = null
    private var drainScheduled = false
    private var closed = false
    private var replacedItems = 0L

    /** Number of waiting frames replaced by newer frames before processing. */
    val replacedCount: Long
        get() = synchronized(lock) { replacedItems }

    fun offer(item: T): Boolean {
        var displaced: T? = null
        var shouldSchedule = false
        var accepted = false

        synchronized(lock) {
            if (closed) {
                displaced = item
            } else {
                displaced = pending
                if (displaced != null) replacedItems++
                pending = item
                accepted = true
                if (!drainScheduled) {
                    drainScheduled = true
                    shouldSchedule = true
                }
            }
        }

        safelyDiscard(displaced)
        if (shouldSchedule) {
            try {
                scheduleDrain { drain() }
            } catch (failure: Throwable) {
                val abandoned = synchronized(lock) {
                    drainScheduled = false
                    pending.also { pending = null }
                }
                safelyDiscard(abandoned)
                safelyReport(failure)
                return false
            }
        }
        return accepted
    }

    /** Process the newest waiting item, then repeat if a newer one arrived. */
    private fun drain() {
        while (true) {
            var abandoned: T? = null
            val next = synchronized(lock) {
                if (closed) {
                    abandoned = pending
                    pending = null
                    drainScheduled = false
                    null
                } else {
                    val item = pending
                    if (item == null) {
                        drainScheduled = false
                    } else {
                        pending = null
                    }
                    item
                }
            }

            safelyDiscard(abandoned)
            if (next == null) return

            try {
                process(next)
            } catch (failure: Throwable) {
                safelyReport(failure)
            } finally {
                safelyDiscard(next)
            }
        }
    }

    /** Stop accepting frames and release the one that may still be waiting. */
    fun close() {
        val abandoned = synchronized(lock) {
            closed = true
            pending.also { pending = null }
        }
        safelyDiscard(abandoned)
    }

    private fun safelyDiscard(item: T?) {
        if (item == null) return
        try {
            discard(item)
        } catch (_: Throwable) {
            // Cleanup must not stop the capture/analysis handoff.
        }
    }

    private fun safelyReport(failure: Throwable) {
        try {
            onFailure(failure)
        } catch (_: Throwable) {
            // Diagnostics must not terminate the queue drain.
        }
    }
}

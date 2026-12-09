package com.blvckson.flyawayindicator

import java.util.ArrayDeque
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestFrameQueueTest {
    private class ManualScheduler {
        private val tasks = ArrayDeque<() -> Unit>()

        fun schedule(task: () -> Unit) {
            tasks.addLast(task)
        }

        fun runNext() {
            tasks.removeFirst().invoke()
        }

        fun size(): Int = tasks.size
    }

    @Test
    fun pendingFramesAreCoalescedToTheNewestFrame() {
        val scheduler = ManualScheduler()
        val processed = mutableListOf<Int>()
        val discarded = mutableListOf<Int>()
        val queue = LatestFrameQueue(
            scheduleDrain = scheduler::schedule,
            discard = discarded::add,
            process = processed::add
        )

        assertTrue(queue.offer(1))
        assertTrue(queue.offer(2))
        assertTrue(queue.offer(3))

        assertEquals(1, scheduler.size())
        assertEquals(listOf(1, 2), discarded)
        assertEquals(2L, queue.replacedCount)

        scheduler.runNext()

        assertEquals(listOf(3), processed)
        assertEquals(listOf(1, 2, 3), discarded)
        assertEquals(0, scheduler.size())
    }

    @Test
    fun aFrameArrivingDuringProcessingIsHandledWithoutPostingAnUnboundedQueue() {
        val scheduler = ManualScheduler()
        val processed = mutableListOf<Int>()
        val discarded = mutableListOf<Int>()
        lateinit var queue: LatestFrameQueue<Int>
        queue = LatestFrameQueue(
            scheduleDrain = scheduler::schedule,
            discard = discarded::add,
            process = { value ->
                processed.add(value)
                if (value == 1) {
                    queue.offer(2)
                    queue.offer(3)
                }
            }
        )

        queue.offer(1)
        scheduler.runNext()

        assertEquals(listOf(1, 3), processed)
        assertEquals(listOf(1, 2, 3), discarded)
        assertEquals(1L, queue.replacedCount)
        assertEquals(0, scheduler.size())
    }

    @Test
    fun processingFailureDoesNotPreventLaterFramesFromBeingProcessed() {
        val scheduler = ManualScheduler()
        val processed = mutableListOf<Int>()
        val discarded = mutableListOf<Int>()
        val failures = mutableListOf<String>()
        val queue = LatestFrameQueue(
            scheduleDrain = scheduler::schedule,
            discard = discarded::add,
            process = { value ->
                if (value == 1) error("synthetic frame failure")
                processed.add(value)
            },
            onFailure = { failures.add(it.message.orEmpty()) }
        )

        queue.offer(1)
        scheduler.runNext()
        queue.offer(2)
        scheduler.runNext()

        assertEquals(listOf(2), processed)
        assertEquals(listOf(1, 2), discarded)
        assertEquals(listOf("synthetic frame failure"), failures)
    }

    @Test
    fun closeDiscardsPendingFramesAndRejectsFutureFrames() {
        val scheduler = ManualScheduler()
        val processed = mutableListOf<Int>()
        val discarded = mutableListOf<Int>()
        val queue = LatestFrameQueue(
            scheduleDrain = scheduler::schedule,
            discard = discarded::add,
            process = processed::add
        )

        queue.offer(1)
        queue.close()
        assertFalse(queue.offer(2))
        scheduler.runNext()

        assertTrue(processed.isEmpty())
        assertEquals(listOf(1, 2), discarded)
    }

    @Test
    fun schedulingFailureReleasesPendingItemAndAllowsSubsequentRetry() {
        var shouldFail = true
        val processed = mutableListOf<Int>()
        val discarded = mutableListOf<Int>()
        val failures = mutableListOf<String>()
        val scheduler = ManualScheduler()
        val queue = LatestFrameQueue(
            scheduleDrain = { task ->
                if (shouldFail) error("handler stopped")
                scheduler.schedule(task)
            },
            discard = discarded::add,
            process = processed::add,
            onFailure = { failures.add(it.message.orEmpty()) }
        )

        assertFalse(queue.offer(1))
        shouldFail = false
        assertTrue(queue.offer(2))
        scheduler.runNext()

        assertEquals(listOf(2), processed)
        assertEquals(listOf(1, 2), discarded)
        assertEquals(listOf("handler stopped"), failures)
    }
}

package com.mccray.heyingtv

import androidx.media3.common.DataReader
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PreloadReadGateTest {
    @Test
    fun exactBudgetWaitsInsteadOfReturningEofAndPromotionUnblocksIt() {
        val gate = PreloadReadGate(7)
        val buffer = ByteArray(16)
        val reader = DataReader { _, _, length -> length }
        gate.setAllowed(true)
        assertFalse(gate.budgetReached)
        assertEquals(7, gate.read(reader, buffer, 0, buffer.size))
        assertEquals(7L, gate.bytesRead)
        assertTrue(gate.budgetReached)

        val worker = Worker { gate.read(reader, buffer, 0, buffer.size) }
        try {
            worker.awaitWaiting()
            gate.promote()
            assertEquals(16, worker.result())
            assertEquals(7L, gate.bytesRead)
        } finally {
            gate.cancel()
            worker.finish()
        }
    }

    @Test
    fun shortReadsEofAndErrorsOnlyChargeActualInputAndReturnUnusedReservations() {
        val gate = PreloadReadGate(5)
        val buffer = ByteArray(8)
        gate.setAllowed(true)
        assertEquals(2, gate.read(DataReader { _, _, length ->
            assertEquals(5, length)
            2
        }, buffer, 0, buffer.size))
        assertEquals(-1, gate.read(DataReader { _, _, length ->
            assertEquals(3, length)
            -1
        }, buffer, 0, buffer.size))
        val failure = IOException("Upstream failure")
        try {
            gate.read(DataReader { _, _, _ -> throw failure }, buffer, 0, buffer.size)
            fail("Expected upstream error")
        } catch (actual: IOException) {
            assertSame(failure, actual)
        }
        assertEquals(2L, gate.bytesRead)
        assertEquals(3, gate.read(DataReader { _, _, length -> length }, buffer, 0, buffer.size))
        assertEquals(5L, gate.bytesRead)
    }

    @Test
    fun backgroundReadsUseSmallChunksAndZeroLengthReadsDoNotWait() {
        val gate = PreloadReadGate(200_000)
        val buffer = ByteArray(100_000)
        assertEquals(0, gate.read(DataReader { _, _, _ -> error("Unexpected read") }, buffer, 0, 0))
        gate.setAllowed(true)
        assertEquals(65_536, gate.read(DataReader { _, _, length -> length }, buffer, 0, buffer.size))
        assertEquals(65_536L, gate.bytesRead)
    }

    @Test
    fun initiallyPausedReadsResumeAndPromotionOverridesLaterPause() {
        val gate = PreloadReadGate(20)
        val reader = DataReader { _, _, length -> length }
        val first = Worker { gate.read(reader, ByteArray(2), 0, 2) }
        var second: Worker<Int>? = null
        try {
            first.awaitWaiting()
            gate.setAllowed(true)
            assertEquals(2, first.result())
            gate.setAllowed(false)
            second = Worker { gate.read(reader, ByteArray(6), 0, 6) }
            second.awaitWaiting()
            gate.promote()
            assertEquals(6, second.result())
            gate.setAllowed(false)
            assertEquals(6, gate.read(reader, ByteArray(6), 0, 6))
            assertEquals(2L, gate.bytesRead)
        } finally {
            gate.cancel()
            first.finish()
            second?.finish()
        }
    }

    @Test
    fun concurrentReadersReserveSharedBudgetAndReleaseShortReadRemainder() {
        val gate = PreloadReadGate(5)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        gate.setAllowed(true)
        val first = Worker {
            gate.read(DataReader { _, _, length ->
                assertEquals(5, length)
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                2
            }, ByteArray(8), 0, 8)
        }
        var second: Worker<Int>? = null
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            second = Worker {
                gate.read(DataReader { _, _, length -> length }, ByteArray(8), 0, 8)
            }
            second.awaitWaiting()
            release.countDown()
            assertEquals(2, first.result())
            assertEquals(3, second.result())
            assertEquals(5L, gate.bytesRead)
        } finally {
            gate.cancel()
            release.countDown()
            first.finish()
            second?.finish()
        }
    }

    @Test
    fun promotionDoesNotCountAnAlreadyInFlightBackgroundRead() {
        val gate = PreloadReadGate(5)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        gate.setAllowed(true)
        val worker = Worker {
            gate.read(DataReader { _, _, length ->
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                length
            }, ByteArray(5), 0, 5)
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            // This must return even though upstream still holds the read worker.
            gate.promote()
            release.countDown()
            assertEquals(5, worker.result())
            assertEquals(0L, gate.bytesRead)
        } finally {
            gate.cancel()
            release.countDown()
            worker.finish()
        }
    }

    @Test
    fun cancelWakesBlockedReadAndOpenAndCannotBeUndoneByPromotion() {
        val gate = PreloadReadGate(5)
        val read = Worker {
            gate.read(DataReader { _, _, _ -> error("Cancelled read reached upstream") }, ByteArray(1), 0, 1)
        }
        val open = Worker { gate.awaitOpen() }
        try {
            read.awaitWaiting()
            open.awaitWaiting()
            gate.cancel()
            gate.promote()
            read.assertInterrupted()
            open.assertInterrupted()
            assertEquals(0L, gate.bytesRead)
        } finally {
            gate.cancel()
            read.finish()
            open.finish()
        }
    }

    @Test
    fun loaderInterruptionWakesBlockedReadAndPreservesInterruptFlag() {
        val gate = PreloadReadGate(0)
        val worker = Worker {
            try {
                gate.read(DataReader { _, _, _ -> error("Unexpected read") }, ByteArray(1), 0, 1)
            } catch (failure: InterruptedIOException) {
                assertTrue(Thread.currentThread().isInterrupted)
                throw failure
            }
        }
        try {
            worker.awaitWaiting()
            worker.thread.interrupt()
            worker.assertInterrupted()
        } finally {
            gate.cancel()
            worker.finish()
        }
    }

    @Test fun aForegroundMissCancelsOneSpeculativeBlockAndBrieflyDelaysItsReplacement() {
        var now = 100L
        val priority = PlaybackIoPriority { now }
        var cancelled = 0
        assertTrue(priority.beginSpeculation { cancelled++ })
        priority.beginForeground()
        priority.beginForeground()
        assertEquals(1, cancelled)
        priority.endForeground()
        assertFalse(priority.beginSpeculation { fail("Busy playback admitted speculation") })
        priority.endForeground()
        now += 249
        assertFalse(priority.beginSpeculation { fail("No quiet time yet") })
        now++
        assertTrue(priority.beginSpeculation { cancelled++ })
        priority.endSpeculation()
        priority.beginForeground()
        priority.endForeground()
        assertEquals(1, cancelled)
    }

    @Test fun aWarmMemoryReaderCannotCompeteWithForegroundButHandoffDoesNotWaitForIdle() {
        val priority = PlaybackIoPriority { 0L }
        priority.beginForeground()
        val gate = PreloadReadGate(2) { priority.idle }
        gate.setAllowed(true)
        val worker = Worker { gate.read(DataReader { _, _, length -> length }, ByteArray(4), 0, 4) }
        try {
            worker.awaitWaiting(allowTimedWait = true)
            gate.promote()
            assertEquals(4, worker.result())
            assertEquals(0L, gate.bytesRead)
        } finally {
            gate.cancel()
            priority.endForeground()
            worker.finish()
        }
    }

    private class Worker<T>(action: () -> T) {
        private val completion = CompletableFuture<T>()
        val thread = Thread {
            try {
                completion.complete(action())
            } catch (failure: Throwable) {
                completion.completeExceptionally(failure)
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun result(): T = completion.get(5, TimeUnit.SECONDS)

        fun awaitWaiting(allowTimedWait: Boolean = false) {
            // Observe the actual Object.wait barrier, not an arbitrary sleep or scheduling delay.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (true) {
                val state = thread.state
                if (state == Thread.State.WAITING || allowTimedWait && state == Thread.State.TIMED_WAITING) return
                if (completion.isDone) {
                    result()
                    fail("Worker completed instead of waiting")
                }
                check(System.nanoTime() < deadline) { "Worker did not enter gate wait" }
                Thread.yield()
            }
        }

        fun assertInterrupted() {
            try {
                result()
                fail("Expected InterruptedIOException")
            } catch (failure: ExecutionException) {
                assertTrue(failure.cause is InterruptedIOException)
            }
        }

        fun finish() {
            thread.join(5_000)
            assertTrue("Worker did not finish", !thread.isAlive)
        }
    }
}

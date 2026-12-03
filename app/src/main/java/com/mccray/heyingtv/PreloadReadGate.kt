package com.mccray.heyingtv

import androidx.media3.common.DataReader
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.common.util.UnstableApi
import java.io.InterruptedIOException

/** A shared, interruptible background-input budget. Only loader workers may call open/read. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PreloadReadGate(private val maxBytes: Long, private val networkIdle: (() -> Boolean)? = null) {
    private val monitor = Object()
    private var allowed = false
    @Volatile var promoted = false
        private set
    private var cancelled = false
    private var consumed = 0L
    private var reserved = 0L

    init {
        require(maxBytes >= 0)
    }

    val bytesRead: Long
        get() = synchronized(monitor) { consumed }

    val budgetReached: Boolean
        get() = synchronized(monitor) { consumed >= maxBytes }

    fun setAllowed(value: Boolean) {
        synchronized(monitor) {
            if (allowed == value) return
            allowed = value
            monitor.notifyAll()
        }
    }

    /** Permanently removes throttling and freezes the background byte counter. */
    fun promote() {
        synchronized(monitor) {
            promoted = true
            monitor.notifyAll()
        }
    }

    /** Terminal: wakes gate waiters. The owning loader must also cancel any in-flight network I/O. */
    fun cancel() {
        synchronized(monitor) {
            cancelled = true
            monitor.notifyAll()
        }
    }

    fun wrap(upstream: DataSource.Factory): DataSource.Factory = DataSource.Factory {
        val source = upstream.createDataSource()
        object : DataSource by source {
            override fun open(dataSpec: DataSpec): Long {
                awaitOpen()
                val result = source.open(dataSpec)
                synchronized(monitor) { checkInterruptedOrCancelled() }
                return result
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                this@PreloadReadGate.read(source, buffer, offset, length)
        }
    }

    internal fun awaitOpen() {
        synchronized(monitor) {
            awaitPermission()
        }
    }

    /** The foreground interrupted a disk write. Only the warm worker waits. */
    internal fun awaitRetry() {
        synchronized(monitor) {
            checkInterruptedOrCancelled()
            if (allowed && !promoted) waitForChange(250)
        }
    }

    /** Kept separate from DataSource so the concurrency contract is JVM-testable without Android. */
    internal fun read(source: DataReader, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val reservation = synchronized(monitor) {
            awaitPermission()
            if (promoted) {
                0
            } else {
                minOf(length.toLong(), MAX_READ_BYTES.toLong(), maxBytes - consumed - reserved)
                    .toInt().also { reserved += it }
            }
        }
        var count = 0
        try {
            // No gate lock is held across upstream I/O, including after promotion.
            count = source.read(buffer, offset, if (reservation == 0) length else reservation)
        } finally {
            if (reservation != 0) {
                synchronized(monitor) {
                    reserved -= reservation
                    if (!promoted && count > 0) consumed += count
                    monitor.notifyAll()
                }
            }
        }
        synchronized(monitor) { checkInterruptedOrCancelled() }
        return count
    }

    // Both helpers below require monitor. Reservations prevent concurrent requests overspending.
    private fun awaitPermission() {
        while (true) {
            checkInterruptedOrCancelled()
            if (promoted) return
            if (allowed && consumed + reserved < maxBytes) {
                if (networkIdle?.invoke() != false) return
                waitForChange(250)
            } else waitForChange()
        }
    }

    private fun waitForChange(millis: Long = 0) {
        try {
            monitor.wait(millis)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Preload worker interrupted").apply { initCause(interrupted) }
        }
    }

    private fun checkInterruptedOrCancelled() {
        if (cancelled || Thread.currentThread().isInterrupted) {
            throw InterruptedIOException("Preload cancelled or interrupted")
        }
    }

    private companion object {
        const val MAX_READ_BYTES = 64 * 1024
    }
}

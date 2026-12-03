package com.mccray.heyingtv

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

/** A foreground miss cancels the single speculative disk transfer, never waits for it. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackIoPriority(private val nowMs: () -> Long) {
    private var foregroundReads = 0
    private var resumeAt = Long.MIN_VALUE
    private var cancelSpeculation: (() -> Unit)? = null

    val idle: Boolean
        @Synchronized get() = foregroundReads == 0 && nowMs() >= resumeAt

    fun playbackNetwork(upstream: DataSource.Factory, isForeground: () -> Boolean): DataSource.Factory =
        DataSource.Factory {
            val source = upstream.createDataSource()
            object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long = prioritize(isForeground) { source.open(dataSpec) }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    prioritize(isForeground) { source.read(buffer, offset, length) }
            }
        }

    private inline fun <T> prioritize(isForeground: () -> Boolean, read: () -> T): T {
        if (!isForeground()) return read()
        beginForeground()
        try {
            return read()
        } finally {
            endForeground()
        }
    }

    fun beginForeground() {
        val cancel = synchronized(this) {
            foregroundReads++
            cancelSpeculation.also { cancelSpeculation = null }
        }
        cancel?.invoke()
    }

    @Synchronized
    fun endForeground() {
        foregroundReads--
        // An open Media3 stream can be idle between reads; only actual I/O has priority.
        if (foregroundReads == 0) resumeAt = nowMs() + 250
    }

    @Synchronized
    fun beginSpeculation(cancel: () -> Unit): Boolean {
        if (!idle) return false
        cancelSpeculation = cancel
        return true
    }

    @Synchronized
    fun endSpeculation() {
        cancelSpeculation = null
    }
}

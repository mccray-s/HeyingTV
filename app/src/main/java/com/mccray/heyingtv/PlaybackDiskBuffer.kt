package com.mccray.heyingtv

import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mp4.Mp4Extractor
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request

internal enum class PlaybackDiskStatus { Off, Unsupported, Available, Unavailable }

internal data class PlaybackCacheInfo(
    val disk: PlaybackDiskWindow,
    val status: PlaybackDiskStatus,
    val positionMs: Long,
    val memoryEndMs: Long,
    val next: NextEpisodeWarmth,
)

internal data class PlaybackDiskWindow(
    val bytes: Long = 0,
    val endMs: Long = 0,
    val startMs: Long = 0,
    val seamMs: Long = 0,
) {
    fun endFor(positionMs: Long, memoryEndMs: Long): Long {
        val frontier = maxOf(positionMs, memoryEndMs)
        return if (positionMs >= startMs && frontier >= seamMs && endMs > frontier) endMs else 0
    }
}

/** A session owns one opaque key. On handoff the same window becomes the next foreground window. */
@UnstableApi
internal class PlaybackDiskBuffer(
    client: EmbyClient,
    stream: EmbyStream,
    private val cache: PlaybackDiskCache,
    private val limit: Long,
    initiallyWarming: Boolean = false,
) {
    private val mediaUrl = stream.url
    private val uri = Uri.parse(mediaUrl.toString())
    private val key = PlaybackDiskCache.WindowPrefix + UUID.randomUUID()
    private val transport = PlaybackRangeTransport(stream.url, client.mediaClientFor(stream))
    private val upstream = cache.ioPriority.playbackNetwork(OkHttpDataSource.Factory(transport.playback)) { !warming }
    private val ordinary = OkHttpDataSource.Factory(client.mediaClientFor(stream))
    private val active = AtomicReference<Fill?>()
    // One writer lane, so the same small copy buffer can be reused for every span.
    private val scratch by lazy { ByteArray(CacheWriter.DEFAULT_BUFFER_SIZE_BYTES) }
    @Volatile private var index: SeekMap? = null
    @Volatile private var closed = false
    @Volatile private var diskFailed = false
    @Volatile private var prefetchRejected = false
    @Volatile private var nextWriteAt = 0L
    @Volatile private var warming = initiallyWarming
    @Volatile private var warmAllowed = false
    @Volatile private var snapshot = PlaybackDiskWindow()
    private var mp4Proof: PlaybackMp4Coverage? = null
    private var mp4IndexDone = false
    private var mp4ProbeFailures = 0
    private var nextMp4ProbeAt = 0L
    private var work: Job? = null
    @Volatile private var demand: Demand? = null

    private data class Demand(
        val positionMs: Long, val memoryEndMs: Long, val durationMs: Long,
        val usefulEndMs: Long, val landingMs: Long?, val nextReserve: Long,
        val mayLoad: Boolean, val paused: Boolean, val updatedAt: Long,
    )

    val window: PlaybackDiskWindow get() = if (closed || !transport.usable) PlaybackDiskWindow() else snapshot
    val canReserve: Boolean get() = !closed && !diskFailed && !prefetchRejected && transport.usable

    init { cache.retainWindow(key) }

    fun seekMap(map: SeekMap) { index = map }

    fun foreground(): DataSource.Factory = routed { PlaybackInput() }

    fun warmInput(gate: PreloadReadGate, budget: Long): DataSource.Factory = routed { WarmInput(gate, budget) }

    private fun routed(media: () -> DataSource): DataSource.Factory = DataSource.Factory {
        object : RoutedInput() {
            override fun open(dataSpec: DataSpec): Long = bind(
                if (dataSpec.uri == this@PlaybackDiskBuffer.uri && dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET && dataSpec.httpBody == null)
                    media() else ordinary.createDataSource(), dataSpec,
            )
        }
    }

    fun setWarmAllowed(allowed: Boolean) {
        warmAllowed = allowed
        if (!allowed) active.get()?.cancel()
    }

    fun promote() {
        warming = false
        active.get()?.cancel()
    }

    @Synchronized
    fun pause(forSeek: Boolean = false) {
        demand = null
        work?.cancel()
        active.get()?.cancel()
        if (forSeek) snapshot = PlaybackDiskWindow(bytes = snapshot.bytes)
    }

    fun close() {
        if (closed) return
        closed = true
        pause()
        cache.discardWindow(key)
    }

    @Synchronized
    fun tick(scope: CoroutineScope, positionMs: Long, memoryEndMs: Long, durationMs: Long,
        usefulEndMs: Long, landingMs: Long?, nextReserve: Long, mayLoad: Boolean, paused: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val previous = demand
        if (!mayLoad || previous != null && previous.paused != paused) pause()
        demand = Demand(positionMs, memoryEndMs, durationMs, usefulEndMs, landingMs,
            nextReserve, mayLoad, paused, now)
        if (closed || diskFailed || !transport.usable || work?.isCompleted == false) return
        if (paused && now < nextWriteAt) return
        if (index == null || transport.length == null) return
        work = scope.launch(Dispatchers.IO) {
            try {
                // One owned worker, no per-tick queue and no parallel HTTP blocks. Release the
                // global lane after each block so startup warming and cleanup can make progress.
                pumpPlaybackReadAhead {
                    if (!isActive || closed || !transport.usable) return@pumpPlaybackReadAhead false
                    val current = demand ?: return@pumpPlaybackReadAhead false
                    val positionMs = current.positionMs
                    val memoryEndMs = current.memoryEndMs
                    val durationMs = current.durationMs
                    val usefulEndMs = current.usefulEndMs
                    val landingMs = current.landingMs
                    val nextReserve = current.nextReserve
                    val paused = current.paused
                    val seekMap = index ?: return@pumpPlaybackReadAhead false
                    val length = transport.length ?: return@pumpPlaybackReadAhead false
                    fun permitted(): Boolean {
                        val latest = demand ?: return false
                        return isActive && !closed && latest.mayLoad &&
                            latest.paused == paused && latest.durationMs == durationMs &&
                            latest.nextReserve == nextReserve && latest.landingMs == landingMs &&
                            latest.usefulEndMs == usefulEndMs &&
                            SystemClock.elapsedRealtime() - latest.updatedAt <= DemandFreshMs
                    }
                    var filled = false
                    cache.writeAhead {
                        if (!isActive || closed) return@writeAhead
                        cache.acquireWindow(limit).use { lease ->
                            val storage = lease.storage
                            val budget = (lease.limit - nextReserve).coerceAtLeast(0)
                            val mayWrite = permitted() && !prefetchRejected && cache.ioPriority.idle &&
                                SystemClock.elapsedRealtime() >= nextWriteAt && (!paused || cache.hasIdleMemory())
                            val bytesOnDisk = storage.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong())
                            val mp4 = if (seekMap is Mp4Extractor) {
                                mp4Coverage(storage, length, mayWrite && bytesOnDisk > 0, ::permitted)
                            } else null
                            fun plan(position: Long, frontier: Long, stop: Long, bytes: Long): PlaybackByteWindow? =
                                mp4?.readAhead(maxOf(position, frontier), stop, bytes)
                                    ?: playbackReadAheadWindow(seekMap, position, frontier, durationMs, stop, length, bytes)
                            val ordinaryTarget = plan(positionMs, memoryEndMs, usefulEndMs, budget)
                            val landing = landingMs?.let { ms ->
                                plan(ms, ms, minOf(durationMs, ms + LandingAheadMs), minOf(budget, LandingBytes))
                            }
                            val landingGap = landing?.let { firstGap(storage, it) }
                            val target = if (landingGap != null) landing else ordinaryTarget
                            val gap = landingGap ?: ordinaryTarget?.let { firstGap(storage, it) }
                            val requested = if (mayWrite && target != null && gap != null) {
                                val count = minOf(Chunk, gap.end - gap.start, budget)
                                // Small transfers are useful at a hole, a skip landing or the actual tail,
                                // but not at every moving boundary of a budget-limited window.
                                val hasTail = usefulEndMs == durationMs && target.end - target.start < budget
                                if (landingGap != null || gap.start == target.start || gap.end < target.end ||
                                    hasTail || count >= MinRefillBytes) count else 0L
                            } else 0L
                            var bytes = bytesOnDisk
                            val trimTo = budget - requested
                            if (bytes > trimTo) {
                                fun seekByte(ms: Long) =
                                    seekMap.getSeekPoints(ms.coerceIn(0, durationMs) * 1_000).first.position.coerceAtLeast(0)
                                val keepFrom = minOf((seekByte(positionMs) - Chunk).coerceAtLeast(0),
                                    ordinaryTarget?.start ?: Long.MAX_VALUE)
                                val spans = storage.getCachedSpans(key)
                                for (span in spans) {
                                    if (!permitted() || bytes <= trimTo || span.position + span.length > keepFrom) break
                                    storage.removeSpan(span)
                                    bytes -= span.length
                                }
                                if (bytes > trimTo) {
                                    val seam = ordinaryTarget?.start ?: seekByte(maxOf(positionMs, memoryEndMs))
                                    if (landingGap != null && requested > 0 && landing != null) {
                                        val unused = playbackCreditsEvictionWindow(seam, ordinaryTarget?.end ?: seekByte(usefulEndMs),
                                            landing, Chunk)
                                        if (unused != null) for (span in spans.descendingSet()) {
                                            if (!permitted() || bytes <= trimTo || span.position < unused.start) break
                                            if (span.position + span.length > unused.end) continue
                                            storage.removeSpan(span)
                                            bytes -= span.length
                                        }
                                    }
                                    val farFrom = if (requested > 0 && landingGap == null && gap != null) gap.end
                                        else maxOf(ordinaryTarget?.end ?: seam, landing?.end ?: 0)
                                    // A full window from before a backward seek must not block the new hole.
                                    // Give up the farthest data first, not the foreground seam or the skip landing.
                                    for (span in spans.descendingSet()) {
                                        val end = span.position + span.length
                                        if (!permitted() || bytes <= trimTo || end <= farFrom || span.position < seam) break
                                        if (landing != null && span.position < landing.end && end > landing.start) continue
                                        storage.removeSpan(span)
                                        bytes -= span.length
                                    }
                                }
                            }
                            try {
                                if (permitted() && requested > 0 && gap != null && bytes < budget) {
                                    filled = fill(lease, gap.start, minOf(requested, budget - bytes), ::permitted)
                                    if (!filled) nextWriteAt = SystemClock.elapsedRealtime() + RetryDelayMs
                                } else if (paused) {
                                    nextWriteAt = SystemClock.elapsedRealtime() + IdleRetryMs
                                }
                            } finally {
                                val publication = demand
                                if (isActive && publication != null && transport.usable) {
                                    val frontier = maxOf(publication.positionMs, publication.memoryEndMs)
                                    val cachedLength = { from: Long, count: Long -> storage.getCachedLength(key, from, count) }
                                    val end = (mp4?.bufferedEndMs(frontier, cachedLength)
                                        ?: playbackDiskEndMs(seekMap, publication.positionMs, publication.memoryEndMs,
                                            publication.durationMs, cachedLength)).coerceAtMost(publication.durationMs)
                                    val updated = PlaybackDiskWindow(storage.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong()),
                                        end.takeIf { it > frontier } ?: 0, publication.positionMs, frontier)
                                    synchronized(this@PlaybackDiskBuffer) {
                                        if (isActive && demand === publication && transport.usable) snapshot = updated
                                    }
                                }
                            }
                        }
                    }
                    filled && permitted()
                }
            } catch (_: WindowPaused) {
                // Pause/seek only cancels this window's I/O.
            } catch (_: Cache.CacheException) {
                diskFailed = true
            } catch (error: IOException) {
                when {
                    error.hasCause<PlaybackRangeChanged>() -> {
                        snapshot = PlaybackDiskWindow()
                        cache.discardWindow(key)
                    }
                    error.hasCause<PlaybackPrefetchRejected>() -> prefetchRejected = true
                    isActive -> nextWriteAt = SystemClock.elapsedRealtime() + RetryDelayMs
                }
            } catch (_: SQLiteException) {
                diskFailed = true
            } catch (_: SecurityException) {
                diskFailed = true
            }
        }
    }

    /** Only the ordinary MP4 extractor needs a second look at the bounded metadata, not the video payload. */
    private fun mp4Coverage(storage: Cache, length: Long, mayProbe: Boolean, permitted: () -> Boolean): PlaybackMp4Coverage? {
        if (mp4IndexDone || !mayProbe || SystemClock.elapsedRealtime() < nextMp4ProbeAt) return mp4Proof
        // Insufficient heap headroom is temporary, not an unsupported MP4 layout.
        val heap = Runtime.getRuntime()
        val headroom = heap.maxMemory() - (heap.totalMemory() - heap.freeMemory())
        if (headroom < PlaybackMp4HeapLimit + 16L * 1024 * 1024) return mp4Proof
        try {
            val tables = speculate(PlaybackMp4MetadataReadLimit, permitted) { calls ->
                readPlaybackMp4Tables(length) { position, count ->
                    if (closed || !permitted()) throw WindowPaused()
                    val bytes = ByteArray(count)
                    if (storage.isCached(key, position, count.toLong())) {
                        val input = reader(storage, null)
                        try {
                            input.open(DataSpec.Builder().setUri(uri).setPosition(position).setLength(count.toLong()).build())
                            var received = 0
                            while (received < count) {
                                if (!permitted()) throw WindowPaused()
                                val read = input.read(bytes, received, minOf(count - received, scratch.size))
                                if (read == C.RESULT_END_OF_INPUT) throw EOFException()
                                received += read
                            }
                        } finally {
                            input.close()
                        }
                    } else {
                        val request = Request.Builder().url(mediaUrl)
                            .header("Range", "bytes=$position-${position + count - 1}").build()
                        calls.newCall(request).execute().use { response ->
                            val body = response.body ?: throw EOFException()
                            val input = body.byteStream()
                            var received = 0
                            while (received < count) {
                                if (!permitted()) throw WindowPaused()
                                val read = input.read(bytes, received, minOf(count - received, scratch.size))
                                if (read == -1) throw EOFException()
                                received += read
                            }
                        }
                    }
                    bytes
                }
            }
            mp4Proof = tables?.let { buildPlaybackMp4Coverage(it, length) }
            mp4IndexDone = true
        } catch (error: IOException) {
            if (error is WindowPaused || error.hasCause<PlaybackRangeChanged>()) throw error
            mp4IndexDone = ++mp4ProbeFailures >= 2
            nextMp4ProbeAt = SystemClock.elapsedRealtime() + RetryDelayMs
        }
        return mp4Proof
    }

    private fun firstGap(storage: Cache, window: PlaybackByteWindow): PlaybackByteWindow? {
        val cached = storage.getCachedLength(key, window.start, window.end - window.start)
        val start = window.start + cached.coerceAtLeast(0)
        if (start == window.end) return null
        val hole = if (cached < 0) cached else storage.getCachedLength(key, start, window.end - start)
        return PlaybackByteWindow(start, start - hole)
    }

    // Caller holds the write lane. No URL from a redirect may become CacheDataSource metadata.
    private fun fill(lease: PlaybackDiskCache.WindowLease, position: Long, count: Long, permitted: () -> Boolean): Boolean {
        if (!lease.makeRoom(count)) return false
        speculate(count, permitted) { calls ->
            val guarded = OkHttpDataSource.Factory(calls)
            val writer = CacheDataSource.Factory().setCache(lease.storage).setCacheKeyFactory { key }
                .setUpstreamDataSourceFactory {
                    val source = guarded.createDataSource()
                    object : DataSource by source { override fun getUri(): Uri = this@PlaybackDiskBuffer.uri }
                }.createDataSource()
            val spec = DataSpec.Builder().setUri(uri).setPosition(position).setLength(count).build()
            try {
                // CacheWriter retries failed bounded requests without a length. Never do that
                // for speculative reads: the upstream must validate this exact block.
                writer.open(spec)
                var left = count
                while (left > 0) {
                    if (!permitted()) throw WindowPaused()
                    val received = writer.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                    if (received == C.RESULT_END_OF_INPUT) throw EOFException()
                    left -= received
                }
            } finally {
                writer.close()
            }
        }
        return true
    }

    /** Only called in the one writer lane. Cancellation targets the exact speculative HTTP call. */
    private inline fun <T> speculate(maxBytes: Long, permitted: () -> Boolean,
        block: (PlaybackRangeTransport.Background) -> T,
    ): T {
        val task = Fill(transport.background(maxBytes))
        active.set(task)
        try {
            if (closed || !permitted() || !cache.ioPriority.beginSpeculation(task::cancel)) throw WindowPaused()
            try {
                return block(task.calls)
            } finally {
                cache.ioPriority.endSpeculation()
            }
        } catch (error: IOException) {
            if (task.cancelled) throw WindowPaused()
            throw error
        } finally {
            active.compareAndSet(task, null)
            task.cancel()
        }
    }

    private inline fun <reified T : IOException> IOException.hasCause(): Boolean =
        generateSequence(this as Throwable) { it.cause }.take(32).any { it is T }

    private class WindowPaused : InterruptedIOException()

    private class Fill(val calls: PlaybackRangeTransport.Background) {
        @Volatile var cancelled = false
            private set
        fun cancel() { cancelled = true; calls.cancel() }
    }

    private open class RoutedInput : DataSource {
        private val listeners = ArrayList<TransferListener>()
        protected var input: DataSource? = null
            private set

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            input?.addTransferListener(transferListener)
        }

        protected fun bind(source: DataSource, spec: DataSpec): Long {
            input = source
            for (listener in listeners) source.addTransferListener(listener)
            return source.open(spec)
        }

        override fun open(dataSpec: DataSpec): Long = error("Missing data source")
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = checkNotNull(input).read(buffer, offset, length)
        override fun getUri() = input?.uri
        override fun getResponseHeaders() = input?.responseHeaders.orEmpty()
        override fun close() {
            val source = input
            input = null
            source?.close()
        }
    }

    private fun reader(storage: Cache, network: DataSource.Factory?): DataSource =
        CacheDataSource.Factory().setCache(storage).setCacheKeyFactory { key }
            .setCacheWriteDataSinkFactory(null).setUpstreamDataSourceFactory(network).createDataSource()

    private inner class PlaybackInput : RoutedInput() {
        private var lease: PlaybackDiskCache.WindowLease? = null

        override fun open(dataSpec: DataSpec): Long {
            val held = if (!closed && transport.usable) try {
                cache.acquireWindow(limit)
            } catch (_: IOException) {
                null
            } catch (_: SQLiteException) {
                null
            } catch (_: SecurityException) {
                null
            } else null
            lease = held
            return bind(if (held != null) reader(held.storage, upstream) else upstream.createDataSource(), dataSpec)
        }

        override fun close() {
            try { super.close() } finally { lease?.close(); lease = null }
        }
    }

    /** Media3's preparer reads its real headers and selected startup samples from committed spans. */
    private inner class WarmInput(private val gate: PreloadReadGate, private val budget: Long) : RoutedInput() {
        private var original: DataSpec? = null
        private var delivered = 0L
        private var lease: PlaybackDiskCache.WindowLease? = null
        private var block = false
        private var total = C.LENGTH_UNSET.toLong()

        override fun open(dataSpec: DataSpec): Long {
            original = dataSpec
            delivered = 0
            total = dataSpec.length
            val opened = openNext()
            return if (block) total else opened
        }

        private fun openNext(): Long {
            val spec = checkNotNull(original).subrange(delivered)
            while (warming) {
                gate.awaitOpen()
                if (!warming) break
                val held = lease ?: try {
                    cache.acquireWindow(limit).also { lease = it }
                } catch (error: SQLiteException) {
                    throw IOException("Unable to prepare disk window", error)
                } catch (error: SecurityException) {
                    throw IOException("Unable to prepare disk window", error)
                }
                val count = try {
                    cache.writeAhead {
                        if (!warming || !warmAllowed || closed) throw WindowPaused()
                        val resourceEnd = transport.length ?: Long.MAX_VALUE
                        val length = minOf(Chunk, resourceEnd - spec.position,
                            if (spec.length == C.LENGTH_UNSET.toLong()) Chunk else spec.length)
                        if (length <= 0) return@writeAhead 0L
                        val cached = held.storage.getCachedLength(key, spec.position, length)
                        if (cached > 0) return@writeAhead cached
                        val used = held.storage.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong())
                        val requested = minOf(-cached, budget - used)
                        if (requested <= 0 || !transport.usable) throw IOException("Disk startup window unavailable")
                        try {
                            fill(held, spec.position, requested) { warming && warmAllowed }
                        } finally {
                            snapshot = PlaybackDiskWindow(held.storage.getCachedBytes(key, 0, C.LENGTH_UNSET.toLong()))
                        }
                        val committed = held.storage.getCachedLength(key, spec.position, requested)
                        if (committed <= 0) throw IOException("Disk startup window unavailable")
                        committed
                    }
                } catch (interrupted: WindowPaused) {
                    if (closed || Thread.currentThread().isInterrupted) throw interrupted
                    gate.awaitRetry()
                    continue
                }
                transport.length?.let { resourceEnd ->
                    val from = checkNotNull(original).position
                    val remainder = (resourceEnd - from).coerceAtLeast(0)
                    total = if (total == C.LENGTH_UNSET.toLong()) remainder else minOf(total, remainder)
                }
                block = true
                return if (count > 0) bind(reader(held.storage, null), spec.subrange(0, count)) else 0
            }
            block = false
            return bind(PlaybackInput(), spec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            while (total == C.LENGTH_UNSET.toLong() || delivered < total) {
                val count = input?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
                if (count != C.RESULT_END_OF_INPUT) {
                    delivered += count
                    return count
                }
                if (!block) return C.RESULT_END_OF_INPUT
                super.close()
                if (openNext() == 0L) return C.RESULT_END_OF_INPUT
            }
            return C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri = this@PlaybackDiskBuffer.uri
        override fun close() {
            try { super.close() } finally { lease?.close(); lease = null; original = null }
        }
    }

    private companion object {
        const val Chunk = 4L * 1024 * 1024
        const val MinRefillBytes = 768L * 1024
        const val LandingAheadMs = 12_000L
        const val LandingBytes = Chunk * 2
        const val IdleRetryMs = 1_500L
        const val RetryDelayMs = 4_000L
        const val DemandFreshMs = 2_500L
    }
}

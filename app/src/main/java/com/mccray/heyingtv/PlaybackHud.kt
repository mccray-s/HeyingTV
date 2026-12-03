package com.mccray.heyingtv

import android.net.Uri
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal data class PlaybackHudPreferences(
    val resolution: Boolean = false,
    val dynamicRange: Boolean = false,
    val playbackRate: Boolean = false,
    val clock: Boolean = false,
    val network: Boolean = false,
    val cpu: Boolean = false,
) {
    val any: Boolean get() = resolution || dynamicRange || playbackRate || clock || network || cpu
}

internal enum class PlaybackHudRange { Sdr, Hlg, HdrPq, Hdr10, Hdr10BaseLayer, DolbyVision }

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playbackHudRange(video: Format?, hdr10BaseLayer: Boolean): PlaybackHudRange? {
    if (hdr10BaseLayer) return PlaybackHudRange.Hdr10BaseLayer
    if (video?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return PlaybackHudRange.DolbyVision
    val color = video?.colorInfo ?: return null
    return when (color.colorTransfer) {
        C.COLOR_TRANSFER_SDR -> PlaybackHudRange.Sdr
        C.COLOR_TRANSFER_HLG -> PlaybackHudRange.Hlg
        C.COLOR_TRANSFER_ST2084 -> if (color.colorSpace == C.COLOR_SPACE_BT2020 && color.hdrStaticInfo != null) {
            PlaybackHudRange.Hdr10
        } else PlaybackHudRange.HdrPq
        else -> null
    }
}

internal class PlaybackDownloadMeter {
    @Volatile var enabled = false
    private val received = AtomicLong()
    val bytes: Long get() = received.get()
    fun record(count: Int) { received.addAndGet(count.toLong()) }
}

/** Counts only real upstream reads made by the current media source, not local reads or a warm episode. */
@UnstableApi
internal class PlaybackHudTransfer(
    private val meter: PlaybackDownloadMeter,
    private val mediaUri: Uri,
    private val hls: Boolean,
    private val subtitleUris: Set<Uri>,
    private val gate: PreloadReadGate?,
) : TransferListener {
    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork && meter.enabled && (gate == null || gate.promoted) &&
            (dataSpec.uri == mediaUri || hls && dataSpec.uri !in subtitleUris)) {
            meter.record(bytesTransferred)
        }
    }
}

private const val HudSampleMs = 2_000L
internal const val PlaybackHudCpuSamples = 30

@Stable
internal class PlaybackHudTelemetry {
    var clockMillis by mutableStateOf<Long?>(null)
        internal set
    var networkBytesPerSecond by mutableStateOf<Long?>(null)
        internal set
    private val samples = mutableStateListOf<Int>()
    val cpuHistory: List<Int> get() = samples.toList()

    fun appendCpu(percent: Int) {
        if (samples.size == PlaybackHudCpuSamples) samples.removeAt(0)
        samples.add(percent)
    }

    fun clearCpu() = samples.clear()
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberPlaybackHudTelemetry(
    session: PlaybackSession,
    clock: Boolean,
    network: Boolean,
    cpu: Boolean,
): PlaybackHudTelemetry {
    val values = remember(session) { PlaybackHudTelemetry() }
    if (clock) LaunchedEffect(values) {
        while (true) {
            val now = System.currentTimeMillis()
            values.clockMillis = now
            delay(60_000 - Math.floorMod(now, 60_000L))
        }
    }
    if (network) LaunchedEffect(values) {
        val meter = session.hudDownload
        meter.enabled = true
        try {
            var bytes = meter.bytes
            var at = SystemClock.elapsedRealtime()
            while (true) {
                delay(HudSampleMs)
                val next = meter.bytes
                val now = SystemClock.elapsedRealtime()
                values.networkBytesPerSecond = playbackHudDownloadRate(next - bytes, now - at)
                at = now
                bytes = next
            }
        } finally {
            meter.enabled = false
            values.networkBytesPerSecond = null
        }
    }
    if (cpu) LaunchedEffect(values) {
        val cores = Runtime.getRuntime().availableProcessors()
        try {
            var at = SystemClock.elapsedRealtime()
            var elapsedCpu = Process.getElapsedCpuTime()
            while (true) {
                delay(HudSampleMs)
                val now = SystemClock.elapsedRealtime()
                val next = Process.getElapsedCpuTime()
                playbackHudCpuPercent(next - elapsedCpu, now - at, cores)?.let(values::appendCpu)
                at = now
                elapsedCpu = next
            }
        } finally {
            values.clearCpu()
        }
    }
    return values
}

internal fun playbackHudCpuPercent(processMs: Long, elapsedMs: Long, cores: Int): Int? =
    if (processMs < 0 || elapsedMs <= 0 || cores <= 0) null
    else (100.0 * processMs / elapsedMs / cores).coerceAtMost(100.0).roundToInt()

internal fun playbackHudDownloadRate(bytes: Long, elapsedMs: Long): Long? =
    if (bytes < 0 || elapsedMs <= 0) null else (bytes * 1_000.0 / elapsedMs).toLong()

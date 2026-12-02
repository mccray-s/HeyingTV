package com.mccray.heyingtv

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/** Only observed renderer/sink information; never infer physical HDR or receiver output. */
@UnstableApi
internal class PlayerDiagnostics : AnalyticsListener {
    var video by mutableStateOf<Format?>(null)
        private set
    var audio by mutableStateOf<Format?>(null)
        private set
    var decoder by mutableStateOf<String?>(null)
        private set
    var hardware by mutableStateOf<Boolean?>(null)
        private set
    var audioTrack by mutableStateOf<AudioSink.AudioTrackConfig?>(null)
        private set
    var firstFrameMs by mutableStateOf<Long?>(null)
        private set
    var rebufferCount by mutableStateOf(0)
        private set
    var rebufferMs by mutableStateOf(0L)
        private set
    var droppedFrames by mutableStateOf(0)
        private set
    private var preparedAt = 0L
    private var seeking = false
    private var rendered = false
    private var bufferingSince: Long? = null
    private var completedBufferingMs = 0L
    private var counters: DecoderCounters? = null
    private var completedDrops = 0

    override fun onVideoInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) { video = format }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) { audio = format }

    override fun onVideoDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        decoder = diagnosticToken(decoderName)
        hardware = if (Build.VERSION.SDK_INT >= 29) {
            MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
                .firstOrNull { it.name == decoderName }?.isHardwareAccelerated
        } else null
    }

    override fun onAudioTrackInitialized(
        eventTime: AnalyticsListener.EventTime,
        audioTrackConfig: AudioSink.AudioTrackConfig,
    ) { audioTrack = audioTrackConfig }


    override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        counters = decoderCounters
    }

    override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        decoderCounters.ensureUpdated()
        completedDrops += decoderCounters.droppedBufferCount
        counters = null
        refresh()
    }

    fun begin() { preparedAt = SystemClock.elapsedRealtime() }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            seeking = true
            finishBuffering(SystemClock.elapsedRealtime())
        }
    }

    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (!rendered) {
            rendered = true
            firstFrameMs = (renderTimeMs - preparedAt).coerceAtLeast(0)
        }
    }

    override fun onEvents(player: Player, events: AnalyticsListener.Events) {
        val now = SystemClock.elapsedRealtime()
        // Initial loading, paused buffering, and explicit seek buffering are not stalls.
        if (player.playbackState == Player.STATE_READY) seeking = false
        val shouldCount = rendered && player.playWhenReady && !seeking &&
            player.playbackState == Player.STATE_BUFFERING
        if (shouldCount && bufferingSince == null) {
            bufferingSince = now
            rebufferCount++
        } else if (!shouldCount) finishBuffering(now)
        refresh()
    }

    private fun finishBuffering(now: Long) {
        bufferingSince?.let { completedBufferingMs += now - it }
        bufferingSince = null
    }

    fun refresh() {
        counters?.ensureUpdated()
        droppedFrames = completedDrops + (counters?.droppedBufferCount ?: 0)
        rebufferMs = completedBufferingMs +
            (bufferingSince?.let { SystemClock.elapsedRealtime() - it } ?: 0)
    }
}

internal fun diagnosticToken(value: String?): String {
    if (value.isNullOrEmpty()) return "—"
    val mime = (value.startsWith("video/") || value.startsWith("audio/") ||
        value.startsWith("application/")) && value.count { it == '/' } == 1
    if (value.any { !it.isLetterOrDigit() && it !in "._-+," && !(mime && it == '/') }) return "—"
    return value.take(100)
}

@UnstableApi
internal fun videoDescription(context: Context, format: Format?): String {
    if (format == null) return "—"
    val size = if (format.width > 0 && format.height > 0) "${format.width} × ${format.height}" else "—"
    val fps = if (format.frameRate > 0) "${format.frameRate} fps" else "—"
    val transfer = when (format.colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> context.getString(R.string.playback_signal_pq)
        C.COLOR_TRANSFER_HLG -> context.getString(R.string.playback_signal_hlg)
        C.COLOR_TRANSFER_SDR -> context.getString(R.string.playback_signal_sdr)
        else -> context.getString(R.string.playback_signal_unknown)
    }
    return "${diagnosticToken(format.sampleMimeType)} · ${diagnosticToken(format.codecs)}\n$size · $fps · $transfer"
}

@UnstableApi
internal fun audioDescription(format: Format?): String = if (format == null) "—" else
    "${diagnosticToken(format.sampleMimeType)} · ${format.channelCount.takeIf { it > 0 } ?: "—"} ch · ${format.sampleRate.takeIf { it > 0 } ?: "—"} Hz"

@UnstableApi
internal fun audioOutputDescription(context: Context, config: AudioSink.AudioTrackConfig?): String {
    if (config == null) return context.getString(R.string.playback_sink_unknown)
    val mode = when {
        Util.isEncodingLinearPcm(config.encoding) -> context.getString(R.string.playback_sink_pcm)
        config.offload -> context.getString(R.string.playback_sink_offload)
        else -> context.getString(R.string.playback_sink_encoded)
    }
    return "$mode\nencoding=${config.encoding} · ${config.sampleRate} Hz · channelMask=0x${config.channelConfig.toString(16)}"
}

internal fun displayDescription(context: Context, display: Display?): String {
    if (display == null) return context.getString(R.string.playback_display_unknown)
    val mode = display.mode
    @Suppress("DEPRECATION")
    val types = if (Build.VERSION.SDK_INT >= 34) mode.supportedHdrTypes else display.hdrCapabilities.supportedHdrTypes
    val hdr = types.map {
        when (it) {
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> context.getString(R.string.playback_hdr_type, it)
        }
    }.joinToString().ifEmpty { context.getString(R.string.playback_hdr_none) }
    return context.getString(R.string.playback_display_details, mode.physicalWidth, mode.physicalHeight, mode.refreshRate.toString(), hdr)
}

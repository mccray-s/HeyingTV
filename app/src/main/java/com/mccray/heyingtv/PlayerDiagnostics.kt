package com.mccray.heyingtv

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/** Only observed renderer/sink information; never infer physical HDR or receiver output. */
@UnstableApi
internal class PlayerDiagnostics(
    private val timing: PlaybackTiming? = null,
    private val canShowFrame: () -> Boolean = { true },
    private val onAudioInitialized: () -> Unit = {},
) : AnalyticsListener {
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
    @Volatile private var hdr10BaseLayerOutput = false
    val observedHdr10BaseLayer: Boolean get() {
        val format = video
        return hdr10BaseLayerOutput && format?.sampleMimeType == MimeTypes.VIDEO_H265 &&
            format.colorInfo?.colorSpace == C.COLOR_SPACE_BT2020 && format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084
    }
    private var preparedAt = 0L
    private var seeking = false
    private var audioReconfiguring = false
    private var rendered = false
    private var framePendingPresentation = false
    private var bufferingSince: Long? = null
    private var completedBufferingMs = 0L
    private var counters: DecoderCounters? = null
    private var completedDrops = 0

    fun startupMetrics(): PlaybackStartupMetrics? = timing?.snapshot()

    fun markFrameVisibleIfReady() {
        if (framePendingPresentation && canShowFrame()) {
            framePendingPresentation = false
            timing?.markFirstFrame()
        }
    }

    fun discardHiddenFrame() { framePendingPresentation = false }

    fun noteHdr10BaseLayerOutput() { hdr10BaseLayerOutput = true }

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
        timing?.markDecoderInitialization(initializationDurationMs)
        decoder = diagnosticToken(decoderName)
        hardware = if (Build.VERSION.SDK_INT >= 29) {
            playbackCodecInfos
                .firstOrNull { it.name == decoderName }?.isHardwareAccelerated
        } else null
    }

    override fun onAudioTrackInitialized(
        eventTime: AnalyticsListener.EventTime,
        audioTrackConfig: AudioSink.AudioTrackConfig,
    ) {
        audioTrack = audioTrackConfig
        onAudioInitialized()
    }


    override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        counters = decoderCounters
    }

    override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        decoderCounters.ensureUpdated()
        completedDrops += decoderCounters.droppedBufferCount
        counters = null
        refresh()
    }

    fun begin() {
        preparedAt = SystemClock.elapsedRealtime()
        timing?.markPrepared()
    }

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
        framePendingPresentation = true
        markFrameVisibleIfReady()
    }

    fun beginAudioReconfiguration() {
        audioTrack = null
        audioReconfiguring = true
        finishBuffering(SystemClock.elapsedRealtime())
    }

    fun endAudioReconfiguration() {
        audioReconfiguring = false
    }

    override fun onEvents(player: Player, events: AnalyticsListener.Events) {
        val now = SystemClock.elapsedRealtime()
        // Initial loading, paused buffering, seeks and intentional audio reconfiguration are not stalls.
        if (player.playbackState == Player.STATE_READY) seeking = false
        val shouldCount = rendered && player.playWhenReady && !seeking && !audioReconfiguring &&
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

internal fun diagnosticToken(value: String?): String? {
    if (value.isNullOrEmpty()) return null
    val mime = (value.startsWith("video/") || value.startsWith("audio/") ||
        value.startsWith("application/")) && value.count { it == '/' } == 1
    if (value.any { !it.isLetterOrDigit() && it !in "._-+," && !(mime && it == '/') }) return null
    return value.take(100)
}

internal fun displayHdrDescription(context: Context, display: Display): String {
    val mode = display.mode
    @Suppress("DEPRECATION")
    val types = if (Build.VERSION.SDK_INT >= 34) mode.supportedHdrTypes else display.hdrCapabilities.supportedHdrTypes
    return types.joinToString {
        when (it) {
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS -> "HDR10+"
            else -> context.getString(R.string.playback_hdr_type, it)
        }
    }.ifEmpty { context.getString(R.string.playback_hdr_none) }
}

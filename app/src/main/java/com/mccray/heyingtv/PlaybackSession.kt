package com.mccray.heyingtv

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PlaybackReportFailure { Authentication, Network }

private data class ReportPosition(
    val position: Long,
    val paused: Boolean,
    val seekable: Boolean,
    val tracks: EmbyTrackChoice,
    val playbackRate: Float,
)

/** Main-thread, bounded serial drain; only the final report outlives the player. */
private class PlaybackReports(
    private val client: EmbyClient,
    private val stream: EmbyStream,
    private val failed: (PlaybackReportFailure) -> Unit,
) {
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private var start: ReportPosition? = null
    private var progress: Pair<ReportPosition, String>? = null
    private var terminal: ReportPosition? = null
    private var completions: MutableList<() -> Unit>? = null
    private var started = false
    private var closed = false
    private var completed = false

    init {
        scope.launch {
            try {
                for (signal in signals) {
                    start?.let {
                        start = null
                        send(EmbyReportStage.START, it, null)
                    }
                    if (closed) {
                        terminal?.let { send(EmbyReportStage.STOP, it, null) }
                        completed = true
                        val callbacks = completions
                        completions = null
                        callbacks?.forEach { it() }
                        return@launch
                    }
                    progress?.let {
                        progress = null
                        send(EmbyReportStage.PROGRESS, it.first, it.second)
                    }
                }
            } finally {
                signals.close()
                scope.cancel()
            }
        }
    }

    fun start(position: ReportPosition) {
        if (closed || started) return
        started = true
        start = position
        signals.trySend(Unit)
    }

    fun progress(position: ReportPosition, event: String) {
        if (!started || closed) return
        progress = position to event
        signals.trySend(Unit)
    }

    fun stop(position: ReportPosition, after: (() -> Unit)?) {
        if (completed) {
            after?.invoke()
            return
        }
        if (after != null) {
            val callbacks = completions ?: mutableListOf<() -> Unit>().also { completions = it }
            callbacks.add(after)
        }
        if (closed) return
        closed = true
        progress = null
        terminal = position.takeIf { started }
        signals.trySend(Unit)
    }

    private suspend fun send(stage: EmbyReportStage, position: ReportPosition, event: String?) {
        val result = withTimeoutOrNull(5_000) {
            try {
                client.report(stream, stage, position.position, position.paused, position.seekable, event, position.tracks,
                    position.playbackRate)
                null
            } catch (error: EmbyException) {
                if (error.status == 401) PlaybackReportFailure.Authentication else PlaybackReportFailure.Network
            } catch (_: IOException) {
                PlaybackReportFailure.Network
            }.let { ReportResult(it) }
        } ?: return failed(PlaybackReportFailure.Network)
        result.failure?.let(failed)
    }

    private class ReportResult(val failure: PlaybackReportFailure?)
}

/** Owned and invoked on the player application (main) thread. */
@UnstableApi
internal class PlaybackSession(
    context: Context,
    client: EmbyClient,
    private val stream: EmbyStream,
    failed: (PlaybackReportFailure) -> Unit,
) {
    val diagnostics = PlayerDiagnostics()
    val trackState = PlayerTracks(stream)
    val player: ExoPlayer
    var view: PlayerView? = null
    private val reports = PlaybackReports(client, stream, failed)
    private val clock = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private var closed = false
    private var prepared = false
    private var reporting = false
    private var waitingForInitialResume = false
    private var finalPosition: ReportPosition? = null
    private var finalCheckpoint: PlaybackCheckpoint? = null

    init {
        // Media library error logs can include authenticated request URIs.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        player = ExoPlayer.Builder(context.applicationContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(client.mediaClientFor(stream))))
            .setUsePlatformDiagnostics(false)
            .build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setSeekParameters(SeekParameters.EXACT)
                addAnalyticsListener(diagnostics)
            }
    }

    fun prepare(play: Boolean, resumeOnFirstForeground: Boolean = false) {
        if (closed || prepared) return
        prepared = true
        diagnostics.begin()
        waitingForInitialResume = !play && resumeOnFirstForeground
        trackState.prepare(player)
        val media = MediaItem.Builder().setUri(stream.url.toString()).apply {
            if (stream.hls) setMimeType(MimeTypes.APPLICATION_M3U8)
            val subtitles = trackState.mediaSubtitles()
            if (subtitles.isNotEmpty()) setSubtitleConfigurations(subtitles)
        }.build()
        player.setMediaItem(media, stream.startPositionMs.coerceAtLeast(0))
        player.playWhenReady = play
        player.prepare()
    }

    /** Called after READY with selected video and after observing the actual tracks. */
    fun started() {
        if (closed || reporting || player.playbackState != Player.STATE_READY ||
            !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) return
        reporting = true
        reports.start(position())
        clock.launch {
            while (true) {
                delay(10_000)
                progress("TimeUpdate")
            }
        }
    }

    private fun position() = ReportPosition(
        player.currentPosition.coerceAtLeast(0),
        !player.playWhenReady || player.playbackState == Player.STATE_ENDED,
        player.isCurrentMediaItemSeekable,
        trackState.actual,
        player.playbackParameters.speed,
    )

    fun checkpoint(play: Boolean = finalCheckpoint?.play ?: player.playWhenReady): PlaybackCheckpoint {
        finalCheckpoint?.let { return it.copy(play = play) }
        return PlaybackCheckpoint(
            positionMs = player.currentPosition.coerceAtLeast(0),
            play = play && player.playbackState != Player.STATE_ENDED,
            sourceId = stream.sourceId,
            method = stream.method,
            choice = trackState.actual,
        )
    }

    fun resumeInitially() {
        if (!closed && waitingForInitialResume) {
            waitingForInitialResume = false
            player.play()
        }
    }

    fun pause() {
        if (!closed) player.pause()
        view?.keepScreenOn = false
    }

    fun progress(event: String) {
        if (!closed && reporting) reports.progress(position(), event)
    }

    fun finish(after: ((Long) -> Unit)? = null) {
        val last = finalPosition ?: position()
        if (!closed) {
            finalPosition = last
            finalCheckpoint = checkpoint()
            closed = true
            waitingForInitialResume = false
            clock.cancel()
            view?.let { it.keepScreenOn = false; it.player = null }
            view = null
            player.release()
        }
        reports.stop(last, after?.let { { it(last.position) } })
    }
}

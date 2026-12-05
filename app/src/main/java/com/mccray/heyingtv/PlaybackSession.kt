package com.mccray.heyingtv

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleExtractor
import androidx.media3.ui.PlayerView
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class PlaybackReportFailure { Authentication, Network }

/** Main-thread reporting order only. The next decoder need not wait for a past STOP request. */
internal class PlaybackReportOrder {
    private var tail: Deferred<Unit>? = null
    fun enqueue(completion: Deferred<Unit>): Deferred<Unit>? = tail.also { tail = completion }
}

private data class ReportPosition(
    val position: Long,
    val paused: Boolean,
    val seekable: Boolean,
    val tracks: EmbyTrackChoice,
    val playbackRate: Float,
)

/** Main-thread, bounded serial drain; reporting may outlive the player without delaying its release. */
private class PlaybackReports(
    private val client: EmbyClient,
    private val stream: EmbyStream,
    order: PlaybackReportOrder,
    private val failed: (PlaybackReportFailure) -> Unit,
) {
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private val completion = CompletableDeferred<Unit>()
    private val prior = order.enqueue(completion)
    private val signals = Channel<Unit>(Channel.CONFLATED)
    private var start: ReportPosition? = null
    private var progress: Pair<ReportPosition, String>? = null
    private var terminal: ReportPosition? = null
    private var started = false
    private var closed = false

    init {
        scope.launch {
            try {
                prior?.await()
                for (signal in signals) {
                    start?.let {
                        start = null
                        send(EmbyReportStage.START, it, null)
                    }
                    while (true) {
                        val pending = progress ?: break
                        progress = null
                        send(EmbyReportStage.PROGRESS, pending.first, pending.second)
                    }
                    if (closed) {
                        terminal?.let { send(EmbyReportStage.STOP, it, null) }
                        return@launch
                    }
                }
            } finally {
                signals.close()
                completion.complete(Unit)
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

    fun stop(position: ReportPosition): Deferred<Unit> {
        if (!closed) {
            closed = true
            progress = null
            terminal = position.takeIf { started }
            signals.trySend(Unit)
        }
        return completion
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
    private val client: EmbyClient,
    private val stream: EmbyStream,
    private val diskCache: PlaybackDiskCache,
    private val cacheBytes: Long,
    private val preloaded: WarmEpisodeSource?,
    private val startupIntro: PlaybackStartupIntro?,
    reportOrder: PlaybackReportOrder,
    private val timing: PlaybackTiming? = null,
    failed: (PlaybackReportFailure) -> Unit,
) {
    val diagnostics = PlayerDiagnostics(timing, canShowFrame = { !checkingIntroStart }, onAudioInitialized = ::observePlaybackRate)
    val trackState = PlayerTracks(stream)
    val hudDownload = preloaded?.hudDownload ?: PlaybackDownloadMeter()
    val disk = preloaded?.disk ?: if (preloaded == null && cacheBytes > 0 && stream.preloadEligible && !stream.hls) {
        PlaybackDiskBuffer(client, stream, diskCache, cacheBytes)
    } else null
    private var diskRejected = false
    private val renderers = preloaded?.renderers ?: PlaybackRateRenderers(context.applicationContext)
    val player: ExoPlayer
    val preloadBytes: Long get() = preloaded?.bytesRead ?: 0
    var checkingIntroStart by mutableStateOf(startupIntro != null)
        private set
    var view: PlayerView? = null
    private val reports = PlaybackReports(client, stream, reportOrder, failed)
    private val clock = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private var closed = false
    private var prepared = false
    private var reporting = false
    private var waitingForInitialResume = false
    private var introStartFallback = false
    private var triedHdr10BaseLayer = false
    private var finalPosition: ReportPosition? = null
    private var finalCheckpoint: PlaybackCheckpoint? = null
    private var segmentPreviewPosition: ReportPosition? = null
    private var beforeEndSeek: ReportPosition? = null
    private var rateSwitch: RateSwitch? = null
    private var rateTimeout: Job? = null
    var changingPlaybackRate by mutableStateOf(false)
        private set
    private var onlineSubtitle by mutableStateOf<OnlineSubtitleInput?>(null)
    val hasOnlineSubtitle: Boolean get() = onlineSubtitle != null
    val onlineSubtitleReleaseKey: String? get() = onlineSubtitle?.releaseKey
    var onlineSubtitleLoadFailed by mutableStateOf(false)
        private set

    private data class RateSwitch(
        val target: Float, val previousRate: Float, val positionMs: Long, val complete: (Boolean) -> Unit,
    )

    init {
        // Media library error logs can include authenticated request URIs.
        Log.setLogLevel(Log.LOG_LEVEL_OFF)
        player = (preloaded?.buildPlayer() ?: ExoPlayer.Builder(context.applicationContext, renderers)
            .setUsePlatformDiagnostics(false)
            .build()).apply {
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
        val holdPlayback = checkingIntroStart || trackState.waitingForInitialChoice
        waitingForInitialResume = resumeOnFirstForeground || (play && holdPlayback)
        trackState.prepare(player)
        val start = startupIntro?.endMs ?: stream.startPositionMs.coerceAtLeast(0)
        if (preloaded == null) loadSource(start) else player.setMediaSource(preloaded.handoff(), start)
        player.playWhenReady = play && !holdPlayback
        player.prepare()
    }

    fun confirmIntroStart(segmentRevision: Int, introMode: PlaybackSegmentMode, sources: PlaybackSegmentSourcePreferences): PlaybackSegment? {
        if (!checkingIntroStart) return null
        if (introStartFallback) {
            if (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED) {
                checkingIntroStart = false
                diagnostics.markFrameVisibleIfReady()
            }
            return null
        }
        val intro = startupIntro?.confirm(
            player.duration, player.playbackState == Player.STATE_READY && player.isCurrentMediaItemSeekable,
            player.currentPosition, segmentRevision, introMode, sources,
        )
        if (intro == null) recoverIntroStart() else {
            checkingIntroStart = false
            diagnostics.markFrameVisibleIfReady()
        }
        return intro
    }

    /** One unreported attempt at the original point if the initial marker cannot be used. */
    fun recoverIntroStart(): Boolean {
        if (closed || !checkingIntroStart || introStartFallback) return false
        introStartFallback = true
        diagnostics.discardHiddenFrame()
        timing?.markColdStart(PlaybackColdStart.IntroUnconfirmed)
        player.playWhenReady = false
        val extractors = if (triedHdr10BaseLayer) {
            Hdr10BaseLayerExtractorsFactory(onBaseLayerOutput = diagnostics::noteHdr10BaseLayerOutput)
        } else null
        loadSource(stream.startPositionMs.coerceAtLeast(0), extractors)
        player.prepare()
        return true
    }

    fun cacheInfo(next: NextEpisodeWarmth): PlaybackCacheInfo = PlaybackCacheInfo(
        disk?.window ?: PlaybackDiskWindow(),
        when {
            cacheBytes <= 0 -> PlaybackDiskStatus.Off
            diskRejected -> PlaybackDiskStatus.Unavailable
            disk == null -> PlaybackDiskStatus.Unsupported
            !disk.canReserve -> PlaybackDiskStatus.Unavailable
            else -> PlaybackDiskStatus.Available
        },
        if (closed) 0 else player.contentPosition,
        if (closed) 0 else player.contentBufferedPosition,
        next,
    )

    fun useOnlineSubtitle(subtitle: CachedOnlineSubtitle): Boolean {
        if (closed || !player.isCurrentMediaItemSeekable || player.playbackState == Player.STATE_ENDED) return false
        val position = player.currentPosition.coerceAtLeast(0)
        onlineSubtitleLoadFailed = false
        trackState.reloadOnlineSubtitle(player, attach = true)
        onlineSubtitle = OnlineSubtitleInput(subtitle)
        reloadWithOnlineSubtitle(position)
        return true
    }

    fun recoverOnlineSubtitle(error: PlaybackException): Boolean {
        if (closed || onlineSubtitle?.errorPolicy?.owns(error) != true) return false
        val position = player.currentPosition.coerceAtLeast(0)
        onlineSubtitle = null
        onlineSubtitleLoadFailed = true
        trackState.reloadOnlineSubtitle(player, attach = false)
        reloadWithOnlineSubtitle(position)
        return true
    }

    private fun reloadWithOnlineSubtitle(position: Long) {
        val extractors = if (triedHdr10BaseLayer) {
            Hdr10BaseLayerExtractorsFactory(onBaseLayerOutput = diagnostics::noteHdr10BaseLayerOutput)
        } else null
        loadSource(position, extractors)
        player.prepare()
    }

    private fun loadSource(start: Long, extractors: ExtractorsFactory? = null) {
        val online = onlineSubtitle
        val existing = trackState.mediaSubtitles()
        val media = playbackMediaItem(stream, existing)
        val subtitleUris = if (stream.hls) {
            media.localConfiguration?.subtitleConfigurations.orEmpty().mapTo(HashSet()) { it.uri }
        } else emptySet()
        val source = playbackMediaSourceFactory(client, stream, diskCache, if (diskRejected) 0 else cacheBytes, hudDownload,
            extractors = extractors, disk = disk.takeUnless { diskRejected }, timing = timing,
            subtitleUris = subtitleUris).createMediaSource(media)
        player.setMediaSource(if (online == null) source else MergingMediaSource(source, online.mediaSource()), start)
    }

    fun recoverDiskWindow(error: PlaybackException): Boolean {
        if (closed || disk == null || diskRejected) return false
        if (generateSequence(error as Throwable?) { it.cause }.take(32).none {
                it is PlaybackRangeChanged || it is Cache.CacheException || it is FileDataSource.FileDataSourceException
            }) return false
        diskRejected = true
        disk.close()
        val at = if (checkingIntroStart) {
            if (introStartFallback) stream.startPositionMs.coerceAtLeast(0) else startupIntro!!.endMs
        } else player.currentPosition.coerceAtLeast(0)
        val extractors = if (triedHdr10BaseLayer) {
            Hdr10BaseLayerExtractorsFactory(onBaseLayerOutput = diagnostics::noteHdr10BaseLayerOutput)
        } else null
        loadSource(at, extractors)
        player.prepare()
        return true
    }

    /** Called after READY with selected video and after observing the actual tracks. */
    fun started() {
        if (closed || reporting || checkingIntroStart || player.playbackState != Player.STATE_READY ||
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
        rateSwitch?.previousRate ?: player.playbackParameters.speed,
    )

    fun checkpoint(
        play: Boolean = finalCheckpoint?.play ?: (player.playWhenReady || waitingForInitialResume),
    ): PlaybackCheckpoint {
        finalCheckpoint?.let { return it.copy(play = play) }
        return PlaybackCheckpoint(
            positionMs = if (checkingIntroStart) stream.startPositionMs.coerceAtLeast(0) else player.currentPosition.coerceAtLeast(0),
            play = play && player.playbackState != Player.STATE_ENDED,
            sourceId = stream.sourceId,
            method = stream.method,
            choice = trackState.actual,
        )
    }

    /** Native Dolby Vision stays first choice. A local retry uses the same stream and player. */
    fun retryWithHdr10BaseLayer(error: PlaybackException? = null): Boolean {
        if (closed || triedHdr10BaseLayer || stream.method != EmbyMethod.DirectPlay ||
            stream.hls || stream.liveStreamId != null) return false
        val format = if (error == null) soleVideoFormat() else {
            if (error !is ExoPlaybackException || error.type != ExoPlaybackException.TYPE_RENDERER) return false
            when (error.errorCode) {
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> error.rendererFormat
                else -> return false
            }
        }
        if (format == null || hdr10FallbackFormat(format) == null) return false

        val positionMs = player.currentPosition.coerceAtLeast(0)
        val extractors = Hdr10BaseLayerExtractorsFactory(onBaseLayerOutput = diagnostics::noteHdr10BaseLayerOutput)
        triedHdr10BaseLayer = true
        loadSource(positionMs, extractors)
        player.prepare()
        return true
    }

    private fun soleVideoFormat(): Format? {
        var format: Format? = null
        for (group in player.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO || group.length == 0) continue
            if (format != null || group.length != 1) return null
            format = group.getTrackFormat(0)
        }
        return format
    }

    fun resumeInitially() {
        if (!closed && !checkingIntroStart && !trackState.waitingForInitialChoice &&
            waitingForInitialResume && player.playbackState == Player.STATE_READY) {
            waitingForInitialResume = false
            player.play()
        }
    }

    fun pause() {
        if (!closed) player.pause()
        view?.keepScreenOn = false
    }

    fun setPlaybackRate(rate: Float, complete: (Boolean) -> Unit) {
        if (closed || changingPlaybackRate || !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            complete(false)
            return
        }
        if (rate == 1f || renderers.pcmOnly) {
            player.setPlaybackSpeed(rate)
            complete(true)
            return
        }
        val audio = renderers.configuredAudio ?: selectedAudio()
        if (audio != null && audio.sampleMimeType != MimeTypes.AUDIO_RAW) {
            if (!player.isCurrentMediaItemSeekable || !canDecodeAudio(audio)) {
                complete(false)
                return
            }
            val pending = RateSwitch(rate, player.playbackParameters.speed, player.currentPosition.coerceAtLeast(0), complete)
            rateSwitch = pending
            changingPlaybackRate = true
            diagnostics.beginAudioReconfiguration()
            // Media3's software rate adjustment requires PCM. Preserve the player, position,
            // track overrides and play/pause intent while the audio renderer is reopened.
            renderers.pcmOnly = true
            player.stop()
            player.setPlaybackSpeed(rate)
            player.prepare()
            rateTimeout = clock.launch {
                delay(8_000)
                if (rateSwitch === pending) recoverPlaybackRate()
            }
        } else {
            renderers.pcmOnly = true
            player.setPlaybackSpeed(rate)
            complete(true)
        }
    }

    fun observePlaybackRate() {
        if (closed || !changingPlaybackRate || player.playbackState != Player.STATE_READY) return
        val pending = rateSwitch
        if (pending == null) {
            finishAudioReconfiguration()
            return
        }
        if (!player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) ||
            !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
            recoverPlaybackRate()
            return
        }
        val audio = diagnostics.audioTrack ?: return
        if (!Util.isEncodingLinearPcm(audio.encoding)) {
            recoverPlaybackRate()
        } else if (player.playbackParameters.speed == pending.target) {
            finishAudioReconfiguration()
            progress("PlaybackRateChange")
            pending.complete(true)
        }
    }

    /** Only one rollback for a failed PCM attempt; genuine failures during recovery propagate. */
    fun recoverPlaybackRate(): Boolean {
        val pending = rateSwitch
        if (pending == null) {
            if (changingPlaybackRate) finishAudioReconfiguration()
            return false
        }
        rateSwitch = null
        rateTimeout?.cancel()
        rateTimeout = null
        diagnostics.beginAudioReconfiguration()
        renderers.pcmOnly = false
        player.stop()
        player.seekTo(pending.positionMs)
        player.setPlaybackSpeed(pending.previousRate)
        player.prepare()
        pending.complete(false)
        return true
    }

    private fun finishAudioReconfiguration() {
        rateSwitch = null
        rateTimeout?.cancel()
        rateTimeout = null
        changingPlaybackRate = false
        diagnostics.endAudioReconfiguration()
    }

    private fun selectedAudio(): Format? {
        for (track in player.currentTracks.groups) {
            if (track.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until track.length) if (track.isTrackSelected(i)) return track.getTrackFormat(i)
        }
        return null
    }

    private fun canDecodeAudio(format: Format): Boolean = try {
        MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false)
            .any { it.isFormatSupported(format) }
    } catch (_: MediaCodecUtil.DecoderQueryException) {
        false
    }

    fun beginSegmentPreview() {
        segmentPreviewPosition = position()
        pause()
    }

    fun endSegmentPreview() {
        segmentPreviewPosition = null
    }

    fun setEndSeek(endSeek: Boolean) {
        if (!endSeek) beforeEndSeek = null
        else if (beforeEndSeek == null) beforeEndSeek = position()
    }

    fun progress(event: String) {
        if (!closed && reporting && segmentPreviewPosition == null && beforeEndSeek == null) {
            reports.progress(position(), event)
        }
    }

    fun finish(completedAtMs: Long? = null): Deferred<Unit> {
        val last = finalPosition ?: (segmentPreviewPosition ?: beforeEndSeek ?: position()).let { actual ->
            if (completedAtMs == null) actual else actual.copy(position = completedAtMs, paused = true)
        }
        if (!closed) {
            finalPosition = last
            finalCheckpoint = checkpoint()
            closed = true
            waitingForInitialResume = false
            if (changingPlaybackRate) finishAudioReconfiguration()
            clock.cancel()
            view?.let { it.keepScreenOn = false; it.player = null }
            view = null
            player.release()
            if (preloaded != null) preloaded.close() else disk?.close()
        }
        return reports.stop(last)
    }
}

@UnstableApi
internal fun playbackMediaItem(stream: EmbyStream, subtitles: List<MediaItem.SubtitleConfiguration>): MediaItem =
    MediaItem.Builder().setUri(stream.url.toString()).apply {
        if (stream.hls) setMimeType(MimeTypes.APPLICATION_M3U8)
        if (subtitles.isNotEmpty()) setSubtitleConfigurations(subtitles)
    }.build()

/** When only the subtitle child failed, remove it without recovering/renegotiating the video. */
@UnstableApi
internal class PlaybackLoadErrorPolicy(private val subtitleUri: Uri? = null) : DefaultLoadErrorHandlingPolicy() {
    private val subtitleError = subtitleUri?.let { AtomicReference<IOException>() }

    fun owns(error: PlaybackException): Boolean {
        val failure = subtitleError?.get() ?: return false
        return generateSequence(error as Throwable?) { it.cause }.take(32).any { it === failure }
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        if (subtitleUri != null && loadErrorInfo.loadEventInfo.dataSpec.uri == subtitleUri) {
            subtitleError?.set(loadErrorInfo.exception)
            return C.TIME_UNSET
        }
        // A changed representation needs a new source rather than another read from the old window.
        return if (generateSequence(loadErrorInfo.exception as Throwable?) { it.cause }.take(32)
                .any { it is PlaybackRangeChanged }) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
    }
}

@UnstableApi
private class OnlineSubtitleInput(private val subtitle: CachedOnlineSubtitle) {
    private val uri = Uri.parse("heying-subtitle://local/current")
    val errorPolicy = PlaybackLoadErrorPolicy(uri)
    val releaseKey: String? get() = subtitle.releaseKey

    fun mediaSource(): MediaSource {
        val format = Format.Builder().setId(OnlineSubtitleFormatId)
            .setSampleMimeType(checkNotNull(subtitleMime(subtitle.extension)))
            .setLabel(subtitle.label)
            .setLanguage(subtitle.language)
            .build()
        val parsers = DefaultSubtitleParserFactory()
        // The default lazy subtitle child can stay unread after the video satisfies load control.
        // This child is already in memory, so start its extraction during preparation.
        val extractors = ExtractorsFactory { arrayOf(SubtitleExtractor(parsers.create(format), format)) }
        return ProgressiveMediaSource.Factory({ ByteArrayDataSource(subtitle.bytes) }, extractors)
            .setLoadErrorHandlingPolicy(errorPolicy)
            .createMediaSource(MediaItem.fromUri(uri))
    }
}

@UnstableApi
internal fun playbackMediaSourceFactory(client: EmbyClient, stream: EmbyStream,
    diskCache: PlaybackDiskCache, cacheBytes: Long, hudDownload: PlaybackDownloadMeter, gate: PreloadReadGate? = null,
    extractors: ExtractorsFactory? = null,
    disk: PlaybackDiskBuffer? = null,
    warmBudget: Long = 0,
    timing: PlaybackTiming? = null,
    subtitleUris: Set<Uri> = emptySet(),
): MediaSource.Factory {
    val source = when {
        disk == null -> {
            val upstream = diskCache.ioPriority.playbackNetwork(OkHttpDataSource.Factory(client.mediaClientFor(stream))) {
                gate == null || gate.promoted
            }
            diskCache.wrap(upstream, stream, cacheBytes)
        }
        gate != null && warmBudget > 0 -> disk.warmInput(gate, warmBudget)
        else -> disk.foreground()
    }
    val loadPolicy = PlaybackLoadErrorPolicy()
    val mediaUri = Uri.parse(stream.url.toString())
    val download = PlaybackHudTransfer(hudDownload, mediaUri, stream.hls, subtitleUris, gate)
    val startup = timing?.let { StartupMediaTransfer(mediaUri, it) }
    val measured = DataSource.Factory {
        source.createDataSource().also {
            it.addTransferListener(download)
            if (startup != null) it.addTransferListener(startup)
        }
    }
    val factory = if (disk == null) extractors else PlaybackIndexExtractors(
        extractors ?: DefaultExtractorsFactory(), disk::seekMap,
    )
    return if (gate != null && !stream.hls) {
        ProgressiveMediaSource.Factory(gate.wrap(measured), factory ?: DefaultExtractorsFactory())
            .setLoadErrorHandlingPolicy(loadPolicy)
            .setContinueLoadingCheckIntervalBytes(256 * 1024)
    } else {
        DefaultMediaSourceFactory(gate?.wrap(measured) ?: measured, factory ?: DefaultExtractorsFactory())
            .setLoadErrorHandlingPolicy(loadPolicy)
    }
}

@UnstableApi
private class StartupMediaTransfer(private val mediaUri: Uri, private val timing: PlaybackTiming) : TransferListener {
    @Volatile private var observed = false

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!observed && dataSpec.uri == mediaUri) timing.markMediaOpen()
    }
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (!observed && bytesTransferred > 0 && dataSpec.uri == mediaUri) {
            timing.markFirstByte(isNetwork)
            observed = true
        }
    }
}

@UnstableApi
internal class PlaybackRateRenderers(context: Context) : DefaultRenderersFactory(context) {
    @Volatile var pcmOnly = false
    @Volatile var configuredAudio: Format? = null
        private set

    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = object : ForwardingAudioSink(
        checkNotNull(super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)),
    ) {
        override fun supportsFormat(format: Format): Boolean =
            getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

        override fun getFormatSupport(format: Format): Int =
            if (pcmOnly && format.sampleMimeType != MimeTypes.AUDIO_RAW) AudioSink.SINK_FORMAT_UNSUPPORTED
            else super.getFormatSupport(format)

        override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
            if (pcmOnly) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)

        override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
            super.configure(inputFormat, specifiedBufferSize, outputChannels)
            configuredAudio = inputFormat
        }

        override fun reset() {
            super.reset()
            configuredAudio = null
        }
    }
}

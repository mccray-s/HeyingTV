package com.mccray.heyingtv.ui

import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.KeyEvent as AndroidKey
import android.view.Window
import android.view.ViewGroup
import android.view.ViewConfiguration
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.media3.common.VideoSize
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.DanmakuEpisodeCache
import com.mccray.heyingtv.danmakuBindingKey
import com.mccray.heyingtv.EmbyClient
import com.mccray.heyingtv.EmbyItem
import com.mccray.heyingtv.EmbyKind
import com.mccray.heyingtv.EmbyMediaAuthenticationException
import com.mccray.heyingtv.EmbyTrackChoice
import com.mccray.heyingtv.EmbyViewModel
import com.mccray.heyingtv.MainActivity
import com.mccray.heyingtv.PipMediaControls
import com.mccray.heyingtv.autoPipAllowed
import com.mccray.heyingtv.NextEpisodePreloader
import com.mccray.heyingtv.OnlineSubtitleCache
import com.mccray.heyingtv.PlaybackCheckpoint
import com.mccray.heyingtv.PlaybackRateSelection
import com.mccray.heyingtv.playbackRateOrNull
import com.mccray.heyingtv.playbackRates
import com.mccray.heyingtv.PlaybackColdStart
import com.mccray.heyingtv.PlaybackOption
import com.mccray.heyingtv.PlaybackOptionGroup
import com.mccray.heyingtv.PlaybackOptions
import com.mccray.heyingtv.PlaybackCaptionPreferences
import com.mccray.heyingtv.PlaybackReadAheadGate
import com.mccray.heyingtv.PlaybackReadAheadMode
import com.mccray.heyingtv.PlaybackReportFailure
import com.mccray.heyingtv.PlaybackRun
import com.mccray.heyingtv.PlaybackSegmentAction
import com.mccray.heyingtv.PlaybackSegmentCountdown
import com.mccray.heyingtv.delayedSkipPosition
import com.mccray.heyingtv.preloadIntroMode
import com.mccray.heyingtv.segmentDelaySeconds
import com.mccray.heyingtv.PlaybackSegment
import com.mccray.heyingtv.PlaybackSegmentMarks
import com.mccray.heyingtv.fits
import com.mccray.heyingtv.PlaybackSegmentData
import com.mccray.heyingtv.PlaybackSegmentMetadata
import com.mccray.heyingtv.PlaybackSegmentCue
import com.mccray.heyingtv.PlaybackSegmentKind
import com.mccray.heyingtv.PlaybackSegmentMode
import com.mccray.heyingtv.PlaybackCreditsTransition
import com.mccray.heyingtv.PlaybackSegmentPass
import com.mccray.heyingtv.PlaybackSegmentScope
import com.mccray.heyingtv.PlaybackSegmentSource
import com.mccray.heyingtv.PlaybackSegmentStatus
import com.mccray.heyingtv.PlaybackSession
import com.mccray.heyingtv.R
import com.mccray.heyingtv.SubtitleOff
import com.mccray.heyingtv.awaitPlaybackSuccessor
import com.mccray.heyingtv.modeFor
import com.mccray.heyingtv.terminalCredits
import com.mccray.heyingtv.canReadNextEpisode
import com.mccray.heyingtv.actionAt
import com.mccray.heyingtv.negotiatedAndDiscoveredSegments
import com.mccray.heyingtv.negotiatedSegments
import com.mccray.heyingtv.playbackCreditsLandingMs
import com.mccray.heyingtv.playbackUsefulEnd
import com.mccray.heyingtv.resolvePlaybackSegments
import com.mccray.heyingtv.segmentKey
import com.mccray.heyingtv.videoSegmentProviders
import com.mccray.heyingtv.onlineSubtitleQuery
import com.mccray.heyingtv.CachedOnlineSubtitle
import com.mccray.heyingtv.findSeriesRelease
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private enum class DockTarget { Picture, Pip, Previous, Play, Next, Subtitle, Danmaku, Audio, More, Info, Retry, Timeline, Segment, SegmentAction, Speed, Return, Queue, Capture }
private enum class QuickMenu(val target: DockTarget) {
    Subtitle(DockTarget.Subtitle), Danmaku(DockTarget.Danmaku), Audio(DockTarget.Audio),
    More(DockTarget.More), Speed(DockTarget.Speed), Segments(DockTarget.Segment)
}
private const val FollowGlobalRate = "global"
internal fun rateLabel(rate: Float) = "${rate.toString().removeSuffix(".0")}×"
private data class QuickSeekFeedback(val positionMs: Long, val eventTime: Long)
private data class PictureFeedback(val label: Int, val percent: Int? = null)

private val PlaybackSegmentCue.label: Int get() = when (this) {
    PlaybackSegmentCue.SkipIntro -> R.string.segments_skip_intro
    PlaybackSegmentCue.SkipCredits, PlaybackSegmentCue.FinishEpisode -> R.string.segments_skip_credits
    PlaybackSegmentCue.NextEpisode -> R.string.tv_playback_next
}

private class SurfaceState {
    var ready by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var intendsToPlay by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var reachedEnd by mutableStateOf(false)
    var naturalEndAtMs: Long? = null
    var awaitingNext by mutableStateOf(false)
    var ended by mutableStateOf(false)
    var finishing by mutableStateOf(false)
    var released by mutableStateOf(false)
    var failure by mutableStateOf<Int?>(null)
    var notice by mutableStateOf<String?>(null)
    var reportingFailed by mutableStateOf(false)
    var position by mutableStateOf(0L)
    var bufferedPosition by mutableLongStateOf(0L)
    var diskBufferedPosition by mutableLongStateOf(0L)
    var duration by mutableStateOf(0L)
    var seekable by mutableStateOf(false)
    var speedAvailable by mutableStateOf(false)
    var speedRejected by mutableStateOf(false)
    var attemptedRate: Float? = null
    var retryRateWhenSeekable = false
    var observedTracks by mutableStateOf(false)
    var captionTrackStyle by mutableStateOf(PlaybackCaptionTrackStyle.None)
    var subtitleCues by mutableStateOf<List<Cue>>(emptyList())
    var bottomTextCues by mutableStateOf(false)
    var videoAspect by mutableFloatStateOf(0f)
    var failureCheckpoint: PlaybackCheckpoint? = null
    var pending: PlaybackCheckpoint? = null
    var endedBySeek = false
    var autoNextAttempted = false
    var undoIntroMs by mutableStateOf<Long?>(null)
    var silentAdvance by mutableStateOf(false)
    var requestedSegmentAction by mutableStateOf<PlaybackSegmentAction?>(null)
    var active = true
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackSurface(
    client: EmbyClient, run: PlaybackRun, model: EmbyViewModel,
    resumed: Boolean, windowFocused: Boolean, preview: PlaybackSeekPreview, startupMs: Long,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var captionProtectedTop by remember { mutableStateOf<Int?>(null) }
    val captionLayout = remember { PlaybackCaptionLayout { captionProtectedTop = it } }
    val captionGap = with(LocalDensity.current) { 16.dp.roundToPx() }
    val captionPreviewReservedWidth = with(LocalDensity.current) {
        (playbackSettingsSideWidth + playbackSideInset + 8.dp).roundToPx()
    }
    val owner = LocalActivity.current as? MainActivity
    val window = owner?.window
    val pip = owner?.pip
    val inPip = pip?.active == true
    val started = lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    val viewport = LocalWindowInfo.current.containerSize
    val padTouch = !inPip && viewport.width > viewport.height &&
        viewport.height >= with(LocalDensity.current) { 600.dp.roundToPx() }
    val pictureLevels = if (padTouch) remember(context, window) { PlaybackPictureLevels(context, window) } else null
    DisposableEffect(pictureLevels) { onDispose { pictureLevels?.restoreBrightness() } }
    val doubleTapSlop = if (padTouch) remember(context) { ViewConfiguration.get(context).scaledDoubleTapSlop } else 0
    var dockTop by remember { mutableStateOf<Int?>(null) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    var hudTopRightWidthPx by remember { mutableIntStateOf(0) }
    val input = LocalTvInput.current
    val host = LocalView.current
    val state = remember(run.id) { SurfaceState() }
    var controls by remember { mutableStateOf(false) }
    var quickMenu by remember { mutableStateOf<QuickMenu?>(null) }
    val rateSelection = remember(client, run.id) {
        PlaybackRateSelection(context.applicationContext, client.danmakuNamespace, run.stream.item)
    }
    var playbackRate by remember(run.id) { mutableFloatStateOf(1f) }
    val frameCapture = rememberPlaybackFrameCapture()
    var panel by remember { mutableStateOf<PlaybackPanel?>(null) }
    var captionDraft by remember(run.id) { mutableStateOf<PlaybackCaptionPreferences?>(null) }
    var segmentOrigin by remember(run.id) { mutableStateOf<PlaybackCheckpoint?>(null) }
    var segmentSeeking by remember(run.id) { mutableStateOf(false) }
    var otherSourceKind by remember(run.id) { mutableStateOf<PlaybackSegmentKind?>(null) }
    var segmentSaveRejected by remember(run.id) { mutableStateOf(false) }
    val modalOpen = panel != null || quickMenu != null
    // Our popups and panels can own window focus without the activity going to the background.
    val foreground by rememberUpdatedState(if (inPip) started else resumed && (windowFocused || modalOpen))
    var activity by remember { mutableStateOf(0L) }
    val seekingPreview by remember(preview) { derivedStateOf { preview.positionMs != null || preview.queuedMs != null } }
    var quickSeekFeedback by remember(run.id) { mutableStateOf<QuickSeekFeedback?>(null) }
    var pictureFeedback by remember(run.id) { mutableStateOf<PictureFeedback?>(null) }
    var adjustingLevel by remember(run.id) { mutableStateOf(false) }
    var wakeKey by remember { mutableStateOf<Key?>(null) }
    val focus = remember { DockTarget.entries.associateWith { FocusRequester() } }
    var focusRequest by remember { mutableStateOf<DockTarget?>(DockTarget.Picture) }
    var lastButton by remember { mutableStateOf(DockTarget.Play) }
    var focusedSegmentDock by remember { mutableStateOf(false) }
    val preferences = model.playbackSettings.value
    val preloadScope = rememberCoroutineScope()
    val reportOrder = remember(client, model) { model.playbackReports(client) }
    val preloader = remember(client) { NextEpisodePreloader(context, client, model.playbackDiskCache, preloadScope) }
    DisposableEffect(preloader) { onDispose { preloader.clear() } }
    val session = remember(client, run.id) {
        val warmed = preloader.take(run.stream)
        if (warmed == null && run.startupIntro != null) run.timing?.markColdStart(PlaybackColdStart.NoWarmSource)
        PlaybackSession(context, client, run.stream, model.playbackDiskCache, preferences.cacheSize.bytes,
            warmed, warmed?.plan?.startupIntro, reportOrder, run.timing) { failure ->
            when (failure) {
                PlaybackReportFailure.Authentication -> model.playbackAuthenticationFailed(client)
                PlaybackReportFailure.Network -> if (state.active && model.playback?.id == run.id) state.reportingFailed = true
            }
        }
    }
    val tvDevice = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }
    val inputVideoFormat = session.diagnostics.video
    PlaybackDisplayMatching(window, host.display, preferences.allowDisplayModeSwitch && tvDevice && !inPip,
        inputVideoFormat?.frameRate, playbackRate,
        inputVideoFormat?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || ColorInfo.isTransferHdr(inputVideoFormat?.colorInfo))
    val player = session.player
    val blocked = model.prompt != null
    val switching = model.playbackSwitching || model.playbackReplacement != null
    val rateChanging = session.changingPlaybackRate
    val terminal = state.failure != null || state.ended
    val available = !blocked && !state.finishing && !state.released
    val canAdjustPlayback = available && !terminal && !switching && !rateChanging && !session.checkingIntroStart
    val pipSupported = pip?.supported == true
    val pipButton = pipSupported && state.ready && canAdjustPlayback
    val autoPip = autoPipAllowed(preferences.autoPictureInPicture,
        pipButton && !modalOpen && !seekingPreview && !state.reachedEnd, state.playing)
    if (pip != null && pipSupported) {
        LaunchedEffect(pip, session, autoPip, state.videoAspect, viewport, inPip) {
            pip.update(autoPip, state.videoAspect)
        }
        if (started && state.ready && !state.released && !terminal && !blocked) {
            DisposableEffect(owner, player) {
                val media = PipMediaControls(owner, player)
                onDispose { media.release() }
            }
        }
    }
    LaunchedEffect(inPip) {
        if (inPip) {
            preview.cancel()
            quickSeekFeedback = null
            pictureFeedback = null
            controls = false
            focusRequest = DockTarget.Picture
        }
    }
    LaunchedEffect(inPip, state.ended) {
        if (inPip && state.ended) owner?.finish()
    }
    val online = preferences.onlineSubtitles && run.stream.liveStreamId == null
    val subtitleSources = preferences.onlineSubtitleSources
    val subtitleProviders = model.onlineSubtitleSettings.providers
    val onlineCache = remember(client, run.stream) {
        if (run.stream.liveStreamId == null) OnlineSubtitleCache(context, client.danmakuNamespace, run.stream) else null
    }
    var manualSubtitleSelection by remember(run.id) { mutableStateOf(false) }
    var attemptedOnlineRestore by remember(run.id) { mutableStateOf(false) }
    LaunchedEffect(session, onlineCache, online, subtitleProviders, subtitleSources, state.ready, state.seekable, canAdjustPlayback, modalOpen, manualSubtitleSelection) {
        val cache = onlineCache ?: return@LaunchedEffect
        if (!state.ready || !state.seekable || !canAdjustPlayback || modalOpen || manualSubtitleSelection ||
            attemptedOnlineRestore || session.hasOnlineSubtitle) return@LaunchedEffect
        val remembered = model.preferredOnlineSubtitle(run.id) ?: return@LaunchedEffect
        val cached = try { cache.read() } catch (_: IOException) { null }
        val applicable = cached?.takeIf { remembered.isEmpty() || it.releaseKey == remembered }
        if (applicable == null && online && subtitleProviders == null) return@LaunchedEffect
        val subtitle = applicable ?: if (online && remembered.isNotEmpty() && subtitleProviders?.configured(subtitleSources) == true) {
            try {
                val query = client.onlineSubtitleQuery(run.stream.item)
                val selected = query?.let { subtitleProviders.findSeriesRelease(it, remembered, subtitleSources) }
                selected?.let {
                    val file = subtitleProviders.download(it)
                    CachedOnlineSubtitle(it.label, it.language, file.extension, file.bytes, remembered)
                }
            } catch (_: IOException) { null }
        } else null
        attemptedOnlineRestore = true
        if (subtitle == null || manualSubtitleSelection || model.playback?.id != run.id || model.playbackSwitching ||
            model.prompt != null || model.preferredOnlineSubtitle(run.id) != remembered ||
            (applicable == null && !model.playbackSettings.value.onlineSubtitles)) {
            return@LaunchedEffect
        }
        if (session.useOnlineSubtitle(subtitle) && applicable == null) {
            try { cache.save(subtitle) } catch (_: IOException) { /* Playback uses the in-memory subtitle. */ }
        }
    }
    val canSeek = state.seekable && state.duration > 0 && canAdjustPlayback && !modalOpen
    // 部分片源的时长和可定位状态晚于首帧。只在点播起播阶段暂存按键，不对直播或换源补跳。
    var starting by remember(session) { mutableStateOf(true) }
    LaunchedEffect(session, state.ready, canSeek) {
        if (state.ready && starting) {
            if (!canSeek) delay(3_000)
            starting = false
        }
    }
    val waitForSeek = starting && !canSeek && run.stream.liveStreamId == null &&
        available && !terminal && !switching && !modalOpen && !controls
    val speedEnabled = state.ready && state.speedAvailable && canAdjustPlayback
    val queue = model.playbackQueue
    val itemId = run.stream.item.id
    val danmakuKey = remember(client, itemId, run.stream.sourceId) {
        danmakuBindingKey(client.danmakuNamespace, itemId, run.stream.sourceId)
    }
    val danmakuScope = rememberCoroutineScope()
    val danmakuCache = remember(client) { DanmakuEpisodeCache() }
    val danmakuItem = remember(run.stream.item, queue.items) {
        val item = run.stream.item
        if (item.seriesId != null && item.seriesTitle != null && item.seasonNumber != null && item.episodeNumber != null) item
        else queue.items.firstOrNull { it.id == item.id && it.seriesId != null }?.let {
            item.copy(seriesId = item.seriesId ?: it.seriesId, seriesTitle = item.seriesTitle ?: it.seriesTitle,
                seasonNumber = item.seasonNumber ?: it.seasonNumber, episodeNumber = item.episodeNumber ?: it.episodeNumber)
        } ?: item
    }
    val danmaku = remember(danmakuKey, danmakuItem.seriesId, danmakuItem.seriesTitle, danmakuItem.seasonNumber, danmakuItem.episodeNumber) {
        DanmakuPlaybackState(model.danmaku, danmakuKey, client.danmakuNamespace, danmakuItem, danmakuScope, danmakuCache)
    }
    var mutedDanmaku by remember(itemId) { mutableStateOf(false) }
    val danmakuStyle = model.danmaku.style
    val displayDanmaku = !inPip && danmakuStyle.enabled && !mutedDanmaku && !terminal && !state.released
    val danmakuHeatmap by rememberDanmakuHeatmap(danmaku, state.duration, danmakuStyle.offsetSeconds.toLong() * 1_000L)
    val hudPreferences = preferences.hud
    val hudActive = !inPip && state.ready && hudPreferences.any && foreground && !terminal && !blocked &&
        !state.released && !state.finishing && !session.checkingIntroStart
    val showStartup = !inPip && foreground && !state.ready && !terminal && available && !switching && !rateChanging
    // 起播与常驻 HUD 共用当前片源的计数器，由播放页统一控制，避免交接时互相关闭。
    val measureNetwork = showStartup || (hudActive && hudPreferences.network)
    DisposableEffect(session, measureNetwork) {
        session.hudDownload.enabled = measureNetwork
        onDispose { session.hudDownload.enabled = false }
    }
    val hideHudTopRight = modalOpen
    LaunchedEffect(hudActive) {
        if (!hudActive) hudTopRightWidthPx = 0
    }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    val importDocument = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pendingImport == danmakuKey && !terminal && !state.released) danmaku.import(context, uri)
        pendingImport = null
    }
    DisposableEffect(danmaku) { onDispose { danmaku.stop() } }
    LaunchedEffect(danmaku, displayDanmaku) { if (displayDanmaku) danmaku.start() else danmaku.stop() }
    val queueIndex = remember(queue.items, itemId) { queue.items.indexOfFirst { it.id == itemId } }
    val previous = queue.items.getOrNull(queueIndex - 1)
    val next = if (queueIndex >= 0) queue.items.getOrNull(queueIndex + 1) else null
    val isEpisode = run.stream.item.kind == EmbyKind.EPISODE
    val hasNextEpisode = next?.playable == true
    val segmentStore = model.playbackSegments
    val sourcePreferences = preferences.segmentSources
    val preloadTarget = model.nextEpisodeTarget(run)
    val queueEnabled = !blocked && !state.finishing && !switching && !rateChanging &&
        !session.checkingIntroStart && (available || state.ended)
    val captureEnabled = canAdjustPlayback && state.ready
    var metadata by remember(run.stream, sourcePreferences) { mutableStateOf<PlaybackSegmentMetadata?>(null) }
    val queuedItem = queue.items.getOrNull(queueIndex)
    val identity = remember(run.stream, metadata?.item, queuedItem) {
        val item = metadata?.item ?: run.stream.item
        if (queuedItem == null || item.seriesId != null && item.seasonNumber != null) item
        else item.copy(seriesId = item.seriesId ?: queuedItem.seriesId, seasonNumber = item.seasonNumber ?: queuedItem.seasonNumber)
    }
    val duration = state.duration
    val declaredDuration = run.stream.sourceDurationMs.takeIf { it > 0 } ?: metadata?.embyDurationMs ?: 0L
    val lookupDuration = duration.takeIf { it > 0 } ?: declaredDuration
    val segmentKey = remember(client, run.stream, identity, lookupDuration, declaredDuration) {
        if (lookupDuration > 0 && run.stream.liveStreamId == null) {
            identity.segmentKey(client.danmakuNamespace, run.stream.sourceId, lookupDuration, declaredDuration)
        } else null
    }
    val segmentEdits = remember(segmentStore, segmentKey) { segmentKey?.let { LocalPlaybackSegmentEdits(segmentStore, it) } }
    val segmentScope = rememberCoroutineScope()
    var initialRulesRead by remember(client, run.stream) { mutableStateOf(false) }
    LaunchedEffect(client, run.stream, segmentEdits) {
        segmentEdits?.load()
        initialRulesRead = true
    }
    val localRules = segmentEdits?.rules
    val sourceOverrides = remember(client, itemId) { mutableStateMapOf<String, PlaybackSegmentMarks>() }
    val overrideMarks = sourceOverrides[run.stream.sourceId]
    val rules = remember(localRules, overrideMarks) {
        if (overrideMarks == null) localRules else localRules?.copy(episode = PlaybackSegmentMarks(
            overrideMarks.intro ?: localRules.episode.intro, overrideMarks.credits ?: localRules.episode.credits,
        ))
    }
    val waitingForIdentity = isEpisode && (identity.seriesId == null || identity.seasonNumber == null)
    // A season-specific mark can supersede a series or Emby interval after this lookup.
    val episodeIdentityPending = waitingForIdentity && metadata == null
    val localLoaded = rules != null
    fun resolveWith(results: Map<PlaybackSegmentSource, PlaybackSegmentData>, timelineMs: Long = duration) =
        resolvePlaybackSegments(timelineMs, rules, results, sourcePreferences,
            localLoaded = localLoaded, isEpisode = isEpisode, episodeIdentityPending = episodeIdentityPending)
    val localOnly = remember(lookupDuration, rules, sourcePreferences, isEpisode, localLoaded, episodeIdentityPending) {
        resolveWith(emptyMap(), lookupDuration)
    }
    fun wants(kind: PlaybackSegmentKind): Boolean = when (kind) {
        PlaybackSegmentKind.Intro -> preferences.introMode != PlaybackSegmentMode.Off
        PlaybackSegmentKind.Credits -> if (isEpisode) preferences.episodeCreditsMode != PlaybackSegmentMode.Off
            else preferences.movieCreditsMode != PlaybackSegmentMode.Off
    }
    val lookupKinds = PlaybackSegmentKind.entries.filter { kind ->
        wants(kind) && localOnly[kind]?.candidate?.allowsPrompt != true
    }
    val negotiated = remember(run.stream, lookupDuration, declaredDuration) {
        run.stream.negotiatedSegments(lookupDuration, declaredDuration)
    }
    val embyRequested = (lookupKinds + listOfNotNull(otherSourceKind)).any {
        PlaybackSegmentSource.Emby !in sourcePreferences[it].disabled && negotiated?.get(it)?.allowsPrompt != true
    }
    val fetchEmbyNow = waitingForIdentity || embyRequested && initialRulesRead
    LaunchedEffect(client, run.stream, sourcePreferences, fetchEmbyNow) {
        // The local read can finish during prepare; prefer it over fetching optional chapters.
        if (run.stream.liveStreamId != null || metadata != null || !fetchEmbyNow) return@LaunchedEffect
        metadata = withTimeoutOrNull(3_000) {
            model.segmentDiscovery.metadata(client, run.stream, run.offers.size, sourcePreferences, lookupCommunityIds = false)
        } ?: PlaybackSegmentMetadata(run.stream.item, emby = PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable),
            unavailable = true)
    }
    val loadingSegments = PlaybackSegmentData(status = PlaybackSegmentStatus.Loading)
    val embyData = negotiatedAndDiscoveredSegments(negotiated, metadata?.embyFor(lookupDuration))
    val embyResults = if (sourcePreferences.enabled(PlaybackSegmentSource.Emby) && (embyData != null || embyRequested)) {
        mapOf(PlaybackSegmentSource.Emby to (embyData ?: loadingSegments))
    } else emptyMap()
    val beforeCommunity = remember(lookupDuration, rules, embyResults, sourcePreferences, isEpisode, localLoaded, episodeIdentityPending) {
        resolveWith(embyResults, lookupDuration)
    }
    val missing = lookupKinds.filter { beforeCommunity[it]?.candidate?.allowsPrompt != true &&
        beforeCommunity[it]?.candidate?.noSegment != true }
    val wantedSources = videoSegmentProviders.filter { source ->
        source != PlaybackSegmentSource.Emby &&
            (otherSourceKind?.let { source !in sourcePreferences[it].disabled } == true ||
                source == PlaybackSegmentSource.TheIntroDb && missing.any { source !in sourcePreferences[it].disabled })
    }
    var communityMetadata by remember(run.stream, sourcePreferences) {
        mutableStateOf<PlaybackSegmentMetadata?>(null)
    }
    var communityResults by remember(run.stream, sourcePreferences, lookupDuration) {
        mutableStateOf(emptyMap<PlaybackSegmentSource, PlaybackSegmentData>())
    }
    LaunchedEffect(client, run.stream, sourcePreferences, lookupDuration, localLoaded, wantedSources, metadata) {
        if (!localLoaded || lookupDuration <= 0 || wantedSources.isEmpty() || embyRequested && metadata == null) return@LaunchedEffect
        val discovery = model.segmentDiscovery
        val current = communityMetadata ?: (withTimeoutOrNull(3_000) {
            discovery.metadata(client, run.stream, run.offers.size, sourcePreferences)
        } ?: PlaybackSegmentMetadata(run.stream.item, unavailable = true)).also { communityMetadata = it }
        coroutineScope {
            for (source in wantedSources) if (source !in communityResults) launch {
                val data = withTimeoutOrNull(3_000) { discovery.external(source, current, lookupDuration) }
                    ?: PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable)
                communityResults = communityResults + (source to data)
            }
        }
    }
    val providerResults = embyResults + wantedSources.associateWith { communityResults[it] ?: loadingSegments } + communityResults
    val resolved = remember(duration, rules, providerResults, sourcePreferences, isEpisode, localLoaded, episodeIdentityPending) {
        resolveWith(providerResults)
    }
    val segmentPass = remember(client, itemId, run.stream.sourceId) { PlaybackSegmentPass() }
    val countdown = remember(session) { PlaybackSegmentCountdown() }
    val creditsDelay by rememberUpdatedState(preferences.episodeCreditsDelaySeconds)
    val preloadAvailable by rememberUpdatedState(foreground && canAdjustPlayback && state.ready && !modalOpen && !seekingPreview)
    val creditsAhead by rememberUpdatedState(resolved.credits?.candidate
        ?.takeIf { it.allowsAutoSkip && it.allowsPrompt && isEpisode && preferences.episodeCreditsMode == PlaybackSegmentMode.Auto }
        ?.segments.orEmpty())
    val advanceAhead by rememberUpdatedState(resolved.terminalCredits()?.takeIf {
        isEpisode && preferences.episodeCreditsMode == PlaybackSegmentMode.Auto && preferences.autoplayNextEpisode && hasNextEpisode
    })
    LaunchedEffect(preloadAvailable, advanceAhead) {
        preloader.pause()
        session.disk?.pause()
    }
    LaunchedEffect(session, preloadTarget) {
        val disk = session.disk
        if (preloadTarget == null) preloader.update(null, false, 0, model::prepareNextEpisode)
        if (disk == null && preloadTarget == null) return@LaunchedEffect
        val diskGate = disk?.let { PlaybackReadAheadGate() }
        try {
            while (!state.released) {
                val position = player.contentPosition
                val duration = player.duration
                val speed = player.playbackParameters.speed
                val mode = when {
                    !preloadAvailable || player.playbackState != Player.STATE_READY -> PlaybackReadAheadMode.Stopped
                    player.isPlaying -> PlaybackReadAheadMode.Playing
                    !player.playWhenReady && player.isCurrentMediaItemSeekable -> PlaybackReadAheadMode.Paused
                    else -> PlaybackReadAheadMode.Stopped
                }
                val playing = mode == PlaybackReadAheadMode.Playing
                val memory = player.contentBufferedPosition
                val window = disk?.window
                val availableUntil = maxOf(memory, window?.endFor(position, memory) ?: 0)
                val mayLoad = diskGate?.update(position, availableUntil, duration, mode, speed) == true
                val advanceAt = advanceAhead?.takeIf { segmentPass.canSkip(it, enabled = true, playing = playing) }
                    ?.let { countdown.forReadAhead(it, creditsDelay, position, speed)?.startMs }
                val canRead = preloadTarget != null && canReadNextEpisode(
                    preloadTarget.settings.thresholdPercent, position, duration, availableUntil, playing, speed, advanceAt,
                )
                val freeForNext = preferences.cacheSize.bytes - (window?.bytes ?: 0)
                preloader.update(preloadTarget, canRead, freeForNext, model::prepareNextEpisode)
                if (disk != null && mode != PlaybackReadAheadMode.Stopped && duration > 0) {
                    val marked = creditsAhead.firstOrNull { !it.toEnd && it.endMs != null && position < it.endMs }
                    val autoSkip = marked != null && segmentPass.canSkip(marked, enabled = true, playing = playing)
                    val credits = if (autoSkip) countdown.forReadAhead(marked, creditsDelay, position, speed)
                        else marked
                    val landing = playbackCreditsLandingMs(position, availableUntil, duration, credits, autoSkip)
                    val usefulEnd = playbackUsefulEnd(position, duration, credits, autoSkip, speed)
                    val stop = minOf(advanceAt ?: duration,
                        if (landing != null && credits != null) minOf(usefulEnd, credits.startMs) else usefulEnd)
                    val reserve = if (canRead) preloader.diskReservation else preloader.warmth.diskBytes
                    disk.tick(preloadScope, position, memory, duration, stop, landing, reserve,
                        mayLoad, paused = mode == PlaybackReadAheadMode.Paused)
                } else disk?.pause()
                delay(350)
            }
        } finally {
            preloader.pause()
            disk?.pause()
        }
    }
    var segmentCue by remember(run.id) { mutableStateOf<PlaybackSegmentAction?>(null) }
    val remainingDelay = remember(session) { mutableLongStateOf(0L) }
    val countingDown by remember(session) { derivedStateOf { remainingDelay.longValue > 0 } }
    val undoIntroMs = state.undoIntroMs
    val segmentAction = if (!canSeek || segmentKey == null || seekingPreview) null else when {
        countingDown -> segmentCue?.cue?.label
        undoIntroMs != null -> R.string.segments_intro_undo
        else -> segmentCue?.cue?.label
    }
    val showVersions = !terminal && run.offers.size >= 2
    val showSegments = !terminal && state.seekable && duration > 0 && segmentKey != null
    val showMore = showVersions
    val showRetry = state.failure != null && state.failure != R.string.tv_playback_authentication
    val retryEnabled = showRetry && !switching && !blocked && !state.finishing
    val playbackButtons = remember(canAdjustPlayback, previous != null, next != null, showMore, showSegments, speedEnabled, retryEnabled) {
        buildList {
            if (canAdjustPlayback) {
                if (previous != null) add(DockTarget.Previous)
                add(DockTarget.Play)
                if (next != null) add(DockTarget.Next)
                add(DockTarget.Subtitle)
                add(DockTarget.Danmaku)
                add(DockTarget.Audio)
                if (showSegments) add(DockTarget.Segment)
                if (showMore) add(DockTarget.More)
                if (speedEnabled) add(DockTarget.Speed)
            } else if (retryEnabled) {
                add(DockTarget.Retry)
            }
        }
    }
    val returnToDock = lastButton.takeIf { it in playbackButtons }
        ?: when {
            canAdjustPlayback -> DockTarget.Play
            retryEnabled -> DockTarget.Retry
            else -> DockTarget.Info
        }
    val topOfRail = if (queueEnabled) DockTarget.Queue else DockTarget.Capture.takeIf { captureEnabled }
    val bottomOfRail = if (captureEnabled) DockTarget.Capture else topOfRail
    val observed = state.ready && state.observedTracks
    val options by remember(session, run.offers) {
        derivedStateOf { session.trackState.options(run.offers, observed = state.ready && state.observedTracks) }
    }
    var previousOptions by remember { mutableStateOf<PlaybackOptions?>(null) }
    SideEffect { if (observed) previousOptions = options }
    val waitingForTracks = !observed && previousOptions != null
    val panelOptions = remember(options, previousOptions, waitingForTracks) {
        if (waitingForTracks) previousOptions?.withoutSelection() ?: options else options
    }

    fun touchActivity() { activity++ }
    fun showControls(target: DockTarget) {
        preview.cancel()
        quickSeekFeedback = null
        pictureFeedback = null
        focusRequest = target
        controls = true
        touchActivity()
    }

    fun hideControls() {
        focusRequest = DockTarget.Picture
        controls = false
        touchActivity()
    }

    fun togglePlayback() {
        if (!canAdjustPlayback) return
        if (player.playWhenReady) session.pause() else if (foreground) player.play()
        touchActivity()
    }

    fun openPanel(target: PlaybackPanel) {
        preloader.pause()
        session.disk?.pause()
        preview.cancel()
        panel = target
        touchActivity()
    }

    fun openQuickMenu(menu: QuickMenu) {
        if (menu == QuickMenu.Segments) {
            if (!canSeek) return
            segmentOrigin = session.checkpoint()
            segmentSeeking = false
            session.beginSegmentPreview()
        }
        preloader.pause()
        session.disk?.pause()
        preview.cancel()
        quickMenu = menu
        touchActivity()
    }

    fun previewSegment(positionMs: Long?, play: Boolean) {
        val origin = segmentOrigin ?: return
        if (state.released || quickMenu != QuickMenu.Segments || positionMs == null && !segmentSeeking) return
        val target = if (positionMs == null) origin.positionMs
            else positionMs.coerceIn(0, (state.duration - 1).coerceAtLeast(0))
        if (target < state.duration) {
            state.reachedEnd = false
            state.naturalEndAtMs = null
        }
        session.pause()
        player.seekTo(target)
        segmentSeeking = positionMs != null
        if (play && foreground) player.play()
    }

    fun saveSegment(
        kind: PlaybackSegmentKind, range: PlaybackSegment, target: PlaybackSegmentScope, once: Boolean,
        onSaved: () -> Unit = {},
    ): Boolean {
        val edits = segmentEdits ?: return false
        segmentSaveRejected = true
        if (state.released || range.isDraft || !range.fits(duration) ||
            range.toEnd && (!isEpisode || kind != PlaybackSegmentKind.Credits)) return false
        val actual = if (range.toEnd) range.copy(endMs = duration) else range
        val finish = checkNotNull(actual.endMs)
        val opposite = if (kind == PlaybackSegmentKind.Intro) PlaybackSegmentKind.Credits else PlaybackSegmentKind.Intro
        val otherMark = rules?.episode?.get(opposite)?.takeUnless { it.isDraft }
        if (target == PlaybackSegmentScope.Episode && otherMark != null &&
            actual.startMs < (otherMark.endMs ?: duration) && otherMark.startMs < finish) return false
        fun applied() {
            if (!state.active || state.released || model.playback?.id != run.id) return
            // Recording inside a range must not jump as soon as the editor closes. Preview seeking is not playback seeking.
            val original = segmentOrigin?.positionMs
            if (original != null) {
                if (original in actual.startMs until finish) segmentPass.suppress(actual)
                resolved[kind]?.candidate?.segments?.forEach {
                    if (original in it.startMs until (it.endMs ?: it.startMs)) segmentPass.suppress(it)
                }
            }
            if (!once && target == PlaybackSegmentScope.Episode && overrideMarks != null) {
                sourceOverrides[run.stream.sourceId] = overrideMarks.without(kind)
            }
            previewSegment(null, play = false)
            onSaved()
        }
        val accepted = if (once) {
            val next = (overrideMarks ?: PlaybackSegmentMarks()).withRange(kind, range, duration) ?: return false
            sourceOverrides[run.stream.sourceId] = next
            applied()
            true
        } else edits.saveRange(segmentScope, kind, range, target, onSaved = ::applied)
        if (accepted) segmentSaveRejected = false
        return accepted
    }

    fun closeQuickMenu(menu: QuickMenu) {
        if (quickMenu != menu) return
        if ((menu == QuickMenu.Subtitle || menu == QuickMenu.Audio) && model.playbackSwitching) model.cancelPlaybackSwitch(run.id)
        if (menu == QuickMenu.Speed) state.speedRejected = false
        if (menu == QuickMenu.Segments) {
            if (!state.active || model.playback?.id != run.id) return
            otherSourceKind = null
            previewSegment(null, play = false)
            val origin = segmentOrigin
            segmentOrigin = null
            segmentSaveRejected = false
            segmentEdits?.clearNotice()
            if (!state.released) {
                session.endSegmentPreview()
                if (origin?.play == true && lifecycle.currentState == Lifecycle.State.RESUMED &&
                    !model.playbackSwitching && model.playbackReplacement == null && model.prompt == null) player.play()
            }
        }
        quickMenu = null
        focusRequest = if (menu == QuickMenu.More && !showMore || menu == QuickMenu.Segments && !showSegments) returnToDock
            else menu.target
        touchActivity()
    }

    LaunchedEffect(showMore, showSegments) {
        if (!showMore && quickMenu == QuickMenu.More) closeQuickMenu(QuickMenu.More)
        if (!showSegments && quickMenu == QuickMenu.Segments) closeQuickMenu(QuickMenu.Segments)
    }

    fun applySpeed(custom: Float?, manual: Boolean) {
        if (!speedEnabled || !state.active || model.playback?.id != run.id) return
        val rate = custom ?: preferences.defaultPlaybackRate
        val seekable = state.seekable
        if (!manual) {
            // 压缩音轨切换到 PCM 需要可定位。首帧早于时间轴时，等可定位后再试一次。
            if (state.attemptedRate == rate && !(state.retryRateWhenSeekable && seekable)) return
            state.attemptedRate = rate
            state.retryRateWhenSeekable = false
        }
        state.speedRejected = false
        fun complete(applied: Boolean) {
            if (!state.active || state.released || model.playback?.id != run.id) return
            playbackRate = player.playbackParameters.speed
            state.speedRejected = !applied || playbackRate != rate
            if (!manual) {
                state.retryRateWhenSeekable = state.speedRejected && !seekable
            } else if (!state.speedRejected) {
                state.attemptedRate = rate
                state.retryRateWhenSeekable = false
                rateSelection.rememberApplied(custom)
                closeQuickMenu(QuickMenu.Speed)
            }
        }
        if (player.playbackParameters.speed == rate) complete(true)
        else session.setPlaybackRate(rate, ::complete)
    }

    fun selectSpeed(id: String) {
        if (id == FollowGlobalRate) applySpeed(null, manual = true)
        else id.playbackRateOrNull()?.let { applySpeed(it, manual = true) }
    }

    fun requestQueueItem(id: String, playAfterEnd: Boolean, previousEndAtMs: Long? = null,
        creditsTransition: PlaybackCreditsTransition? = null,
        automatic: Boolean = false): Boolean {
        if (!queueEnabled) return false
        val original = session.checkpoint()
        val checkpoint = if (playAfterEnd) original.copy(play = true) else original
        val plan = preloader.planFor(run.id, id)
        if (!model.requestPlaybackItem(run.id, checkpoint, id, plan, previousEndAtMs, creditsTransition,
                automaticSegment = automatic)) return false
        preloader.reserve(plan?.takeIf { model.playbackReplacement?.stream === it.stream })
        if (panel == null && creditsTransition == null) focusRequest = DockTarget.Play
        state.pending = original
        state.silentAdvance = automatic
        session.pause()
        touchActivity()
        return true
    }

    fun selectQueueItem(id: String) {
        requestQueueItem(id, playAfterEnd = state.ended)
    }

    fun dockModifier(target: DockTarget): Modifier = Modifier
        .focusRequester(focus.getValue(target))
        .onFocusChanged {
            if (it.isFocused) {
                focusedSegmentDock = target == DockTarget.SegmentAction
                if (input.remote && !input.preserveAnchor && target in playbackButtons) lastButton = target
            }
        }
        .focusProperties {
            canFocus = !modalOpen
            val index = playbackButtons.indexOf(target)
            if (index >= 0) {
                // The rightmost dock action sits below the rail, not below the timeline's center.
                val above = bottomOfRail.takeIf { index == playbackButtons.lastIndex && target != DockTarget.Retry }
                up = focus.getValue(above ?: if (canSeek) DockTarget.Timeline else DockTarget.Info)
                left = playbackButtons.getOrNull(index - 1)?.let(focus::getValue) ?: FocusRequester.Cancel
                right = playbackButtons.getOrNull(index + 1)?.let(focus::getValue)
                    ?: topOfRail?.let(focus::getValue) ?: FocusRequester.Cancel
                down = FocusRequester.Cancel
            }
            when (target) {
                DockTarget.SegmentAction -> {
                    up = focus.getValue(DockTarget.Info)
                    down = focus.getValue(DockTarget.Timeline)
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }
                DockTarget.Info, DockTarget.Pip, DockTarget.Return -> {
                    val below = if (target == DockTarget.Info) topOfRail else null
                    val fallback = if (canSeek) DockTarget.Timeline else returnToDock
                    down = (below ?: fallback).takeUnless { it == target }?.let(focus::getValue) ?: FocusRequester.Cancel
                    left = when (target) {
                        DockTarget.Info -> focus.getValue(if (pipButton) DockTarget.Pip else DockTarget.Return)
                        DockTarget.Pip -> focus.getValue(DockTarget.Return)
                        else -> FocusRequester.Cancel
                    }
                    right = when (target) {
                        DockTarget.Return -> focus.getValue(if (pipButton) DockTarget.Pip else DockTarget.Info)
                        DockTarget.Pip -> focus.getValue(DockTarget.Info)
                        else -> FocusRequester.Cancel
                    }
                    up = FocusRequester.Cancel
                }
                DockTarget.Queue, DockTarget.Capture -> {
                    left = focus.getValue(returnToDock)
                    right = FocusRequester.Cancel
                    up = focus.getValue(if (target == DockTarget.Capture && queueEnabled) DockTarget.Queue else DockTarget.Info)
                    down = focus.getValue(if (target == DockTarget.Queue && captureEnabled) DockTarget.Capture
                        else playbackButtons.lastOrNull() ?: DockTarget.Info)
                }
                else -> Unit
            }
        }
    fun closePanel() {
        val current = panel ?: return
        if ((current == PlaybackPanel.Queue || current == PlaybackPanel.Versions) && model.playbackSwitching) {
            model.cancelPlaybackSwitch(run.id)
        }
        when (current) {
            PlaybackPanel.Versions -> {
                panel = null
                if (showMore) {
                    quickMenu = QuickMenu.More
                } else {
                    focusRequest = returnToDock
                }
            }
            PlaybackPanel.Queue, PlaybackPanel.Diagnostics -> {
                panel = null
                focusRequest = if (current == PlaybackPanel.Queue) DockTarget.Queue else DockTarget.Info
            }
        }
        touchActivity()
    }
    fun exit() {
        if (state.finishing) return
        state.finishing = true
        val position = session.checkpoint().positionMs.takeIf { state.ready && state.seekable && !state.reachedEnd }
        state.released = true
        val reports = session.finish()
        if (state.active) model.closePlayback(run.id, position, reports)
    }
    if (pip != null && pipSupported) {
        DisposableEffect(pip, session) {
            pip.attach(session) {
                if (state.active && !state.released && model.playback?.id == run.id) exit()
            }
            onDispose { pip.detach(session) }
        }
    }
    fun switch(source: String, choice: EmbyTrackChoice, group: PlaybackOptionGroup) {
        if (!available || switching) return
        val checkpoint = session.checkpoint()
        state.pending = checkpoint
        session.pause()
        if (!model.requestPlaybackSwitch(run.id, checkpoint, source, choice, group)) {
            state.pending = null
            if (checkpoint.play && foreground) player.play()
        }
        touchActivity()
    }
    fun choose(group: PlaybackOptionGroup, id: String) {
        if (!available || switching || terminal) return
        if (group == PlaybackOptionGroup.SUBTITLE) manualSubtitleSelection = true
        state.notice = null
        val actual = session.trackState.actual
        when {
            group == PlaybackOptionGroup.VERSION -> if (id != run.stream.sourceId && run.offers.any { it.sourceId == id }) {
                switch(id, EmbyTrackChoice(), group)
            }
            group == PlaybackOptionGroup.AUDIO && id.startsWith("server:") -> {
                val index = id.removePrefix("server:").toIntOrNull() ?: return
                if (run.stream.tracks.any { !it.subtitle && it.index == index }) {
                    if (index == actual.audioIndex) model.rememberPlaybackTrack(run.id, group, index)
                    else switch(run.stream.sourceId, actual.copy(audioIndex = index), group)
                }
            }
            group == PlaybackOptionGroup.SUBTITLE && id.startsWith("sidecar:") -> {
                val index = id.removePrefix("sidecar:").toIntOrNull() ?: return
                if (run.stream.tracks.any { it.index == index && session.trackState.canLoadSidecar(it) })
                    switch(run.stream.sourceId, actual.copy(subtitleIndex = index), group)
            }
            group == PlaybackOptionGroup.SUBTITLE && id == SubtitleOff.toString() && session.trackState.attachedSidecar != null ->
                switch(run.stream.sourceId, actual.copy(subtitleIndex = SubtitleOff), group)
            else -> session.trackState.select(player, group, id)?.let {
                if (it.online) model.rememberOnlineSubtitle(run.id, session.onlineSubtitleReleaseKey)
                else model.rememberPlaybackTrack(run.id, group, it.index)
            }
        }
        touchActivity()
    }
    fun seekPlayback(position: Long) {
        if (!canSeek) return
        preloader.pause()
        session.disk?.pause(forSeek = true)
        state.position = position.coerceIn(0, state.duration)
        state.bufferedPosition = state.position
        state.diskBufferedPosition = 0
        state.endedBySeek = state.position == state.duration
        session.setEndSeek(state.endedBySeek)
        player.seekTo(state.position)
        touchActivity()
    }

    fun clearCountdown() {
        countdown.reset()
        remainingDelay.longValue = 0
    }

    fun seek(position: Long) {
        if (!canSeek) return
        val from = player.currentPosition
        val introRanges = resolved.intro?.candidate?.segments.orEmpty()
        val creditsRanges = resolved.credits?.candidate?.segments.orEmpty()
        segmentPass.onUserSeek(from, position, introRanges + creditsRanges)
        if (countingDown) segmentCue = null
        clearCountdown()
        state.undoIntroMs = null
        seekPlayback(position)
    }

    fun commitQuickSeek(position: Long, eventTime: Long) {
        if (!canSeek) return
        val target = position.coerceIn(0, state.duration)
        seek(target)
        pictureFeedback = null
        quickSeekFeedback = QuickSeekFeedback(target, eventTime)
    }

    fun pictureDoubleTap(action: PictureDoubleTapAction) {
        if (action == PictureDoubleTapAction.TogglePlayback) {
            if (!canAdjustPlayback) return
            val wasPlaying = player.playWhenReady
            togglePlayback()
            quickSeekFeedback = null
            pictureFeedback = PictureFeedback(if (wasPlaying) R.string.tv_playback_pause else R.string.tv_playback_play)
        } else if (canSeek) {
            val position = player.currentPosition.coerceIn(0, state.duration)
            val step = preferences.seekStepSeconds * 1_000L * if (action == PictureDoubleTapAction.Rewind) -1 else 1
            commitQuickSeek(position + step.coerceIn(-position, state.duration - position), SystemClock.uptimeMillis())
        }
    }

    fun beginPictureDrag(kind: PictureDragKind): PictureDrag? {
        if (kind == PictureDragKind.Seek) {
            if (!canSeek) return null
            val duration = state.duration
            val from = player.currentPosition.coerceIn(0, duration)
            val gesture = preview.touchDown(from, duration)
            quickSeekFeedback = null
            pictureFeedback = null
            return object : PictureDrag {
                override fun move(fraction: Float) = preview.touchMove(gesture, pictureSeekTarget(from, duration, fraction))
                override fun finish(commit: Boolean) {
                    if (commit) preview.touchUp(gesture)?.let { commitQuickSeek(it, SystemClock.uptimeMillis()) }
                    else preview.touchCancel(gesture)
                }
            }
        }

        val brightness = kind == PictureDragKind.Brightness
        val adjust = (if (brightness) pictureLevels?.startBrightness() else pictureLevels?.startVolume()) ?: return null
        val label = if (brightness) R.string.tv_playback_touch_brightness else R.string.tv_playback_touch_volume
        adjustingLevel = true
        quickSeekFeedback = null
        pictureFeedback = null
        return object : PictureDrag {
            override fun move(fraction: Float) {
                val percent = adjust(fraction) ?: return
                if (pictureFeedback?.percent != percent) pictureFeedback = PictureFeedback(label, percent)
            }

            override fun finish(commit: Boolean) {
                adjustingLevel = false
                if (!commit) pictureFeedback = null
            }
        }
    }

    fun currentSegment(positionMs: Long): PlaybackSegmentAction? =
        resolved.actionAt(positionMs, isEpisode, preferences.autoplayNextEpisode, hasNextEpisode)

    fun mode(action: PlaybackSegmentAction): PlaybackSegmentMode {
        val configured = action.modeFor(preferences, isEpisode)
        return if (configured == PlaybackSegmentMode.Auto && segmentPass.isSuppressed(action.range))
            PlaybackSegmentMode.Prompt else configured
    }

    suspend fun finishEnded(terminalCredits: PlaybackSegmentAction? = null, manual: Boolean = false) {
        if (state.ended || state.released || model.playbackSwitching || model.playbackReplacement != null) return
        val natural = terminalCredits == null
        if (!natural && (!canSeek || seekingPreview || !foreground || !manual && !player.isPlaying)) return
        val successor = if (preferences.autoplayNextEpisode) model.playbackQueue.nextAfter(itemId)?.takeIf { it.playable } else null
        val completedAt = terminalCredits?.range?.endMs
        if (!natural) {
            val range = checkNotNull(terminalCredits).range
            if (completedAt != state.duration || player.currentPosition !in range.startMs until state.duration) return
            // A partially loaded/failed queue is not proof that the episode is the last one.
            if (!manual && preferences.autoplayNextEpisode && successor == null &&
                (model.playbackQueue.loading || model.playbackQueue.error != null)) return
            segmentPass.suppress(range)
            segmentCue = null
            if (successor != null) {
                val checkpoint = session.checkpoint()
                requestQueueItem(successor.id, playAfterEnd = true,
                    creditsTransition = PlaybackCreditsTransition(itemId, checkpoint, range), automatic = !manual)
                return
            }
        } else if (preferences.autoplayNextEpisode && !state.autoNextAttempted && state.ready && foreground &&
            !state.endedBySeek && isEpisode && !modalOpen) {
            val nextAtEnd = successor ?: if (model.playbackQueue.loading) {
                state.awaitingNext = true
                try {
                    awaitPlaybackSuccessor(snapshotFlow { model.playbackQueue }, itemId)?.takeIf { it.playable }
                } finally {
                    state.awaitingNext = false
                }
            } else null
            if (state.released || !state.reachedEnd || model.playbackSwitching || model.playbackReplacement != null) return
            if (nextAtEnd != null && foreground) {
                state.autoNextAttempted = true
                if (requestQueueItem(nextAtEnd.id, playAfterEnd = true, previousEndAtMs = state.naturalEndAtMs)) return
            }
        }
        state.ended = true
        focusRequest = DockTarget.Return
        controls = true
        panel = null
        quickMenu = null
        state.released = true
        session.finish(completedAt)
    }

    suspend fun performSegmentAction(action: PlaybackSegmentAction, manual: Boolean) {
        if (!canSeek || seekingPreview || !foreground) return
        val current = player.currentPosition
        val range = action.range
        val end = range.endMs ?: return
        if (current !in range.startMs until end) return
        if (range.toEnd) {
            finishEnded(action, manual)
        } else {
            segmentPass.suppress(range)
            state.undoIntroMs = current.takeIf { action.kind == PlaybackSegmentKind.Intro }
            segmentCue = null
            seekPlayback(end)
        }
    }

    fun cancelCountdown() {
        val action = segmentCue ?: return
        if (!countingDown) return
        segmentPass.suppress(action.range)
        state.requestedSegmentAction = null
        clearCountdown()
        if (controls && focusedSegmentDock) focusRequest = DockTarget.SegmentAction
        touchActivity()
    }

    fun canSkipManually(action: PlaybackSegmentAction): Boolean = when (mode(action)) {
        PlaybackSegmentMode.Off -> false
        PlaybackSegmentMode.Prompt -> true
        PlaybackSegmentMode.Auto -> countingDown && segmentCue == action
    }

    fun activateSegmentAction() {
        if (!canSeek || seekingPreview) return
        if (!countingDown) state.undoIntroMs?.let { position ->
            segmentCue = currentSegment(position)
            state.undoIntroMs = null
            seekPlayback(position)
            return
        }
        currentSegment(player.currentPosition)?.takeIf(::canSkipManually)?.let {
            state.requestedSegmentAction = it
        }
    }

    fun requestVisibleSegmentAction(): Boolean {
        if (!canSeek || seekingPreview || !resumed || !windowFocused || controls || modalOpen ||
            state.requestedSegmentAction != null) return false
        val visible = segmentCue ?: return false
        val current = currentSegment(player.currentPosition) ?: return false
        if (current != visible || !canSkipManually(current)) return false
        state.requestedSegmentAction = current
        return true
    }

    val pausedSegmentPosition = if (state.playing) 0L else state.position
    LaunchedEffect(session, resolved, canSeek, foreground, state.playing, pausedSegmentPosition, hasNextEpisode,
        seekingPreview, preferences.introMode, preferences.episodeCreditsMode, preferences.movieCreditsMode,
        preferences.introDelaySeconds, preferences.episodeCreditsDelaySeconds, preferences.movieCreditsDelaySeconds,
        preferences.autoplayNextEpisode, queue.loading, queue.error, state.requestedSegmentAction) {
        if (!canSeek || !foreground || seekingPreview || resolved.intro == null && resolved.credits == null) {
            countdown.pause(SystemClock.elapsedRealtime())
            remainingDelay.longValue = 0
            segmentCue = null
            state.requestedSegmentAction = null
            return@LaunchedEffect
        }
        do {
            val position = player.currentPosition
            val action = currentSegment(position)
            val requested = state.requestedSegmentAction
            if (requested != null) {
                if (action == requested && canSkipManually(requested)) {
                    clearCountdown()
                    performSegmentAction(requested, manual = true)
                }
                state.requestedSegmentAction = null
                return@LaunchedEffect
            }
            val effectiveMode = action?.let(::mode)
            val automatic = action?.takeIf { effectiveMode == PlaybackSegmentMode.Auto }
            val seconds = automatic?.let { preferences.segmentDelaySeconds(it.kind, isEpisode) } ?: 0
            val remaining = countdown.tick(automatic?.range, seconds, player.isPlaying, SystemClock.elapsedRealtime())
            if (automatic != null && remaining > 0 &&
                automatic.range.delayedSkipPosition(position, remaining, player.playbackParameters.speed) == null) {
                segmentPass.suppress(automatic.range)
                clearCountdown()
                segmentCue = automatic
            } else {
                remainingDelay.longValue = remaining
                segmentCue = action.takeIf { effectiveMode == PlaybackSegmentMode.Prompt || remaining > 0 }
                if (automatic != null && remaining == 0L && player.isPlaying && !state.reachedEnd) {
                    performSegmentAction(automatic, manual = false)
                }
            }
            if (!player.isPlaying || state.released) break
            delay(if (countingDown) minOf(remaining, 100L) else 250L)
        } while (true)
    }
    LaunchedEffect(session, undoIntroMs) {
        if (undoIntroMs != null) {
            delay(8_000)
            state.undoIntroMs = null
        }
    }
    LaunchedEffect(session, state.reachedEnd, undoIntroMs, session.checkingIntroStart, switching, blocked, foreground, modalOpen,
        preferences.autoplayNextEpisode) {
        if (state.reachedEnd && undoIntroMs == null && !session.checkingIntroStart && !switching && !blocked && !modalOpen)
            finishEnded()
    }
    DisposableEffect(session) {
        fun valid() = state.active && model.playback?.id == run.id && !state.released
        fun fail(label: Int, allowFallback: Boolean = true) {
            if (!valid() || state.failure != null) return
            state.failure = label
            val checkpoint = segmentOrigin ?: session.checkpoint()
            state.failureCheckpoint = checkpoint
            session.pause()
            focusRequest = DockTarget.Return
            controls = true
            if (allowFallback) model.playbackSourceFailed(run.id, checkpoint)
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!valid()) return
                state.playing = player.isPlaying
                if (!state.playing) {
                    countdown.pause(SystemClock.elapsedRealtime())
                    preloader.pause()
                }
                if (player.playbackState != Player.STATE_READY || player.playWhenReady && !player.isPlaying)
                    session.disk?.pause()
                state.intendsToPlay = player.playWhenReady
                state.buffering = player.playbackState == Player.STATE_BUFFERING
                val reachedEnd = player.playbackState == Player.STATE_ENDED
                if (reachedEnd && !state.reachedEnd && !state.endedBySeek && !session.checkingIntroStart && state.ready) {
                    state.naturalEndAtMs = SystemClock.elapsedRealtime()
                } else if (!reachedEnd) state.naturalEndAtMs = null
                state.reachedEnd = reachedEnd
                state.position = player.currentPosition.coerceAtLeast(0)
                state.bufferedPosition = player.contentBufferedPosition
                state.duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0
                preview.limitToDuration(state.duration)
                state.seekable = player.isCurrentMediaItemSeekable
                state.speedAvailable = player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)
                if (player.playbackState == Player.STATE_READY && !player.currentTracks.isEmpty) state.observedTracks = true
                session.view?.keepScreenOn = player.isPlaying
                if (session.checkingIntroStart &&
                    (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_ENDED)) {
                    val current = model.playbackSettings.value
                    val intro = session.confirmIntroStart(segmentStore.revision, current.preloadIntroMode, current.segmentSources)
                    if (intro != null) {
                        segmentPass.suppress(intro)
                        val original = run.stream.startPositionMs.coerceAtLeast(0)
                        state.undoIntroMs = original
                    }
                    if (session.checkingIntroStart || player.playbackState != Player.STATE_READY) return
                    state.reachedEnd = false
                }
                if (player.playbackState == Player.STATE_READY) {
                    if (player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
                        // Wait for the startup override before resuming or reporting the first tracks to Emby.
                        if (session.trackState.waitingForInitialChoice) return
                        // The first usable source can be a replacement after intro-start recovery.
                        if (foreground && !model.playbackSwitching && model.prompt == null) session.resumeInitially()
                        if (!state.ready) {
                            state.ready = true
                            session.started()
                        }
                        session.observePlaybackRate()
                        if (player.playbackState != Player.STATE_READY) return
                        val choice = run.trackIntent?.choice
                        val actual = session.trackState.actual
                        if ((choice?.audioIndex == null || choice.audioIndex == actual.audioIndex) &&
                            (choice?.subtitleIndex == null || choice.subtitleIndex == actual.subtitleIndex)) {
                            model.playbackReady(run.id)
                        }
                    } else if (!session.recoverPlaybackRate() && !session.retryWithHdr10BaseLayer()) {
                        fail(R.string.playback_no_video)
                    }
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (valid() && videoSize.height > 0) {
                    state.videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }
            override fun onTracksChanged(tracks: Tracks) {
                if (!valid()) return
                state.captionTrackStyle = tracks.groups.firstNotNullOfOrNull { group ->
                    if (group.type != C.TRACK_TYPE_TEXT) return@firstNotNullOfOrNull null
                    val index = (0 until group.length).firstOrNull(group::isTrackSelected) ?: return@firstNotNullOfOrNull null
                    val format = group.getTrackFormat(index)
                    val mime = if (format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) format.codecs
                        else format.sampleMimeType
                    playbackCaptionTrackStyle(mime)
                } ?: PlaybackCaptionTrackStyle.None
                state.notice = session.trackState.update(player, tracks)
                session.trackState.consumeEvents(session::progress)
            }
            override fun onCues(cueGroup: CueGroup) {
                if (!valid()) return
                state.bottomTextCues = cueGroup.cues.isNotEmpty() && cueGroup.cues.all { cue ->
                    cue.text != null && (cue.line == Cue.DIMEN_UNSET ||
                        cue.lineType == Cue.LINE_TYPE_NUMBER && cue.line < 0)
                }
                state.subtitleCues = if (state.bottomTextCues) cueGroup.cues else emptyList()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (valid()) {
                    state.intendsToPlay = playWhenReady
                    session.progress(if (playWhenReady) "Unpause" else "Pause")
                }
            }
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                if (!valid() || session.changingPlaybackRate) return
                playbackRate = playbackParameters.speed
                session.progress("PlaybackRateChange")
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (valid() && reason == Player.DISCONTINUITY_REASON_SEEK) session.progress("TimeUpdate")
            }
            override fun onPlayerError(error: PlaybackException) {
                if (!valid()) return
                val authentication = generateSequence(error as Throwable?) { it.cause }.take(32)
                    .any { it is EmbyMediaAuthenticationException }
                if (authentication) {
                    state.failure = R.string.tv_playback_authentication
                    focusRequest = DockTarget.Return
                    controls = true
                    state.released = true
                    session.finish()
                    model.playbackAuthenticationFailed(client)
                } else if (session.recoverOnlineSubtitle(error)) {
                    showControls(DockTarget.Subtitle)
                } else if (!session.recoverDiskWindow(error) && !session.recoverPlaybackRate() &&
                    !session.retryWithHdr10BaseLayer(error) && !session.recoverIntroStart()) {
                    fail(if (error.errorCode in 4000..4999) R.string.tv_playback_decode_failed else R.string.tv_playback_source_failed,
                        allowFallback = error.errorCode in 2000..5999)
                }
            }
        }
        player.addListener(listener)
        run.restoredRange?.let(segmentPass::suppress)
        session.prepare(run.playOnStart && foreground, resumeOnFirstForeground = run.playOnStart && !foreground)
        onDispose {
            state.active = false
            preview.cancel()
            player.removeListener(listener)
            session.finish()
        }
    }

    LaunchedEffect(rateSelection, identity.seriesId) {
        rateSelection.resolveSeries(identity.seriesId)
    }
    val waitingForRateScope = isEpisode && !rateSelection.forSeries && run.stream.liveStreamId == null &&
        (!identity.seriesId.isNullOrBlank() || metadata == null)
    LaunchedEffect(session, speedEnabled, state.seekable, foreground, modalOpen, seekingPreview, waitingForRateScope,
        rateSelection.customRate, preferences.defaultPlaybackRate) {
        // 不阻塞起播。避免在手势、菜单或音频重配中恢复倍速，失败后本次会话不循环重试。
        if (speedEnabled && foreground && !modalOpen && !seekingPreview && !waitingForRateScope)
            applySpeed(rateSelection.customRate, manual = false)
    }

    var returningFromPip by remember { mutableStateOf(false) }
    LaunchedEffect(session, resumed, foreground, started, inPip, autoPip) {
        // 展开小窗时系统可能先退出 PiP，之后才恢复 Activity。此间不能把正在播放的视频暂停。
        returningFromPip = started && (inPip || returningFromPip && !resumed)
        if (!state.released) {
            if (!started || (!resumed && !returningFromPip && !autoPip)) session.pause()
            else if (foreground && !switching && !blocked && !terminal) session.resumeInitially()
        }
    }
    LaunchedEffect(session, switching, blocked, foreground, session.checkingIntroStart) {
        if (state.released || state.finishing) return@LaunchedEffect
        if (switching || blocked) {
            if (state.pending == null) state.pending = session.checkpoint()
            session.disk?.pause()
            session.pause()
        } else state.pending?.let { checkpoint ->
            when {
                state.reachedEnd -> state.pending = null
                !checkpoint.play || terminal -> state.pending = null
                foreground && !session.checkingIntroStart -> {
                    state.pending = null
                    player.play()
                }
            }
        }
    }
    LaunchedEffect(session, foreground) {
        if (!foreground) {
            preloader.pause()
            session.disk?.pause()
        }
    }
    val replacement = model.playbackReplacement
    LaunchedEffect(session, replacement?.id) {
        if (replacement == null || state.finishing || !state.active ||
            model.playback?.id != run.id || model.playbackReplacement?.id != replacement.id) return@LaunchedEffect
        val transition = replacement.creditsTransition?.takeIf { replacement.stream.item.id != itemId }
        if (transition != null) {
            val action = currentSegment(transition.checkpoint.positionMs)
            if (transition.itemId != itemId || action?.range != transition.range || action.cue != PlaybackSegmentCue.NextEpisode ||
                state.silentAdvance && (!foreground || modalOpen || action.modeFor(preferences, isEpisode) != PlaybackSegmentMode.Auto)) {
                preloader.clear()
                model.discardPlaybackReplacement(run.id, replacement.id)
                return@LaunchedEffect
            }
        }
        if (!model.revalidatePreparedReplacement(run.id, replacement.id)) {
            preloader.clear()
            return@LaunchedEffect
        }
        state.finishing = true
        state.released = true
        val completedAt = transition?.range?.endMs
        session.finish(completedAt)
        model.commitPlaybackSwitch(run.id, replacement.id)
    }
    LaunchedEffect(session, controls, modalOpen, terminal, blocked, switching, rateChanging, state.finishing, windowFocused, canSeek, inPip,
        focusRequest, input.remoteResumed, playbackButtons, speedEnabled, queueEnabled, captureEnabled, segmentAction != null) {
        if (inPip || blocked || modalOpen || switching || rateChanging || state.finishing || !windowFocused) return@LaunchedEffect
        val requested = focusRequest ?: when {
            input.preserveAnchor -> lastButton
            controls && focusedSegmentDock && segmentAction == null -> if (canSeek) DockTarget.Timeline else returnToDock
            else -> return@LaunchedEffect
        }
        val target = when {
            !controls -> DockTarget.Picture
            requested == DockTarget.Return -> DockTarget.Return
            requested == DockTarget.Queue && queueEnabled -> DockTarget.Queue
            requested == DockTarget.Capture && captureEnabled -> DockTarget.Capture
            requested == DockTarget.Info -> DockTarget.Info
            requested == DockTarget.Timeline && canSeek -> DockTarget.Timeline
            requested == DockTarget.SegmentAction && segmentAction != null -> DockTarget.SegmentAction
            requested in playbackButtons -> requested
            terminal -> DockTarget.Return
            else -> returnToDock
        }
        input.restored()
        if (focus.getValue(target).requestFocus()) focusRequest = null
    }
    LaunchedEffect(session, windowFocused, resumed, canSeek, waitForSeek, preview.queuedMs) {
        if (!windowFocused || !resumed || (!canSeek && !waitForSeek)) {
            preview.cancel()
            quickSeekFeedback = null
        } else if (canSeek && !controls) {
            preview.takeQueued()?.let { commitQuickSeek(it, SystemClock.uptimeMillis()) }
        }
        if (!windowFocused || !resumed) wakeKey = null
    }
    LaunchedEffect(quickSeekFeedback) {
        if (quickSeekFeedback != null) {
            delay(1_400)
            quickSeekFeedback = null
        }
    }
    LaunchedEffect(pictureFeedback, adjustingLevel) {
        if (pictureFeedback != null && !adjustingLevel) {
            delay(1_400)
            pictureFeedback = null
        }
    }
    val autoHideSeconds = preferences.hideAfterSeconds
    LaunchedEffect(session, autoHideSeconds, controls, state.playing, state.buffering, modalOpen, activity,
        seekingPreview, resumed, windowFocused, terminal, blocked, switching, input.activity, input.held, input.touched,
        rateChanging, model.playbackNotice) {
        if (autoHideSeconds > 0 && controls && state.playing && !state.buffering && !modalOpen && !terminal &&
            !blocked && !switching && !rateChanging && resumed && windowFocused && !seekingPreview &&
            !input.held && !input.touched && model.playbackNotice == null) {
            delay(autoHideSeconds * 1_000L)
            hideControls()
        }
    }
    @Composable
    fun ProgressDock() {
        LaunchedEffect(session) {
            while (!state.released) {
                val position = player.currentPosition.coerceAtLeast(0)
                val buffered = player.contentBufferedPosition
                state.position = position
                state.bufferedPosition = buffered
                state.diskBufferedPosition = session.disk?.window?.endFor(position, buffered) ?: 0
                delay(1_000)
            }
        }
        PlaybackTimeline(state.position, state.duration, canSeek, preview,
            Modifier.fillMaxWidth().focusRequester(focus.getValue(DockTarget.Timeline))
                .onFocusChanged { if (it.isFocused) focusedSegmentDock = false }.focusProperties {
                    down = focus.getValue(returnToDock)
                    up = focus.getValue(if (segmentAction != null) DockTarget.SegmentAction else DockTarget.Info)
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                }, bufferedPosition = state.bufferedPosition, seekStepSeconds = preferences.seekStepSeconds,
                diskBufferedPosition = state.diskBufferedPosition, showRemainingTime = preferences.showRemainingTime,
                segments = resolved, danmakuHeatmap = if (displayDanmaku) danmakuHeatmap else null,
                // 局部函数引用的相等性不包含捕获的 canSeek，不能让控制栏保留起播时的禁用状态。
                currentPosition = { player.currentPosition }, onSeek = { seek(it) })
    }
    BackHandler(enabled = !blocked && !inPip) {
        when {
            preview.cancel() -> touchActivity()
            quickMenu != null -> quickMenu?.let(::closeQuickMenu)
            panel != null -> closePanel()
            countingDown && segmentCue != null -> cancelCountdown()
            controls && !terminal -> hideControls()
            else -> exit()
        }
    }

    PlaybackSeekKeys(!inPip && !controls && !modalOpen && resumed && windowFocused && (canSeek || waitForSeek)) { event ->
        touchActivity()
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) quickSeekFeedback = null
        val limit = lookupDuration.takeIf { it > 0 } ?: Long.MAX_VALUE
        preview.handleRemoteKey(event, limit, preferences.seekStepSeconds, currentPosition = { player.currentPosition }) {
            if (canSeek) commitQuickSeek(it, event.nativeKeyEvent.eventTime) else preview.queue(it)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { viewportHeight = it.height }.onPreviewKeyEvent { event ->
        if (blocked || state.finishing) return@onPreviewKeyEvent true
        touchActivity()
        when {
            wakeKey == event.key -> {
                if (event.type == KeyEventType.KeyUp) wakeKey = null
                true
            }
            controls || modalOpen -> false
            event.confirmation || event.key == Key.DirectionUp || event.key == Key.DirectionDown -> {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    wakeKey = event.key
                    if (!event.confirmation || !requestVisibleSegmentAction()) {
                        showControls(if (event.key == Key.DirectionUp && canSeek) DockTarget.Timeline else DockTarget.Play)
                    }
                }
                true
            }
            else -> false
        }
    }) {
        // This node is deliberately not keyed by run: one SurfaceView survives re-streams.
        AndroidView(factory = { viewContext ->
            PlayerView(viewContext).apply {
                useController = false
                isFocusable = false
                isFocusableInTouchMode = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }, update = { view ->
            if (state.released) {
                view.player = null
            } else {
                if (view.player !== player) view.player = player
                session.view = view
            }
            view.subtitleView?.let { subtitles ->
                val trackStyle = if (state.released) PlaybackCaptionTrackStyle.None else state.captionTrackStyle
                val ceiling = if (!inPip && controls && panel == null && !terminal) dockTop?.minus(captionGap) else null
                val draft = captionDraft
                captionLayout.update(
                    subtitles, trackStyle, state.subtitleCues, ceiling, draft ?: preferences.captions,
                    previewRightEdge = if (draft == null) null else viewport.width - captionPreviewReservedWidth,
                )
            }
        }, onRelease = { view -> view.subtitleView?.let(captionLayout::release) },
            modifier = Modifier.fillMaxSize())
        if (session.checkingIntroStart) Box(Modifier.fillMaxSize().background(Color.Black))
        // 小窗继续使用原来的 PlayerView 及字幕，不绘制全屏控制层。
        if (inPip) return@Box
        if (panel == null && (!controls || padTouch && !modalOpen)) {
            val picture = Modifier.fillMaxSize().then(
                if (controls) Modifier else Modifier.focusRequester(focus.getValue(DockTarget.Picture)).focusable(),
            )
            val gestures = if (padTouch && available && !terminal && !modalOpen && resumed && windowFocused) {
                picture.playbackPictureGestures(
                    playbackId = run.id,
                    doubleTapSlop = doubleTapSlop,
                    onTap = { if (controls) hideControls() else showControls(DockTarget.Play) },
                    onDoubleTap = { pictureDoubleTap(it) },
                    onDrag = { beginPictureDrag(it) },
                )
            } else if (!controls && !blocked) {
                picture.pointerInput(session) { detectTapGestures { showControls(DockTarget.Play) } }
            } else picture
            Box(gestures)
        }
        if (!controls && !modalOpen && canSeek && !seekingPreview && resumed && windowFocused) {
            segmentCue?.let { action ->
                if (countingDown) {
                    SegmentCountdownPanel(action.cue, remainingDelay, preferences.segmentDelaySeconds(action.kind, isEpisode),
                        onSkip = { requestVisibleSegmentAction() }, onCancel = { cancelCountdown() },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = TvSafe, bottom = 30.dp))
                    return@let
                }
                val remaining = (checkNotNull(action.range.endMs) - player.currentPosition).coerceAtLeast(0)
                val label = when (action.cue) {
                    PlaybackSegmentCue.SkipIntro -> R.string.segments_ok_skip_intro
                    PlaybackSegmentCue.SkipCredits, PlaybackSegmentCue.FinishEpisode -> R.string.segments_ok_skip_credits
                    PlaybackSegmentCue.NextEpisode -> R.string.segments_ok_next_episode
                }
                PlaybackAction(stringResource(label, clock(remaining)), { requestVisibleSegmentAction() },
                    Modifier.align(Alignment.BottomEnd).padding(end = TvSafe, bottom = 30.dp)
                        .focusProperties { canFocus = false }, primary = true)
            }
        }
        if (!controls && !state.ready && !terminal && !blocked && !state.finishing) {
            PlaybackStartupHeader(run.stream.item, ::exit, Modifier.focusProperties { canFocus = false })
        }
        if (controls && panel == null) {
            val item = run.stream.item
            val title = item.seriesTitle ?: item.title
            val episode = episodeLabel(item)
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth()
                .drawWithCache {
                    val fade = 34.dp.toPx()
                    val shade = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.72f),
                        0.60f to Color.Black.copy(alpha = 0.34f),
                        1f to Color.Transparent,
                        startY = 0f,
                        endY = size.height + fade,
                    )
                    onDrawBehind { drawRect(shade, size = Size(size.width, size.height + fade)) }
                }
                .padding(start = TvSafe, end = TvSafe, top = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlaybackIcon(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
                    stringResource(R.string.tv_back), ::exit, dockModifier(DockTarget.Return),
                    enabled = !blocked && !state.finishing)
                PlaybackText(if (episode == null) title else "$title · $episode", Modifier.weight(1f),
                    fontSize = 20.sp, lineHeight = 25.sp, maxLines = 1)
                if (hudActive && !hideHudTopRight && hudTopRightWidthPx > 0) {
                    Spacer(Modifier.width(with(LocalDensity.current) { hudTopRightWidthPx.toDp() }))
                }
                if (pipButton) {
                    PlaybackIcon(painterResource(R.drawable.ic_playback_pip), stringResource(R.string.tv_playback_pip),
                        { pip?.enter(manual = true) }, dockModifier(DockTarget.Pip))
                }
                PlaybackIcon(rememberVectorPainter(Icons.Default.Info),
                    stringResource(R.string.tv_playback_diagnostics), { openPanel(PlaybackPanel.Diagnostics) },
                    dockModifier(DockTarget.Info), enabled = !blocked && !state.finishing)
            }
            Column(Modifier.align(Alignment.CenterEnd).padding(end = TvSafe),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PlaybackIcon(rememberVectorPainter(Icons.AutoMirrored.Filled.List),
                    stringResource(R.string.tv_playback_queue), { openPanel(PlaybackPanel.Queue) },
                    dockModifier(DockTarget.Queue), enabled = queueEnabled)
                if (!terminal) PlaybackIcon(painterResource(R.drawable.ic_playback_camera),
                    stringResource(R.string.tv_playback_capture), {
                        frameCapture.take(session.view)
                        touchActivity()
                    }, dockModifier(DockTarget.Capture), enabled = captureEnabled)
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .onGloballyPositioned { dockTop = it.positionInWindow().y.roundToInt() }
                .drawWithCache {
                    // Fade above the controls without moving their subtitle-avoidance boundary.
                    val fade = 32.dp.toPx()
                    val shade = Brush.verticalGradient(
                        0f to Color.Transparent, .50f to Color.Black.copy(alpha = .49f),
                        1f to Color.Black.copy(alpha = .76f), startY = -fade, endY = size.height,
                    )
                    onDrawBehind { drawRect(shade, topLeft = Offset(0f, -fade), size = Size(size.width, size.height + fade)) }
                }
                .padding(start = TvSafe, end = TvSafe, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val theme = HeyingTheme.colors
                state.failure?.let { PlaybackText(stringResource(it), color = theme.error) }
                if (state.ended) PlaybackText(stringResource(R.string.playback_ended))
                if (state.reportingFailed) PlaybackText(stringResource(R.string.playback_report_failed))
                if (session.onlineSubtitleLoadFailed)
                    PlaybackText(stringResource(R.string.tv_playback_online_subtitles_load_failed), color = theme.error)
                model.playbackNotice?.let { PlaybackText(it, color = theme.error) }
                if (terminal) {
                    if (showRetry) {
                        PlaybackIcon(rememberVectorPainter(Icons.Default.Refresh), stringResource(R.string.tv_playback_retry), {
                            val checkpoint = run.recovery ?: state.failureCheckpoint ?: session.checkpoint()
                            model.retryPlaybackSource(run.id, checkpoint)
                        }, dockModifier(DockTarget.Retry), enabled = retryEnabled)
                    }
                } else {
                    val pending = segmentCue
                    if (segmentAction != null && countingDown && pending != null) {
                        SegmentCountdownPanel(pending.cue, remainingDelay, preferences.segmentDelaySeconds(pending.kind, isEpisode),
                            onSkip = { activateSegmentAction() }, onCancel = { cancelCountdown() },
                            modifier = Modifier.align(Alignment.End), dockButton = dockModifier(DockTarget.SegmentAction))
                    } else if (segmentAction != null) {
                        PlaybackAction(stringResource(segmentAction), { activateSegmentAction() },
                            Modifier.align(Alignment.End).then(dockModifier(DockTarget.SegmentAction)))
                    }
                    ProgressDock()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (previous != null) PlaybackIcon(painterResource(R.drawable.ic_playback_previous),
                            stringResource(R.string.tv_playback_previous), { selectQueueItem(previous.id) },
                            dockModifier(DockTarget.Previous), enabled = canAdjustPlayback)
                        val transport = if (state.intendsToPlay) painterResource(R.drawable.ic_playback_pause)
                            else rememberVectorPainter(Icons.Default.PlayArrow)
                        PlaybackIcon(transport, stringResource(
                            if (state.intendsToPlay) R.string.tv_playback_pause else R.string.tv_playback_play,
                        ), ::togglePlayback, dockModifier(DockTarget.Play), enabled = canAdjustPlayback)
                        if (next != null) PlaybackIcon(painterResource(R.drawable.ic_playback_next),
                            stringResource(R.string.tv_playback_next), { selectQueueItem(next.id) },
                            dockModifier(DockTarget.Next), enabled = canAdjustPlayback)
                        Spacer(Modifier.weight(1f))
                        Box {
                            val subtitleTitle = stringResource(R.string.tv_playback_subtitles)
                            val subtitle = options.subtitles.firstOrNull { it.selected }
                            val subtitlesOn = subtitle?.id?.let { it != SubtitleOff.toString() }
                            PlaybackIcon(painterResource(R.drawable.ic_playback_subtitles),
                                playbackTrackDescription(subtitleTitle,
                                    if (subtitlesOn == false) stringResource(R.string.tv_playback_close) else subtitle?.label),
                                { openQuickMenu(QuickMenu.Subtitle) }, dockModifier(DockTarget.Subtitle),
                                enabled = canAdjustPlayback, selected = subtitlesOn)
                            if (quickMenu == QuickMenu.Subtitle && !blocked) {
                                key(run.id) {
                                    PlaybackSubtitlePopover(
                                        panelOptions.subtitles,
                                        tracksBusy = switching || state.finishing || waitingForTracks,
                                        trackNotice = model.playbackNotice ?: state.notice,
                                        online = online && state.seekable,
                                        attached = session.hasOnlineSubtitle,
                                        cache = onlineCache.takeIf { state.seekable },
                                        sources = subtitleSources,
                                        providers = subtitleProviders,
                                        query = { client.onlineSubtitleQuery(run.stream.item) },
                                        onTrack = { choose(PlaybackOptionGroup.SUBTITLE, it) },
                                        onUse = { subtitle ->
                                            val used = state.active && state.ready && !state.released && model.playback?.id == run.id &&
                                                !model.playbackSwitching && model.prompt == null && canAdjustPlayback &&
                                                session.useOnlineSubtitle(subtitle)
                                            if (used) {
                                                manualSubtitleSelection = true
                                                model.rememberOnlineSubtitle(run.id, subtitle.releaseKey)
                                                closeQuickMenu(QuickMenu.Subtitle)
                                            }
                                            used
                                        },
                                        stylePanel = { dismiss ->
                                            PlaybackSubtitleStylePanel(
                                                initial = preferences.captions,
                                                trackStyle = state.captionTrackStyle,
                                                onPreview = { captionDraft = it },
                                                onSave = { captions ->
                                                    val settings = model.playbackSettings
                                                    settings.update(settings.value.copy(captions = captions))
                                                },
                                                onDismiss = dismiss,
                                            )
                                        },
                                        onDismiss = { closeQuickMenu(QuickMenu.Subtitle) },
                                    )
                                }
                            }
                        }
                        Box {
                            val enabled = danmakuStyle.enabled && !mutedDanmaku
                            PlaybackIcon(painterResource(R.drawable.ic_playback_danmaku), stringResource(R.string.danmaku),
                                { openQuickMenu(QuickMenu.Danmaku) }, dockModifier(DockTarget.Danmaku),
                                enabled = canAdjustPlayback, selected = enabled && danmaku.comments.isNotEmpty())
                            if (quickMenu == QuickMenu.Danmaku && !blocked) {
                                DanmakuMenu(model.danmaku, danmaku, mutedDanmaku, { mutedDanmaku = it }, onImport = {
                                    pendingImport = danmakuKey
                                    try {
                                        importDocument.launch(arrayOf("text/xml", "application/xml", "application/json", "text/plain", "application/octet-stream"))
                                    } catch (_: ActivityNotFoundException) {
                                        pendingImport = null
                                        danmaku.pickerUnavailable()
                                    }
                                }, onClose = { closeQuickMenu(QuickMenu.Danmaku) })
                            }
                        }
                        Box {
                            val audioTitle = stringResource(R.string.tv_playback_audio)
                            PlaybackIcon(painterResource(R.drawable.ic_playback_audio),
                                playbackTrackDescription(audioTitle, options.audio.firstOrNull { it.selected }?.label),
                                { openQuickMenu(QuickMenu.Audio) }, dockModifier(DockTarget.Audio), enabled = canAdjustPlayback)
                            if (quickMenu == QuickMenu.Audio && !blocked) {
                                PlaybackPopover(audioTitle, panelOptions.audio, preferAbove = true,
                                    busy = switching || state.finishing || waitingForTracks, notice = model.playbackNotice ?: state.notice,
                                    emptyMessage = stringResource(R.string.tv_playback_no_audio),
                                    onSelect = { choose(PlaybackOptionGroup.AUDIO, it) },
                                    onDismiss = { closeQuickMenu(QuickMenu.Audio) })
                            }
                        }
                        if (showSegments) Box {
                            PlaybackIcon(painterResource(R.drawable.ic_playback_segments), stringResource(R.string.segments_title),
                                { openQuickMenu(QuickMenu.Segments) }, dockModifier(DockTarget.Segment), enabled = canAdjustPlayback)
                            val origin = segmentOrigin
                            if (quickMenu == QuickMenu.Segments && !blocked && segmentEdits != null && origin != null) {
                                PlaybackSegmentPopover(
                                    rules = rules,
                                    resolved = resolved,
                                    providers = providerResults,
                                    sourcePreferences = sourcePreferences,
                                    preferences = preferences,
                                    scopes = segmentEdits.scopes,
                                    defaultScope = segmentEdits.defaultScope,
                                    durationMs = duration,
                                    isEpisode = isEpisode,
                                    panelPositionMs = origin.positionMs,
                                    saving = segmentEdits.saving,
                                    notice = (segmentEdits.notice ?: R.string.segments_invalid_boundary.takeIf { segmentSaveRejected })
                                        ?.let { stringResource(it) },
                                    onSave = { kind, range, scope, saved ->
                                        saveSegment(kind, range, scope, once = false, onSaved = saved)
                                    },
                                    onSaveDraft = { kind, draft, saved ->
                                        segmentSaveRejected = false
                                        segmentEdits.saveDraft(segmentScope, kind, draft, onSaved = saved)
                                    },
                                    onDiscardDraft = { kind -> segmentEdits.discardDraft(segmentScope, kind) },
                                    onDelete = { kind, scope -> segmentEdits.delete(segmentScope, kind, scope) },
                                    onToggleEpisodePrompt = { kind -> segmentEdits.toggleEpisodeDisabled(segmentScope, kind) },
                                    onOtherSources = { otherSourceKind = it },
                                    onPreview = ::previewSegment,
                                    onUse = { kind, range, persist -> saveSegment(kind, range, PlaybackSegmentScope.Episode, once = !persist) },
                                    onDismiss = { closeQuickMenu(QuickMenu.Segments) },
                                )
                            }
                        }
                        if (showMore) Box {
                            PlaybackIcon(painterResource(R.drawable.ic_playback_more), stringResource(R.string.tv_playback_more),
                                { openQuickMenu(QuickMenu.More) }, dockModifier(DockTarget.More), enabled = canAdjustPlayback)
                            if (quickMenu == QuickMenu.More && !blocked) {
                                PlaybackMorePopover(
                                    selectedVersion = options.versions.firstOrNull { it.selected }?.label,
                                    onVersions = {
                                        quickMenu = null
                                        openPanel(PlaybackPanel.Versions)
                                    },
                                    onDismiss = { closeQuickMenu(QuickMenu.More) },
                                )
                            }
                        }
                        Box {
                            val speedTitle = stringResource(R.string.tv_playback_speed)
                            val rate = rateLabel(playbackRate)
                            PlaybackRateButton(
                                rate, playbackTrackDescription(speedTitle, rate), { openQuickMenu(QuickMenu.Speed) },
                                dockModifier(DockTarget.Speed), enabled = speedEnabled, active = playbackRate != 1f,
                            )
                            if (quickMenu == QuickMenu.Speed && !blocked) {
                                val title = stringResource(when {
                                    rateSelection.forSeries -> R.string.tv_playback_speed_series
                                    isEpisode -> R.string.tv_playback_speed_episode
                                    else -> R.string.tv_playback_speed_item
                                })
                                val global = stringResource(R.string.tv_playback_speed_global, rateLabel(preferences.defaultPlaybackRate))
                                val custom = rateSelection.customRate
                                val rates = remember(global, custom) {
                                    listOf(PlaybackOption(FollowGlobalRate, global, selected = custom == null)) +
                                        playbackRates.map { value ->
                                            PlaybackOption(value.toString(), rateLabel(value), selected = custom == value)
                                        }
                                }
                                val preferred = custom ?: preferences.defaultPlaybackRate
                                val unavailable = state.speedRejected ||
                                    (!rateChanging && state.attemptedRate == preferred && playbackRate != preferred)
                                PlaybackPopover(title, rates, preferredWidth = 248.dp, compact = CompactPlaybackMenu(showChecks = true),
                                    busy = !speedEnabled,
                                    notice = if (unavailable) stringResource(R.string.tv_playback_speed_unavailable) else null,
                                    onSelect = { selectSpeed(it) }, onDismiss = { closeQuickMenu(QuickMenu.Speed) })
                            }
                        }
                    }
                }
            }
        }
        if (showStartup) {
            PlaybackStartupIndicator(startupMs, session.hudDownload, Modifier.align(Alignment.Center))
        } else if (foreground && !terminal && !blocked && !(state.silentAdvance && switching) &&
            (state.buffering || switching || rateChanging || state.finishing || state.awaitingNext)) {
            PlaybackStatusBadge(
                when {
                    state.finishing -> R.string.playback_stopping
                    switching || rateChanging -> R.string.tv_playback_switching
                    else -> R.string.tv_playback_buffering
                },
                Modifier.align(Alignment.Center),
            )
        }
        if (hudActive) {
            val controlsVisible = controls && panel == null
            PlaybackHudOverlay(
                hud = hudPreferences,
                session = session,
                playbackRate = playbackRate,
                controls = controlsVisible,
                pipButton = pipButton,
                modalOpen = modalOpen,
                hideTopLeft = false,
                hideTopRight = hideHudTopRight,
                hideBottomLeft = !controlsVisible && state.bottomTextCues,
                dockTopPx = dockTop,
                viewportHeightPx = viewportHeight,
                hasSegmentAction = segmentAction != null,
                hasDockNotice = state.failure != null || state.ended || state.reportingFailed || model.playbackNotice != null,
                onTopRightWidthChanged = { if (hudTopRightWidthPx != it) hudTopRightWidthPx = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Danmaku draws over the HUD, but the side panel (and window popups) stay above it.
        if (displayDanmaku && danmaku.comments.isNotEmpty()) {
            val dockLimit = dockTop.takeIf { controls && panel == null }
            val captionLimit = if (state.bottomTextCues) captionProtectedTop?.minus(captionGap) else null
            val bottom = minOf(dockLimit ?: viewportHeight, captionLimit ?: viewportHeight)
            val bottomInset = (viewportHeight - bottom).coerceAtLeast(0)
            DanmakuOverlay(
                player, danmaku.comments, danmakuStyle, state.videoAspect, bottomInset, resumed, Modifier.fillMaxSize(),
            )
        }
        // 定位提示放在弹幕上方，避免拖动时目标时间被遮住。
        PlaybackSeekOverlay(client, run, preview, canSeek && resumed && windowFocused,
            visible = !modalOpen && !blocked, controls = controls, duration = state.duration,
            showRemaining = preferences.showRemainingTime, quickSeekFeedback, pictureFeedback)
        panel?.let { current ->
            PlaybackSidePanel(current, options.versions, switching || state.finishing || waitingForTracks,
                model.playbackNotice ?: state.failure?.let { stringResource(it) } ?: state.notice,
                terminal, session, run, host.display,
                onVersion = { choose(PlaybackOptionGroup.VERSION, it) }, onBack = ::closePanel,
                client = client, queue = queue, onQueueItem = ::selectQueueItem, onRetryQueue = model::retryPlaybackQueue,
                nextWarmth = { preloader.warmth })
        }
    }
}

@Composable
private fun BoxScope.PlaybackSeekOverlay(
    client: EmbyClient,
    run: PlaybackRun,
    preview: PlaybackSeekPreview,
    enabled: Boolean,
    visible: Boolean,
    controls: Boolean,
    duration: Long,
    showRemaining: Boolean,
    quickSeekFeedback: QuickSeekFeedback?,
    pictureFeedback: PictureFeedback?,
) {
    val thumbnail = rememberPlaybackSeekThumbnail(client, run, preview, enabled)
    if (!visible) return
    val target = preview.positionMs ?: preview.queuedMs ?: quickSeekFeedback?.positionMs
    val hint = when {
        target != null -> {
            val time = stringResource(R.string.tv_playback_seek_target, clock(target))
            if (!controls && showRemaining && duration > 0 && preview.showThumbnail) {
                time + "  ·  " + stringResource(R.string.playback_settings_remaining_clock, clock((duration - target).coerceAtLeast(0)))
            } else time
        }
        pictureFeedback == null -> return
        pictureFeedback.percent == null -> stringResource(pictureFeedback.label)
        else -> stringResource(pictureFeedback.label, pictureFeedback.percent)
    }
    PlaybackSeekHint(hint, Modifier.align(Alignment.TopCenter).padding(top = if (controls) 68.dp else 24.dp), thumbnail)
}

// 切换连接页和播放器时焦点可能暂时为空，Compose 也不会转发只有松开的方向键。
@Composable
private fun PlaybackSeekKeys(enabled: Boolean, onKey: (KeyEvent) -> Boolean) {
    val window = LocalActivity.current?.window ?: return
    val input = LocalTvInput.current
    val handle by rememberUpdatedState(onKey)
    if (!enabled) return
    DisposableEffect(window) {
        val previous = window.callback
        val callback = object : Window.Callback by previous {
            override fun dispatchKeyEvent(event: AndroidKey): Boolean {
                if (event.keyCode == AndroidKey.KEYCODE_DPAD_LEFT || event.keyCode == AndroidKey.KEYCODE_DPAD_RIGHT) {
                    input.keyboardMode()
                    if (handle(KeyEvent(event))) return true
                }
                return previous.dispatchKeyEvent(event)
            }
        }
        window.callback = callback
        onDispose { if (window.callback === callback) window.callback = previous }
    }
}

@Composable
internal fun PlaybackOpeningScreen(item: EmbyItem, preview: PlaybackSeekPreview, stepSeconds: Int, startupMs: Long,
    interactive: Boolean, onCancel: () -> Unit) {
    val focus = rememberTvFocus()
    val back = control("playback-opening", "back")
    BackHandler { if (!preview.cancel()) onCancel() }
    RestoreTvFocus(focus, interactive) { back }
    LaunchedEffect(interactive) { if (!interactive) preview.cancel() }
    PlaybackSeekKeys(interactive) { event ->
        preview.handleRemoteKey(event, item.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE,
            stepSeconds, currentPosition = { item.positionMs }, onSeek = preview::queue)
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        PlaybackStartupHeader(item, onCancel, Modifier.anchor(focus, back))
        (preview.positionMs ?: preview.queuedMs)?.let { target ->
            PlaybackSeekHint(stringResource(R.string.tv_playback_seek_target, clock(target)),
                Modifier.align(Alignment.TopCenter).padding(top = 24.dp))
        }
        if (interactive) PlaybackStartupIndicator(startupMs, null, Modifier.align(Alignment.Center))
    }
}

@Composable
private fun PlaybackStartupHeader(item: EmbyItem, onBack: () -> Unit, backModifier: Modifier) {
    val title = item.seriesTitle ?: item.title
    val episode = episodeLabel(item)
    Row(
        Modifier.fillMaxWidth().padding(start = TvSafe, end = TvSafe, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaybackIcon(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack),
            stringResource(R.string.tv_back), onBack, backModifier)
        PlaybackText(if (episode == null) title else "$title · $episode", Modifier.weight(1f),
            fontSize = 20.sp, lineHeight = 25.sp, maxLines = 1)
    }
}

@Composable
private fun PlaybackStatusBadge(label: Int, modifier: Modifier) {
    val theme = HeyingTheme.colors
    Row(
        modifier.clip(CircleShape)
            .background(theme.panelSurface.copy(alpha = 0.88f))
            .border(1.dp, theme.panelBorder, CircleShape)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(theme.primary))
        PlaybackText(stringResource(label), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, fontSize = 15.sp)
    }
}

@Composable
private fun playbackTrackDescription(title: String, selected: String?): String =
    if (selected == null) title else stringResource(R.string.tv_playback_track_summary, title, selected)

@Composable
internal fun PlaybackIcon(
    painter: Painter, label: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean? = null,
) {
    PlaybackRoundButton(onClick, modifier, enabled, selected) { tint, highlighted ->
        if (!highlighted) Icon(painter, contentDescription = null, Modifier.size(26.dp).offset(y = 1.dp),
            tint = Color.Black.copy(alpha = .75f))
        Icon(painter, contentDescription = label, Modifier.size(26.dp), tint = tint)
    }
}

@Composable
private fun PlaybackRateButton(rate: String, label: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, active: Boolean) {
    PlaybackRoundButton(onClick, modifier.semantics { contentDescription = label }, enabled, active.takeIf { it }) { tint, _ ->
        Text(rate, Modifier.clearAndSetSemantics {}, color = tint, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"), maxLines = 1)
    }
}

@Composable
private fun PlaybackRoundButton(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, selected: Boolean?,
    content: @Composable (tint: Color, highlighted: Boolean) -> Unit,
) {
    val theme = HeyingTheme.colors
    var focused by remember { mutableStateOf(false) }
    val highlighted = focused && LocalTvInput.current.remote
    val restingBg = if (selected == true) theme.panelSurface.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.42f)
    val restingBorder = if (selected == true) theme.primary.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.14f)
    TvTarget(onClick, modifier.size(48.dp).onFocusChanged { focused = it.isFocused },
        enabled = enabled, selected = selected, plain = true, scaleOnFocus = false) {
        Box(
            Modifier.fillMaxSize()
                .clip(CircleShape)
                .background(if (highlighted) theme.focusIvory else restingBg)
                .then(if (!highlighted) Modifier.border(1.dp, restingBorder, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            content(if (highlighted) theme.focusInk else LocalContentColor.current, highlighted)
        }
    }
}

@Composable
internal fun PlaybackText(
    text: String, modifier: Modifier = Modifier, color: Color = Color.White,
    fontSize: TextUnit = 16.sp, lineHeight: TextUnit = TextUnit.Unspecified, maxLines: Int = Int.MAX_VALUE,
) {
    val base = LocalTextStyle.current
    val style = remember(base) { base.copy(shadow = Shadow(Color.Black, Offset(0f, 1f), blurRadius = 8f)) }
    Text(text, modifier, color = color, fontSize = fontSize, lineHeight = lineHeight, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, style = style)
}

@Composable
private fun SegmentCountdownPanel(
    cue: PlaybackSegmentCue,
    remaining: LongState,
    seconds: Int,
    onSkip: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier,
    dockButton: Modifier? = null,
) {
    val theme = HeyingTheme.colors
    val remote = LocalTvInput.current.remote
    val noFocus = Modifier.focusProperties { canFocus = false }
    val label = when (cue) {
        PlaybackSegmentCue.SkipIntro -> R.string.segments_delay_intro
        PlaybackSegmentCue.NextEpisode -> R.string.segments_delay_next
        PlaybackSegmentCue.SkipCredits, PlaybackSegmentCue.FinishEpisode -> R.string.segments_delay_credits
    }
    val left by remember(remaining) { derivedStateOf { (remaining.longValue + 999) / 1_000 } }
    val title = stringResource(label, left)
    val skip = stringResource(if (remote && dockButton == null) R.string.segments_delay_ok else R.string.segments_delay_now)
    val cancel = stringResource(if (remote) R.string.segments_delay_back else R.string.segments_delay_cancel)
    if (dockButton != null) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlaybackText(title)
            PlaybackAction(skip, onSkip, dockButton, primary = true)
            PlaybackAction(cancel, onCancel, noFocus)
        }
        return
    }
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.width(282.dp).clip(shape).background(theme.panelSurface.copy(alpha = .96f))
            .border(1.dp, theme.primary.copy(alpha = .35f), shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = theme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(theme.onSurface.copy(alpha = .16f))
            .drawWithCache {
                onDrawBehind {
                    val fraction = (remaining.longValue / (seconds.coerceAtLeast(1) * 1_000f)).coerceIn(0f, 1f)
                    drawRect(theme.primary, size = Size(size.width * fraction, size.height))
                }
            })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaybackAction(skip, onSkip, Modifier.weight(1.15f).then(noFocus), primary = true)
            PlaybackAction(cancel, onCancel, Modifier.weight(1f).then(noFocus))
        }
    }
}

@Composable
internal fun PlaybackAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val input = LocalTvInput.current
    val theme = HeyingTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val highlighted = focused && input.remote
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .heightIn(min = 44.dp)
            .graphicsLayer {
                alpha = when {
                    pressed -> 0.72f
                    !enabled -> 0.50f
                    else -> 1f
                }
            }
            .clip(shape)
            .background(when {
                highlighted -> theme.focusIvory
                primary -> theme.primary
                else -> theme.panelSurface.copy(alpha = 0.92f)
            })
            .border(
                width = if (highlighted) 2.dp else 1.dp,
                color = if (highlighted) theme.primary else theme.primary.copy(alpha = 0.45f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = when {
                highlighted -> theme.focusInk
                primary -> theme.onPrimary
                else -> theme.onSurface
            },
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun PlaybackOptions.withoutSelection() = PlaybackOptions(
    versions.map { if (it.selected) it.copy(selected = false) else it },
    audio.map { if (it.selected) it.copy(selected = false) else it },
    subtitles.map { if (it.selected) it.copy(selected = false) else it },
)


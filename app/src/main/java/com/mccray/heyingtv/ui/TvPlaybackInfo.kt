package com.mccray.heyingtv.ui

import android.view.Display
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.EmbyMethod
import com.mccray.heyingtv.EmbyStream
import com.mccray.heyingtv.PlaybackCacheInfo
import com.mccray.heyingtv.PlaybackColdStart
import com.mccray.heyingtv.PlaybackDiskStatus
import com.mccray.heyingtv.PlayerDiagnostics
import com.mccray.heyingtv.R
import com.mccray.heyingtv.diagnosticToken
import com.mccray.heyingtv.displayHdrDescription
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat

private val infoOutline = RoundedCornerShape(12.dp)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun ColumnScope.PlaybackInfoPanel(
    diagnostics: PlayerDiagnostics,
    stream: EmbyStream,
    preloadBytes: Long,
    display: Display?,
    close: () -> Unit,
    cacheInfo: () -> PlaybackCacheInfo,
) {
    val theme = HeyingTheme.colors
    val closeFocus = remember { FocusRequester() }
    val detailsFocus = remember { FocusRequester() }
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val detailsLabel = stringResource(R.string.tv_playback_diagnostics_details)
    val numbers = remember(LocalConfiguration.current) {
        NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3; isGroupingUsed = false }
    }
    var detailsFocused by remember { mutableStateOf(false) }
    val readCacheInfo by rememberUpdatedState(cacheInfo)
    val highlighted = detailsFocused && LocalTvInput.current.remote

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.tv_playback_diagnostics),
            Modifier.weight(1f),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
        ClosePlaybackPanel(
            close,
            Modifier.focusRequester(closeFocus).onPreviewKeyEvent {
                if (it.key != Key.DirectionDown) false else {
                    if (it.type == KeyEventType.KeyDown) detailsFocus.requestFocus()
                    true
                }
            },
        )
    }

    Spacer(Modifier.fillMaxWidth().height(1.dp).background(theme.hairline))

    // Emphasized delivery mode banner
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(theme.controlSurface)
            .border(1.dp, theme.panelBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(theme.primary))
        InfoRow(
            R.string.playback_info_delivery,
            stringResource(
                when (stream.method) {
                    EmbyMethod.DirectPlay -> R.string.playback_info_direct_play
                    EmbyMethod.DirectStream -> R.string.playback_info_direct_stream
                    EmbyMethod.Transcode -> R.string.playback_info_transcode
                }
            ),
            emphasized = true,
        )
    }

    LazyColumn(
        state = scroll,
        modifier = Modifier.weight(1f).fillMaxWidth()
            .focusRequester(detailsFocus)
            .onFocusChanged { detailsFocused = it.isFocused }
            .onPreviewKeyEvent {
                if (it.key != Key.DirectionUp && it.key != Key.DirectionDown) false else {
                    if (it.type == KeyEventType.KeyDown) {
                        if (it.key == Key.DirectionUp && !scroll.canScrollBackward) closeFocus.requestFocus()
                        else {
                            val step = (scroll.layoutInfo.viewportSize.height * 2 / 3).coerceAtLeast(1)
                            val offset = if (it.key == Key.DirectionDown) step else -step
                            scope.launch { scroll.scrollBy(offset.toFloat()) }
                        }
                    }
                    true
                }
            }
            .semantics { contentDescription = detailsLabel }
            .focusable()
            .clip(infoOutline)
            .background(if (highlighted) theme.focusFill.copy(alpha = 0.35f) else Color.Transparent)
            .border(2.dp, if (highlighted) theme.primary else Color.Transparent, infoOutline),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            val input = diagnostics.video
            val mime = diagnosticToken(input?.sampleMimeType)
            val codec = diagnosticToken(input?.codecs)
            val inputCodec = if (codec != null && mime != null && codec != mime) "$mime · $codec" else codec ?: mime
            InfoSection(R.string.tv_playback_observed_video) {
                if (diagnostics.observedHdr10BaseLayer) InfoRow(
                    R.string.playback_info_video_path,
                    stringResource(R.string.playback_info_hdr10_base_layer),
                )
                InfoRow(R.string.playback_info_codec, inputCodec)
                InfoRow(R.string.playback_info_container, diagnosticToken(input?.containerMimeType))
                InfoRow(R.string.playback_info_resolution, resolution(input?.width ?: 0, input?.height ?: 0))
                InfoRow(R.string.playback_info_frame_rate, frameRate(input?.frameRate?.toDouble(), numbers))
                val signal = when (input?.colorInfo?.colorTransfer) {
                    C.COLOR_TRANSFER_ST2084 -> R.string.playback_signal_pq
                    C.COLOR_TRANSFER_HLG -> R.string.playback_signal_hlg
                    C.COLOR_TRANSFER_SDR -> R.string.playback_signal_sdr
                    else -> null
                }
                InfoRow(R.string.playback_info_range, signal?.let { stringResource(it) })
                InfoRow(R.string.playback_info_decoder, diagnostics.decoder)
                InfoRow(
                    R.string.playback_info_acceleration,
                    when (diagnostics.hardware) {
                        true -> stringResource(R.string.playback_hardware)
                        false -> stringResource(R.string.playback_software)
                        null -> null
                    },
                    missing = R.string.playback_unknown,
                )
            }
        }
        item {
            val source = stream.sourceVideo
            InfoSection(R.string.tv_playback_source_heading) {
                InfoRow(R.string.playback_info_codec, source?.codec, missing = R.string.playback_unknown)
                InfoRow(R.string.playback_info_resolution, resolution(source?.width ?: 0, source?.height ?: 0), missing = R.string.playback_unknown)
                InfoRow(R.string.playback_info_frame_rate, frameRate(source?.frameRate?.toDouble(), numbers), missing = R.string.playback_unknown)
                InfoRow(R.string.playback_info_range, source?.range, missing = R.string.playback_unknown)
                source?.bitDepth?.let { InfoRow(R.string.playback_info_bit_depth, stringResource(R.string.playback_info_bits, it)) }
                source?.color?.let { InfoRow(R.string.playback_info_color, it) }
            }
        }
        item { PlaybackAudioInfo(diagnostics) }
        if (preloadBytes > 0) item {
            InfoRow(
                R.string.tv_playback_preload_before_switch,
                stringResource(R.string.tv_playback_preload_megabytes, numbers.format(preloadBytes / 1_048_576.0)),
            )
        }
        item {
            var cache by remember(diagnostics) { mutableStateOf(readCacheInfo()) }
            LaunchedEffect(diagnostics) {
                while (true) {
                    delay(1_000)
                    cache = readCacheInfo()
                }
            }
            PlaybackBufferInfo(cache, numbers)
        }
        item { PlaybackQualityInfo(diagnostics, numbers) }
        item {
            val context = LocalContext.current
            val configuration = LocalConfiguration.current
            val mode = display?.mode
            val hdr = remember(context, configuration, display, mode) { display?.let { displayHdrDescription(context, it) } }
            InfoSection(R.string.tv_playback_device_heading) {
                InfoRow(R.string.playback_info_resolution, resolution(mode?.physicalWidth ?: 0, mode?.physicalHeight ?: 0), missing = R.string.playback_unknown)
                InfoRow(R.string.playback_info_refresh_rate, mode?.refreshRate?.takeIf { it > 0 }?.let {
                    stringResource(R.string.playback_info_hz, numbers.format(it.toDouble()))
                }, missing = R.string.playback_unknown)
                InfoRow(R.string.playback_info_hdr_formats, hdr, missing = R.string.playback_unknown)
            }
        }
        item {
            InfoSection(R.string.tv_playback_unverified_heading) {
                Text(stringResource(R.string.playback_hdr_unverified), color = theme.muted, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
    LaunchedEffect(Unit) { closeFocus.requestFocus() }
    LaunchedEffect(diagnostics) {
        while (true) {
            diagnostics.refresh()
            delay(1_000)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlaybackBufferInfo(cache: PlaybackCacheInfo, numbers: NumberFormat) {
    InfoSection(R.string.playback_info_buffer_heading) {
        fun mib(bytes: Long) = numbers.format(bytes / 1_048_576.0)
        val memorySeconds = (cache.memoryEndMs - cache.positionMs).coerceAtLeast(0) / 1_000.0
        InfoRow(R.string.playback_info_buffer_memory, stringResource(R.string.playback_info_buffer_seconds, numbers.format(memorySeconds)))
        val diskStatus = when (cache.status) {
            PlaybackDiskStatus.Off -> stringResource(R.string.playback_settings_cache_off)
            PlaybackDiskStatus.Unsupported -> stringResource(R.string.playback_info_disk_unsupported)
            PlaybackDiskStatus.Unavailable -> stringResource(R.string.playback_info_disk_unavailable)
            PlaybackDiskStatus.Available -> stringResource(R.string.tv_playback_preload_megabytes, mib(cache.disk.bytes))
        }
        InfoRow(R.string.playback_info_disk_current, diskStatus)
        val diskEnd = cache.disk.endFor(cache.positionMs, cache.memoryEndMs)
        if (diskEnd > 0) {
            val extra = (diskEnd - maxOf(cache.positionMs, cache.memoryEndMs)) / 1_000.0
            InfoRow(R.string.playback_info_disk_ahead, stringResource(R.string.playback_info_buffer_seconds, numbers.format(extra)))
        } else if (cache.disk.bytes > 0) {
            InfoRow(R.string.playback_info_disk_ahead, stringResource(R.string.playback_info_disk_no_timeline))
        }
        val next = cache.next
        val nextStart = next.startPositionMs
        if (nextStart == null) {
            InfoRow(R.string.playback_info_disk_next, stringResource(R.string.playback_info_disk_not_ready))
        } else {
            val status = when {
                next.ready -> R.string.playback_info_disk_ready
                next.budgetReached -> R.string.playback_info_preload_limit
                else -> R.string.playback_info_disk_not_ready
            }
            InfoRow(R.string.playback_info_disk_next, stringResource(
                R.string.playback_info_disk_next_value, mib(next.inputBytes), mib(next.diskBytes), stringResource(status)))
            InfoRow(R.string.playback_info_preload_range, stringResource(
                R.string.playback_info_preload_range_value, clock(nextStart), numbers.format(next.targetDurationMs / 1_000.0)))
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlaybackAudioInfo(diagnostics: PlayerDiagnostics) {
    val audio = diagnostics.audio
    val output = diagnostics.audioTrack
    InfoSection(R.string.tv_playback_observed_audio) {
        InfoRow(R.string.playback_info_input, diagnosticToken(audio?.sampleMimeType))
        InfoRow(R.string.playback_info_channels, audio?.channelCount?.takeIf { it > 0 }?.toString())
        InfoRow(
            R.string.playback_info_sample_rate,
            audio?.sampleRate?.takeIf { it > 0 }?.let {
                stringResource(R.string.playback_info_hz, it.toString())
            },
        )
        InfoRow(
            R.string.playback_info_audio_output,
            output?.let {
                stringResource(
                    when {
                        Util.isEncodingLinearPcm(it.encoding) -> R.string.playback_sink_pcm
                        it.offload -> R.string.playback_sink_offload
                        else -> R.string.playback_sink_encoded
                    }
                )
            },
        )
        if (output != null) {
            InfoRow(R.string.playback_info_output_rate, stringResource(R.string.playback_info_hz, output.sampleRate.toString()))
            InfoRow(R.string.playback_info_encoding, output.encoding.toString())
            InfoRow(R.string.playback_info_channel_mask, "0x${output.channelConfig.toString(16)}")
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlaybackQualityInfo(diagnostics: PlayerDiagnostics, numbers: NumberFormat) {
    val theme = HeyingTheme.colors
    val metrics = diagnostics.startupMetrics()
    InfoSection(R.string.tv_playback_observed_quality) {
        InfoRow(
            R.string.playback_info_first_frame,
            diagnostics.firstFrameMs?.let {
                stringResource(R.string.playback_info_ms, numbers.format(it))
            },
        )
        if (metrics != null) {
            metrics.coldStart?.let { reason ->
                InfoRow(R.string.playback_info_cold_start, stringResource(when (reason) {
                    PlaybackColdStart.NoWarmSource -> R.string.playback_info_cold_no_warm_source
                    PlaybackColdStart.RulesChanged -> R.string.playback_info_cold_rules_changed
                    PlaybackColdStart.ExternalSubtitle -> R.string.playback_info_cold_sidecar
                    PlaybackColdStart.IntroUnconfirmed -> R.string.playback_info_cold_intro_unconfirmed
                }))
            }
            @Composable fun timingRow(label: Int, ms: Long?) {
                if (ms != null) InfoRow(label, stringResource(R.string.playback_info_ms, numbers.format(ms)))
            }
            timingRow(R.string.playback_info_play_to_picture, metrics.firstFrameMs)
            timingRow(R.string.playback_info_episode_gap, metrics.episodeGapMs)
            timingRow(R.string.playback_info_negotiated, metrics.negotiatedMs)
            timingRow(R.string.playback_info_probed, metrics.probeMs)
            timingRow(R.string.playback_info_prepare, metrics.prepareMs)
            timingRow(R.string.playback_info_media_open, metrics.mediaOpenMs)
            timingRow(if (metrics.firstByteFromNetwork == true) R.string.playback_info_first_network_bytes
                else R.string.playback_info_first_local_bytes, metrics.firstByteMs)
            timingRow(R.string.playback_info_decoder_init, metrics.decoderInitializationMs)
        }
        InfoRow(
            R.string.playback_info_rebuffer,
            stringResource(R.string.playback_info_rebuffer_value, diagnostics.rebufferCount, numbers.format(diagnostics.rebufferMs)),
        )
        InfoRow(R.string.playback_info_dropped, stringResource(R.string.playback_info_dropped_value, diagnostics.droppedFrames))
        Text(stringResource(R.string.playback_info_rebuffer_note), color = theme.muted, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun InfoSection(@StringRes title: Int, content: @Composable () -> Unit) {
    val theme = HeyingTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 2.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.width(3.dp).height(14.dp).clip(CircleShape).background(theme.primary))
            Text(
                stringResource(title),
                color = theme.primary.copy(alpha = 0.92f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f).height(1.dp).background(theme.hairline))
        }
        content()
    }
}

@Composable
private fun InfoRow(
    @StringRes label: Int,
    value: String?,
    modifier: Modifier = Modifier,
    @StringRes missing: Int = R.string.tv_playback_unobserved,
    emphasized: Boolean = false,
) {
    val theme = HeyingTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(.32f), color = theme.muted, fontSize = 13.sp, lineHeight = 19.sp)
        Text(
            value ?: stringResource(missing),
            Modifier.weight(.68f),
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                emphasized -> theme.primary
                value == null -> theme.muted
                else -> theme.onSurface
            },
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun resolution(width: Int, height: Int): String? =
    if (width > 0 && height > 0) stringResource(R.string.playback_info_size, width, height) else null

@Composable
private fun frameRate(rate: Double?, numbers: NumberFormat): String? = rate?.takeIf { it.isFinite() && it > 0 }?.let {
    stringResource(R.string.playback_info_fps, numbers.format(it))
}

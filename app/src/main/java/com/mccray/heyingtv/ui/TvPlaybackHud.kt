package com.mccray.heyingtv.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.LocalTextStyle
import androidx.tv.material3.Text
import com.mccray.heyingtv.PlaybackHudCpuSamples
import com.mccray.heyingtv.PlaybackHudPreferences
import com.mccray.heyingtv.PlaybackHudRange
import com.mccray.heyingtv.PlaybackSession
import com.mccray.heyingtv.R
import com.mccray.heyingtv.playbackHudRange
import com.mccray.heyingtv.rememberPlaybackHudTelemetry
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val hudChipShape = RoundedCornerShape(8.dp)
private val hudTopControlsClearance = 72.dp
private val hudTopRestingOffset = 18.dp
private val hudInfoButtonReserve = 60.dp // 48.dp Info icon + 12.dp spacing
private val hudCpuLabelWidth = 60.dp
private val hudCpuGraphWidth = 68.dp
private val hudCpuGraphShortWidth = 44.dp
private val hudCpuGraphHeight = 16.dp

/**
 * Fixed single-row top clearance for danmaku avoidance, determined solely by top HUD preferences.
 * Network-only keeps 0.dp; never varies with controls, menus, playback rate, or live telemetry.
 */
internal fun playbackHudTopInsetDp(hud: PlaybackHudPreferences): Dp =
    if (hud.resolution || hud.dynamicRange || hud.cpu || hud.clock || hud.playbackRate) 50.dp else 0.dp

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackHudOverlay(
    hud: PlaybackHudPreferences,
    session: PlaybackSession,
    playbackRate: Float,
    controls: Boolean,
    modalOpen: Boolean,
    hideTopLeft: Boolean,
    hideTopRight: Boolean,
    hideBottomLeft: Boolean,
    dockTopPx: Int?,
    viewportHeightPx: Int,
    hasSegmentAction: Boolean,
    hasDockNotice: Boolean,
    onTopRightWidthChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!hud.any) {
        DisposableEffect(Unit) {
            onTopRightWidthChanged(0)
            onDispose { onTopRightWidthChanged(0) }
        }
        return
    }
    DisposableEffect(Unit) {
        onDispose { onTopRightWidthChanged(0) }
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .focusProperties { canFocus = false },
    ) {
        val narrow = maxWidth < 680.dp
        val veryNarrow = maxWidth < 520.dp
        val occludeLeft = modalOpen && narrow
        val showTopLeft = !hideTopLeft && !occludeLeft && (hud.resolution || hud.dynamicRange || hud.cpu)
        val showTopRight = !hideTopRight && (hud.clock || (hud.playbackRate && playbackRate != 1f))
        val showBottomLeft = !hideBottomLeft && !occludeLeft && hud.network

        LaunchedEffect(showTopRight, controls) {
            if (!showTopRight || !controls) onTopRightWidthChanged(0)
        }

        val telemetry = rememberPlaybackHudTelemetry(
            session = session,
            clock = hud.clock,
            network = hud.network,
            cpu = hud.cpu,
        )

        if (showTopLeft) {
            val topPadding = if (controls) hudTopControlsClearance else hudTopRestingOffset
            val showRate = hud.playbackRate && playbackRate != 1f
            val rightReserve = if (showTopRight && !controls) {
                (if (hud.clock) 92.dp else 0.dp) + (if (showRate) 56.dp else 0.dp) + 12.dp
            } else {
                0.dp
            }
            val availableLeftWidth = (maxWidth - TvSafe * 2 - rightReserve).coerceAtLeast(0.dp)
            TopLeftHud(
                hud = hud,
                video = session.diagnostics.video,
                hdr10BaseLayer = session.diagnostics.observedHdr10BaseLayer,
                cpuHistory = telemetry.cpuHistory,
                availableWidth = availableLeftWidth,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = TvSafe, top = topPadding, end = TvSafe + rightReserve)
                    .widthIn(max = availableLeftWidth),
            )
        }

        if (showTopRight) {
            val topPadding = if (controls) 16.dp else hudTopRestingOffset
            val endPadding = if (controls) TvSafe + hudInfoButtonReserve else TvSafe
            val showRate = hud.playbackRate && playbackRate != 1f && !(controls && veryNarrow && hud.clock)
            TopRightHud(
                rate = if (showRate) playbackRate else null,
                clockMillis = if (hud.clock) telemetry.clockMillis else null,
                controls = controls,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = topPadding, end = endPadding)
                    .then(if (controls) Modifier.height(48.dp) else Modifier)
                    .onSizeChanged { onTopRightWidthChanged(if (controls) it.width else 0) },
            )
        }

        if (showBottomLeft) {
            val density = LocalDensity.current
            val bottomPadding = if (controls && dockTopPx != null && viewportHeightPx > 0) {
                val dockHeightDp = with(density) { (viewportHeightPx - dockTopPx).coerceAtLeast(0).toDp() }
                when {
                    hasDockNotice -> dockHeightDp + 8.dp
                    hasSegmentAction -> (dockHeightDp - 40.dp).coerceAtLeast(24.dp)
                    else -> (dockHeightDp - 18.dp).coerceAtLeast(24.dp)
                }
            } else {
                24.dp
            }
            BottomLeftNetworkHud(
                bytesPerSecond = telemetry.networkBytesPerSecond,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = TvSafe, bottom = bottomPadding),
            )
        }
    }
}

private data class TopLeftPlan(
    val showResolution: Boolean,
    val compactResolution: Boolean,
    val showRange: Boolean,
    val compactRange: Boolean,
    val cpuGraphWidth: Dp?,
)

private fun planTopLeftHud(
    availableWidth: Dp,
    hasResolution: Boolean,
    hasRange: Boolean,
    hasCpu: Boolean,
): TopLeftPlan {
    val gap = 6.dp
    fun widthOf(res: Boolean, compactRes: Boolean, range: Boolean, compactRange: Boolean, graph: Dp?): Dp {
        var total = 0.dp
        var count = 0
        if (res) {
            total += if (compactRes) 88.dp else 156.dp
            count++
        }
        if (range) {
            total += if (compactRange) 64.dp else 96.dp
            count++
        }
        if (hasCpu) {
            total += hudCpuLabelWidth + 16.dp + (graph?.let { it + 8.dp } ?: 0.dp)
            count++
        }
        if (count > 1) total += gap * (count - 1)
        return total
    }
    val candidates = buildList {
        val fullGraph = if (hasCpu) hudCpuGraphWidth else null
        val shortGraph = if (hasCpu) hudCpuGraphShortWidth else null
        add(TopLeftPlan(hasResolution, false, hasRange, false, fullGraph))
        if (hasCpu) add(TopLeftPlan(hasResolution, false, hasRange, false, shortGraph))
        add(TopLeftPlan(hasResolution, true, hasRange, true, shortGraph))
        if (hasCpu) add(TopLeftPlan(hasResolution, true, hasRange, true, null))
        if (hasRange && (hasResolution || hasCpu)) add(TopLeftPlan(hasResolution, true, false, true, null))
        if (hasCpu && hasResolution) add(TopLeftPlan(false, true, false, true, null))
    }
    return candidates.firstOrNull { plan ->
        widthOf(plan.showResolution, plan.compactResolution, plan.showRange, plan.compactRange, plan.cpuGraphWidth) <= availableWidth
    } ?: candidates.last()
}

@Composable
private fun TopLeftHud(
    hud: PlaybackHudPreferences,
    video: Format?,
    hdr10BaseLayer: Boolean,
    cpuHistory: List<Int>,
    availableWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val theme = HeyingTheme.colors
    val fullResText = remember(video, hud.resolution) { if (hud.resolution) formatHudResolution(video, compact = false) else null }
    val range = if (hud.dynamicRange) playbackHudRange(video, hdr10BaseLayer) else null
    val hasResolution = fullResText != null
    val hasRange = range != null
    val plan = remember(availableWidth, hasResolution, hasRange, hud.cpu) {
        planTopLeftHud(availableWidth, hasResolution, hasRange, hud.cpu)
    }
    val resText = remember(video, plan, fullResText) {
        when {
            !plan.showResolution -> null
            plan.compactResolution -> formatHudResolution(video, compact = true)
            else -> fullResText
        }
    }
    val rangeText = if (plan.showRange && range != null) hudRangeLabel(range, compact = plan.compactRange) else null
    if (resText == null && rangeText == null && !hud.cpu) return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        resText?.let {
            HudChip {
                Text(
                    it,
                    color = theme.onSurface.copy(alpha = 0.92f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
        if (range != null && rangeText != null) {
            val accent = range != PlaybackHudRange.Sdr
            HudChip(accent = accent) {
                Text(
                    rangeText,
                    color = if (accent) theme.primary else theme.onSurface.copy(alpha = 0.88f),
                    fontSize = 12.sp,
                    fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hud.cpu) {
            val latest = cpuHistory.lastOrNull()?.coerceIn(0, 100)
            val cpuText = if (latest != null) stringResource(R.string.playback_hud_cpu_value, latest)
            else stringResource(R.string.playback_hud_cpu_pending)
            HudChip {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        cpuText,
                        Modifier.widthIn(min = hudCpuLabelWidth),
                        color = theme.onSurface.copy(alpha = 0.92f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                    )
                    plan.cpuGraphWidth?.let { graphWidth ->
                        HudCpuSparkline(
                            history = cpuHistory,
                            lineColor = theme.primary,
                            modifier = Modifier
                                .width(graphWidth)
                                .height(hudCpuGraphHeight),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopRightHud(
    rate: Float?,
    clockMillis: Long?,
    controls: Boolean,
    modifier: Modifier = Modifier,
) {
    val theme = HeyingTheme.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val is24Hour = DateFormat.is24HourFormat(context)
    val timeFormatter = remember(context, configuration, is24Hour) { DateFormat.getTimeFormat(context) }
    val clockText = clockMillis?.let { timeFormatter.format(Date(it)) }
    if (rate == null && clockText == null) return

    Row(
        modifier = modifier,
        verticalAlignment = if (controls) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rate?.let {
            HudChip(accent = true) {
                Text(
                    hudRateLabel(it),
                    color = theme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
        clockText?.let {
            HudChip {
                Text(
                    it,
                    color = theme.onSurface.copy(alpha = 0.94f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun BottomLeftNetworkHud(
    bytesPerSecond: Long?,
    modifier: Modifier = Modifier,
) {
    val theme = HeyingTheme.colors
    val label = if (bytesPerSecond != null) {
        val mbPerSecond = bytesPerSecond.coerceAtLeast(0L) / 1_000_000.0
        val formatted = if (mbPerSecond >= 10.0 || mbPerSecond == 0.0) {
            String.format(Locale.US, "%.1f", mbPerSecond)
        } else {
            String.format(Locale.US, "%.2f", mbPerSecond)
        }
        stringResource(R.string.playback_hud_network_value, formatted)
    } else {
        stringResource(R.string.playback_hud_network_pending)
    }
    HudChip(modifier = modifier) {
        Text(
            label,
            color = if (bytesPerSecond != null && bytesPerSecond > 0L) theme.onSurface.copy(alpha = 0.92f) else theme.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun HudChip(
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    content: @Composable () -> Unit,
) {
    val theme = HeyingTheme.colors
    Box(
        modifier
            .clip(hudChipShape)
            .background(theme.panelSurface.copy(alpha = 0.74f))
            .border(
                width = 1.dp,
                color = if (accent) theme.primary.copy(alpha = 0.36f) else theme.panelBorder,
                shape = hudChipShape,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun HudCpuSparkline(
    history: List<Int>,
    lineColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val pad = 1.5.dp.toPx()
        val usableH = (h - pad * 2f).coerceAtLeast(1f)

        // Subtle fixed 50% baseline for 0-100% scale reference.
        val midY = pad + usableH * 0.5f
        drawLine(Color.White.copy(alpha = 0.14f), Offset(0f, midY), Offset(w, midY), 0.75.dp.toPx())

        val maxSlots = PlaybackHudCpuSamples.coerceAtLeast(2)
        val samples = if (history.size > maxSlots) history.takeLast(maxSlots) else history
        if (samples.isEmpty()) return@Canvas

        fun yFor(percent: Int): Float = pad + usableH * (1f - percent.coerceIn(0, 100) / 100f)

        if (samples.size == 1) {
            drawCircle(lineColor, 2.dp.toPx(), Offset(w - pad, yFor(samples[0])))
            return@Canvas
        }

        val stepX = w / (maxSlots - 1).toFloat()
        val startSlot = maxSlots - samples.size
        val line = Path()
        val fill = Path()
        var lastX = 0f
        var lastY = 0f
        samples.forEachIndexed { index, value ->
            val x = ((startSlot + index) * stepX).coerceIn(0f, w)
            val y = yFor(value)
            if (index == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, h)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }
        fill.lineTo(lastX, h)
        fill.close()

        drawPath(fill, lineColor.copy(alpha = 0.20f))
        drawPath(line, lineColor, style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(lineColor, 2.dp.toPx(), Offset(lastX, lastY))
    }
}

private fun formatHudResolution(video: Format?, compact: Boolean): String? {
    if (video == null) return null
    val size = if (video.width > 0 && video.height > 0) "${video.width}×${video.height}" else null
    val fps = video.frameRate.takeIf { it.isFinite() && it > 0f }?.let { formatHudFps(it) }
    return when {
        size != null && fps != null -> if (compact) size else "$size · $fps"
        size != null -> size
        fps != null -> fps
        else -> null
    }
}

private fun formatHudFps(fps: Float): String {
    val rounded = fps.roundToInt()
    return if (abs(fps - rounded) < 0.05f) "$rounded fps"
    else "${String.format(Locale.US, "%.2f", fps)} fps"
}

private fun hudRateLabel(rate: Float): String = "${rate.toString().removeSuffix(".0")}×"

@Composable
private fun hudRangeLabel(range: PlaybackHudRange, compact: Boolean): String = stringResource(
    when (range) {
        PlaybackHudRange.Sdr -> R.string.playback_hud_range_sdr
        PlaybackHudRange.Hlg -> R.string.playback_hud_range_hlg
        PlaybackHudRange.HdrPq -> R.string.playback_hud_range_hdr_pq
        PlaybackHudRange.Hdr10 -> R.string.playback_hud_range_hdr10
        PlaybackHudRange.Hdr10BaseLayer -> if (compact) R.string.playback_hud_range_hdr10_base_compact else R.string.playback_hud_range_hdr10_base
        PlaybackHudRange.DolbyVision -> if (compact) R.string.playback_hud_range_dv_compact else R.string.playback_hud_range_dv
    },
)

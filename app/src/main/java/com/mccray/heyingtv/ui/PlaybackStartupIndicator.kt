package com.mccray.heyingtv.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import com.mccray.heyingtv.PlaybackDownloadMeter
import com.mccray.heyingtv.R
import com.mccray.heyingtv.playbackHudDownloadRate
import java.util.Locale
import kotlinx.coroutines.delay

private const val StartupDelayMs = 180L
private const val RotationMs = 1_200L

@Composable
internal fun PlaybackStartupIndicator(startupMs: Long, meter: PlaybackDownloadMeter?, modifier: Modifier) {
    val animate = rememberTvAnimationsEnabled()
    val accent = HeyingTheme.colors.primary
    // 沿用点击播放时的时间基准。快速起播不闪现，切换到播放器时也不重启动画。
    var elapsed by remember(startupMs) { mutableLongStateOf(SystemClock.uptimeMillis() - startupMs) }
    LaunchedEffect(startupMs, animate) {
        delay((StartupDelayMs - elapsed).coerceAtLeast(0))
        elapsed = SystemClock.uptimeMillis() - startupMs
        if (animate) while (true) {
            withFrameNanos { elapsed = SystemClock.uptimeMillis() - startupMs }
        }
    }
    Column(
        modifier.height(92.dp).graphicsLayer {
            alpha = when {
                elapsed < StartupDelayMs -> 0f
                !animate -> 1f
                else -> ((elapsed - StartupDelayMs) / 140f).coerceIn(0f, 1f)
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(54.dp).drawWithCache {
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                drawCircle(Color.Black.copy(alpha = .35f))
                drawCircle(Color.White.copy(alpha = .16f), style = stroke)
                val rotation = if (animate) (elapsed % RotationMs) * 360f / RotationMs else 0f
                drawArc(accent, rotation - 90f, 110f, useCenter = false, style = stroke)
            }
        }, contentAlignment = Alignment.Center) {
            Icon(Icons.Default.PlayArrow, stringResource(R.string.tv_playback_loading),
                Modifier.size(27.dp), tint = Color.White)
        }
        Spacer(Modifier.height(10.dp))
        if (meter != null) StartupDownloadSpeed(meter)
    }
}

@Composable
private fun StartupDownloadSpeed(meter: PlaybackDownloadMeter) {
    var rate by remember(meter) { mutableLongStateOf(0L) }
    LaunchedEffect(meter) {
        var at = SystemClock.elapsedRealtime()
        var bytes = meter.bytes
        while (true) {
            delay(400)
            val now = SystemClock.elapsedRealtime()
            val received = meter.bytes
            rate = playbackHudDownloadRate(received - bytes, now - at) ?: 0L
            at = now
            bytes = received
        }
    }
    if (rate <= 0) return
    val text = if (rate < 1_000_000L) {
        stringResource(R.string.tv_playback_startup_speed_kb, String.format(Locale.US, "%.1f", rate / 1_000.0))
    } else {
        stringResource(R.string.tv_playback_startup_speed, String.format(Locale.US, "%.1f", rate / 1_000_000.0))
    }
    PlaybackText(text, fontSize = 15.sp, maxLines = 1)
}

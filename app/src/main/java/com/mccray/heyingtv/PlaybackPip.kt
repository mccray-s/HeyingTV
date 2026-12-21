package com.mccray.heyingtv

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.graphics.Rect
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.util.Rational
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToInt

// 兼顾超宽和竖屏视频。超出系统范围时窗口留黑边，视频本身仍按原比例显示。
internal fun pipAspectThousandths(aspect: Float): Int =
    if (aspect.isFinite() && aspect > 0f) (aspect * 1_000).roundToInt().coerceIn(420, 2_380) else 1_778

internal fun autoPipAllowed(preference: Boolean, eligible: Boolean, playing: Boolean) =
    preference && eligible && playing

/** 关闭小窗时，退出 PiP 和 Activity 停止的回调顺序因系统而异。展开到全屏不会同时满足两者。 */
internal class PipDismissal {
    private var wasPinned = false
    var stopped = false
        private set

    fun start() { stopped = false }

    fun update(pinned: Boolean, resumed: Boolean = false, stopping: Boolean = false): Boolean {
        if (stopping) stopped = true
        if (resumed) stopped = false
        if (pinned || resumed) wasPinned = pinned
        val dismissed = wasPinned && stopped && !pinned
        if (dismissed) wasPinned = false
        return dismissed
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackPip(private val activity: Activity) {
    val supported = Build.VERSION.SDK_INT >= 26 &&
        activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    var active by mutableStateOf(false)
        private set
    private val dismissal = PipDismissal()
    private var onDismiss: (() -> Unit)? = null
    private var session: PlaybackSession? = null
    private var automatic = false
    private var ratio = 1_778
    private var bounds: Rect? = null

    fun attach(current: PlaybackSession, close: () -> Unit) {
        session = current
        onDismiss = close
    }

    fun detach(current: PlaybackSession) {
        if (session !== current) return
        update(false, 0f)
        session = null
        onDismiss = null
    }

    fun update(auto: Boolean, aspect: Float) {
        if (!supported || Build.VERSION.SDK_INT < 26) return
        val nextRatio = pipAspectThousandths(aspect)
        val nextBounds = if (active) bounds else {
            val surface = session?.view?.videoSurfaceView
            Rect().takeIf { surface?.getGlobalVisibleRect(it) == true && !it.isEmpty }
        }
        if (automatic == auto && ratio == nextRatio && bounds == nextBounds) return
        automatic = auto
        ratio = nextRatio
        bounds = nextBounds
        try {
            activity.setPictureInPictureParams(params())
        } catch (_: RuntimeException) {
            // 个别固件声明了 PiP 但拒绝设置参数。保留正常播放，手动进入时再提示。
            automatic = false
        }
    }

    @RequiresApi(26)
    private fun params(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(ratio, 1_000))
        bounds?.let { builder.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(automatic)
        return builder.build()
    }

    fun enter(manual: Boolean): Boolean {
        if (!supported || Build.VERSION.SDK_INT < 26 || active || activity.isFinishing ||
            activity.isDestroyed || session == null) return false
        val entered = try {
            activity.enterPictureInPictureMode(params())
        } catch (_: RuntimeException) {
            false
        }
        if (entered) onModeChanged(true)
        else if (manual) Toast.makeText(activity, R.string.tv_playback_pip_failed, Toast.LENGTH_SHORT).show()
        return entered
    }

    fun onLeave() {
        if (Build.VERSION.SDK_INT < 31 && automatic && session?.player?.isPlaying == true) enter(manual = false)
    }

    fun onStart() = dismissal.start()

    fun onModeChanged(pinned: Boolean, resumed: Boolean = false) {
        active = pinned
        if (dismissal.update(pinned, resumed) && !activity.isChangingConfigurations) onDismiss?.invoke()
    }

    fun onStop() {
        // 画中画可见时通常只有 onPause；真正不可见时不能让视频在后台继续出声。
        session?.pause()
        if (dismissal.update(activity.isInPictureInPictureMode, stopping = true) &&
            !activity.isChangingConfigurations) onDismiss?.invoke()
    }

    fun canControl(player: Player) = !dismissal.stopped && session?.player === player
}

/** 让系统小窗控制同一台播放器，不创建后台播放器或第二个解码器。 */
internal class PipMediaControls(activity: MainActivity, private val player: Player) : Player.Listener {
    private val media = MediaSession(activity, "HeyingTV")

    init {
        media.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { if (activity.pip.canControl(player)) player.play() }
            override fun onPause() { if (activity.pip.canControl(player)) player.pause() }
            override fun onStop() = onPause()
        })
        player.addListener(this)
        publish()
        media.isActive = true
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) publish()
    }

    private fun publish() {
        val state = when {
            player.isPlaying -> PlaybackState.STATE_PLAYING
            player.playWhenReady && player.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
            else -> PlaybackState.STATE_PAUSED
        }
        media.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
            .setState(state, player.currentPosition.coerceAtLeast(0), player.playbackParameters.speed).build())
    }

    fun release() {
        player.removeListener(this)
        media.setCallback(null)
        media.release()
    }
}

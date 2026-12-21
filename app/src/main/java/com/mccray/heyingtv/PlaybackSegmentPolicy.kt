package com.mccray.heyingtv

internal enum class PlaybackSegmentCue { SkipIntro, SkipCredits, FinishEpisode, NextEpisode }

internal data class PlaybackSegmentAction(
    val cue: PlaybackSegmentCue,
    val kind: PlaybackSegmentKind,
    val range: PlaybackSegment,
    val automatic: Boolean,
)

internal fun PlaybackResolvedSegments.actionAt(positionMs: Long, isEpisode: Boolean,
    autoplayNextEpisode: Boolean, hasPlayableSuccessor: Boolean,
): PlaybackSegmentAction? {
    for (kind in PlaybackSegmentKind.entries) {
        val candidate = get(kind)?.candidate?.takeIf { it.allowsPrompt && !it.noSegment } ?: continue
        val range = candidate.segments.firstOrNull { it.contains(positionMs) } ?: continue
        val cue = when {
            kind == PlaybackSegmentKind.Intro -> PlaybackSegmentCue.SkipIntro
            range.toEnd && isEpisode -> if (autoplayNextEpisode && hasPlayableSuccessor)
                PlaybackSegmentCue.NextEpisode else PlaybackSegmentCue.FinishEpisode
            range.toEnd -> continue
            else -> PlaybackSegmentCue.SkipCredits
        }
        return PlaybackSegmentAction(cue, kind, range, candidate.allowsAutoSkip)
    }
    return null
}

/** Multiple credit intervals must not shorten the preloader's horizon across intervening scenes. */
internal fun PlaybackResolvedSegments.terminalCredits(): PlaybackSegment? =
    credits?.candidate?.takeIf { it.allowsAutoSkip && it.allowsPrompt && !it.noSegment }
        ?.segments?.singleOrNull()?.takeIf { it.toEnd && it.endMs != null }

internal fun PlaybackSegmentAction.modeFor(preferences: PlaybackPreferences, isEpisode: Boolean): PlaybackSegmentMode {
    val mode = when {
        kind == PlaybackSegmentKind.Intro -> preferences.introMode
        isEpisode -> preferences.episodeCreditsMode
        else -> preferences.movieCreditsMode
    }
    return if (mode == PlaybackSegmentMode.Auto && !automatic) PlaybackSegmentMode.Prompt else mode
}

internal fun PlaybackPreferences.segmentDelaySeconds(kind: PlaybackSegmentKind, isEpisode: Boolean): Int = when {
    kind == PlaybackSegmentKind.Intro -> introDelaySeconds
    isEpisode -> episodeCreditsDelaySeconds
    else -> movieCreditsDelaySeconds
}

// 有倒计时的片头仍需从原位置起播，不能把预加载起点直接移到正片。
internal val PlaybackPreferences.preloadIntroMode: PlaybackSegmentMode
    get() = if (introMode == PlaybackSegmentMode.Auto && introDelaySeconds > 0) PlaybackSegmentMode.Prompt else introMode

/** 按实际播放秒数计时。队列更新可能把“结束本集”变为“下一集”，同一片段沿用原计时。 */
internal class PlaybackSegmentCountdown {
    private var range: PlaybackSegment? = null
    private var durationMs = 0L
    private var remainingMs = 0L
    private var runningSince: Long? = null

    fun pause(nowMs: Long) {
        runningSince?.let { remainingMs = (remainingMs - (nowMs - it).coerceAtLeast(0)).coerceAtLeast(0) }
        runningSince = null
    }

    fun reset() {
        range = null
        durationMs = 0L
        remainingMs = 0L
        runningSince = null
    }

    fun tick(segment: PlaybackSegment?, seconds: Int, playing: Boolean, nowMs: Long): Long {
        pause(nowMs)
        val duration = if (segment == null) 0L else seconds * 1_000L
        if (range != segment || durationMs != duration) {
            range = segment
            durationMs = duration
            remainingMs = duration
        }
        if (playing && remainingMs > 0) runningSince = nowMs
        return remainingMs
    }

    // 保留倒计时期间需要播放的数据，不能在片尾标记起点就停止预读。
    fun forReadAhead(segment: PlaybackSegment, seconds: Int, positionMs: Long, speed: Float): PlaybackSegment? {
        if (seconds == 0) return segment
        val delayMs = seconds * 1_000L
        val remaining = if (segment == range && durationMs == delayMs) remainingMs else delayMs
        val start = segment.delayedSkipPosition(positionMs, remaining, speed) ?: return null
        return segment.copy(startMs = start)
    }
}

// 剩余片段播不完整个倒计时时，仅保留手动操作，不能为了赶在结束前而缩短延迟。
internal fun PlaybackSegment.delayedSkipPosition(positionMs: Long, remainingMs: Long, speed: Float): Long? {
    val end = endMs ?: return null
    val from = maxOf(startMs, positionMs)
    val offset = (remainingMs * speed).toLong()
    return if (offset < end - from) from + offset else null
}

private fun PlaybackSegment.contains(positionMs: Long): Boolean =
    endMs != null && startMs >= 0 && positionMs >= startMs && positionMs < endMs

private fun PlaybackSegment.overlaps(other: PlaybackSegment): Boolean =
    endMs != null && other.endMs != null && startMs < other.endMs && other.startMs < endMs

/** A late revision of an already consumed or replayed interval must not jump again. */
internal class PlaybackSegmentPass {
    private val suppressed = mutableListOf<PlaybackSegment>()
    private val seeks = mutableListOf<Pair<Long, Long>>()

    fun shouldSkip(action: PlaybackSegmentAction, enabled: Boolean, playing: Boolean): Boolean =
        action.automatic && canSkip(action.range, enabled, playing)

    fun canSkip(range: PlaybackSegment, enabled: Boolean, playing: Boolean): Boolean =
        enabled && playing && !isSuppressed(range)

    fun isSuppressed(range: PlaybackSegment): Boolean =
        suppressed.any { it.overlaps(range) } || seeks.any { (from, to) -> range.replaying(from, to) }

    fun onUserSeek(fromMs: Long, targetMs: Long, ranges: List<PlaybackSegment>) {
        seeks.add(fromMs to targetMs)
        ranges.filter { it.replaying(fromMs, targetMs) }.forEach(::suppress)
    }

    fun suppress(range: PlaybackSegment) {
        if (!suppressed.any { it == range }) suppressed.add(range)
    }

    private fun PlaybackSegment.replaying(fromMs: Long, targetMs: Long): Boolean =
        endMs != null && (contains(targetMs) || targetMs < fromMs && fromMs >= startMs && targetMs < endMs)
}

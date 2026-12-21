package com.mccray.heyingtv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** 每个播放会话只负责当前条目，已识别的剧集跨季、跨片源共用选择。 */
internal class PlaybackRateSelection(
    private val prefs: SharedPreferences,
    private val namespace: String,
    item: EmbyItem,
) {
    constructor(context: Context, namespace: String, item: EmbyItem) : this(
        context.getSharedPreferences("playback_rates", Context.MODE_PRIVATE), namespace, item,
    )

    private val episode = item.kind == EmbyKind.EPISODE
    private val itemKey = key("item", item.id)
    private var seriesKey by mutableStateOf<String?>(null)
    val forSeries: Boolean get() = seriesKey != null
    var customRate by mutableStateOf(read(itemKey)?.rate)
        private set

    // “跟随全局”也要记录先后顺序，否则迟到的单集倍速会在重启后复活。
    private data class Choice(val revision: Long, val rate: Float?) {
        fun encode() = "$revision:${rate ?: "global"}"
    }

    private fun key(scope: String, id: String) = danmakuBindingKey("playback-rate-v1", namespace, scope, id)

    private fun stored(key: String): String? = try {
        prefs.getString(key, null)
    } catch (_: ClassCastException) {
        null
    }

    private fun read(key: String): Choice? {
        val raw = stored(key) ?: return null
        if (':' !in raw) return raw.playbackRateOrNull()?.let { Choice(0, it) }
        val revision = raw.substringBefore(':').toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val value = raw.substringAfter(':')
        return Choice(revision, if (value == "global") null else value.playbackRateOrNull() ?: return null)
    }

    /** 队列可能在换源或重启后才补全剧 ID。合并时以最后一次成功选择为准。 */
    fun resolveSeries(id: String?) {
        if (!episode || forSeries || id.isNullOrBlank()) return
        val target = key("series", id)
        val pending = read(itemKey)
        val series = read(target)
        val usePending = pending != null && (series == null || pending.revision > series.revision)
        seriesKey = target
        customRate = if (usePending) pending?.rate else series?.rate
        if (pending != null) {
            prefs.edit {
                remove(itemKey)
                if (usePending) putString(target, pending.encode())
            }
        }
    }

    // null 表示跟随全局。显式选择与全局相同的数字也应保留，之后可以独立调整。
    fun rememberApplied(rate: Float?) {
        if (rate != null && rate !in playbackRates) return
        val target = seriesKey ?: itemKey
        // 所有写入均由主线程上的播放器回调发起，序号与选择一起落盘，不依赖设备时钟。
        val revision = (stored("revision")?.toLongOrNull() ?: 0L) + 1
        prefs.edit {
            putString("revision", revision.toString())
            if (!episode && rate == null) remove(target) else putString(target, Choice(revision, rate).encode())
        }
        customRate = rate
    }
}

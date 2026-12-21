package com.mccray.heyingtv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class DanmakuScope { Episode, Season, Series }

internal data class DanmakuRecord(val scope: DanmakuScope, val anchor: DanmakuSeriesBinding) {
    val binding get() = anchor.binding
    val offset: Int? get() {
        val episode = anchor.episode ?: return null
        return danmakuEpisodeNumber(binding.episode)?.episode?.minus(episode)
    }
}

internal class DanmakuMemory(
    private val settings: DanmakuSettings,
    private val exactKey: String,
    namespace: String,
    private val item: EmbyItem,
) {
    private val seasonKey = danmakuSeasonKey(namespace, item)
    private val seriesKey = danmakuSeriesKey(namespace, item)
    val canShare = item.isNumberedDanmakuEpisode() && seasonKey != null
    val defaultScope = if (canShare) DanmakuScope.Season else DanmakuScope.Episode
    val scopes = if (canShare) DanmakuScope.entries else listOf(DanmakuScope.Episode)
    var records by mutableStateOf(read())
        private set

    private fun read(): List<DanmakuRecord> = buildList {
        settings.binding(exactKey)?.let { add(DanmakuRecord(DanmakuScope.Episode, danmakuSeriesBinding(it, item))) }
        if (canShare) {
            seasonKey?.let(settings::seriesBinding)?.let { add(DanmakuRecord(DanmakuScope.Season, it)) }
            seriesKey?.let(settings::seriesBinding)?.let { add(DanmakuRecord(DanmakuScope.Series, it)) }
        }
    }

    private fun key(scope: DanmakuScope): String = when (scope) {
        DanmakuScope.Episode -> exactKey
        DanmakuScope.Season -> requireNotNull(seasonKey)
        DanmakuScope.Series -> requireNotNull(seriesKey)
    }

    fun save(binding: DanmakuBinding, requested: DanmakuScope): DanmakuScope {
        val anchor = danmakuSeriesBinding(binding, item)
        val scope = if (requested in scopes && anchor.expectedEpisode(item) != null) requested else DanmakuScope.Episode
        settings.saveChoice(exactKey, key(scope).takeUnless { scope == DanmakuScope.Episode }, anchor)
        records = read()
        return scope
    }

    fun canMove(record: DanmakuRecord, to: DanmakuScope): Boolean {
        if (to == record.scope || to !in scopes || record !in records) return false
        if (to == DanmakuScope.Episode) return record.anchor.itemId == item.id
        return record.anchor.season == item.seasonNumber && record.anchor.expectedEpisode(item) != null
    }

    fun move(record: DanmakuRecord, to: DanmakuScope) {
        if (!canMove(record, to)) return
        settings.moveBinding(key(record.scope), key(to), record.anchor, to == DanmakuScope.Episode)
        records = read()
    }

    fun clear(scope: DanmakuScope) {
        if (scope !in scopes) return
        settings.forgetBinding(key(scope))
        records = read()
    }
}

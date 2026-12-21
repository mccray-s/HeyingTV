package com.mccray.heyingtv

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class DanmakuStyle(
    val enabled: Boolean = true,
    val scroll: Boolean = true,
    val top: Boolean = true,
    val bottom: Boolean = true,
    val offsetSeconds: Int = 0,
    val fontSize: Int = 22,
    val outlineTenths: Int = 15,
    val speedPercent: Int = 100,
    val opacityPercent: Int = 85,
    val areaPercent: Int = 25,
    val densityPercent: Int = 70,
)

internal data class DanmakuBinding(
    val apiId: String, val keyword: String, val title: String, val source: String, val episode: String,
)

internal data class DanmakuSeriesBinding(
    val binding: DanmakuBinding,
    val season: Int?,
    val episode: Int?,
    val itemId: String,
)

internal data class DanmakuEpisodeNumber(val season: Int?, val episode: Int)

private val danmakuSeasonEpisode = Regex("""(?i)(?<![a-z0-9])S(\d{1,3})E(\d{1,5})(?![a-z0-9])""")
private val danmakuSpecial = Regex("""特别篇|特別篇|番外|总集篇|總集篇|预告|預告|花絮|合集|(?i)\b(?:SP|OVA|OAD|specials?)\d*\b""")
private val danmakuChineseEpisode = Regex("""第\s*(\d{1,5})\s*[集话話]""")
private val danmakuChineseSeason = Regex("""第\s*(\d{1,3})\s*季""")
private val danmakuPlainEpisode = Regex("""\d{1,5}""")
private val danmakuDateOrRange = Regex("""\d{4,}|\d\s*[-—–.至到年月]\s*\d|\d+\s*[集话話季期]|(?i)\b(?:ep?|s)\s*\d+""")
private val danmakuDescriptionNumber = Regex("""\d+(?=[\u4e00-\u9fff]|[a-zA-Z]{2,}[\u4e00-\u9fff])""")
private val danmakuAmbiguousEpisode = Regex("""第[^·]*[集话話季]|[上下中前后後]篇|[上下中]半|[上下中]$|[上下中][集话話]|[（(\[【]\s*[上下中]|[上下中]\s*[）)\]】]|(?i)\bpart\b|[~～/／+＋&＆]""")

/** Only explicit, unambiguous coordinates; dates, ranges and multi-part labels are not episodes. */
internal fun danmakuEpisodeNumber(title: String): DanmakuEpisodeNumber? {
    val text = title.trim()
    if (danmakuSpecial.containsMatchIn(text)) return null
    if (text.matches(danmakuPlainEpisode)) {
        return text.toIntOrNull()?.takeIf { it > 0 }?.let { DanmakuEpisodeNumber(null, it) }
    }
    val combined = danmakuSeasonEpisode.findAll(text).toList()
    val chinese = danmakuChineseEpisode.findAll(text).toList()
    val seasons = danmakuChineseSeason.findAll(text).toList()
    if (combined.size + chinese.size != 1 || seasons.size > 1 || combined.isNotEmpty() && seasons.isNotEmpty()) return null
    val episodeMatch = (combined + chinese).single()
    val rest = text.removeRange(episodeMatch.range).let {
        if (seasons.isEmpty()) it else danmakuChineseSeason.replace(it, "")
    }
    if (danmakuAmbiguousEpisode.containsMatchIn(rest)) return null
    if (rest.any(Char::isDigit)) {
        // LogVar 的“第2集 1个决定改变结局”含剧情数字。只放宽分隔后的中文简介，仍拒绝日期、范围和第二个集号。
        val suffix = text.substring(episodeMatch.range.last + 1)
        if (suffix.firstOrNull()?.isWhitespace() != true || danmakuDateOrRange.containsMatchIn(rest) ||
            rest.count(Char::isDigit) != suffix.count(Char::isDigit) ||
            danmakuDescriptionNumber.replace(suffix, "").any(Char::isDigit)) return null
    }
    val season = if (combined.isNotEmpty()) episodeMatch.groupValues[1].toIntOrNull()
        else seasons.singleOrNull()?.groupValues?.get(1)?.toIntOrNull()
    val episode = episodeMatch.groupValues[if (combined.isNotEmpty()) 2 else 1].toIntOrNull() ?: return null
    if (episode <= 0 || season != null && season <= 0) return null
    return DanmakuEpisodeNumber(season, episode)
}

internal fun danmakuSeriesKey(namespace: String, item: EmbyItem): String? =
    item.seriesId?.takeIf { namespace.isNotBlank() && it.isNotBlank() && item.kind == EmbyKind.EPISODE }
        ?.let { danmakuBindingKey("series", namespace, it) }

internal fun danmakuSeasonKey(namespace: String, item: EmbyItem): String? {
    val series = danmakuSeriesKey(namespace, item) ?: return null
    val season = item.seasonNumber?.takeIf { it > 0 } ?: return null
    return danmakuBindingKey("season", series, season.toString())
}

internal fun EmbyItem.isNumberedDanmakuEpisode(): Boolean {
    if (kind != EmbyKind.EPISODE || (seasonNumber ?: 0) <= 0 || (episodeNumber ?: 0) <= 0 ||
        danmakuSpecial.containsMatchIn(title)) return false
    // 不能先删掉所有集号再检查歧义，否则合并集也会被当成普通单集。
    if (danmakuChineseEpisode.containsMatchIn(title) || danmakuSeasonEpisode.containsMatchIn(title)) {
        val number = danmakuEpisodeNumber(title) ?: return false
        return number.episode == episodeNumber && (number.season == null || number.season == seasonNumber)
    }
    return !danmakuAmbiguousEpisode.containsMatchIn(danmakuChineseSeason.replace(title, ""))
}

internal fun danmakuSeriesBinding(binding: DanmakuBinding, item: EmbyItem): DanmakuSeriesBinding =
    DanmakuSeriesBinding(binding, item.seasonNumber?.takeIf { it > 0 }, item.episodeNumber?.takeIf { it > 0 }, item.id)

internal fun danmakuBoundAnime(binding: DanmakuBinding, candidates: List<DanmakuAnime>): DanmakuAnime? =
    candidates.singleOrNull { it.title == binding.title && it.source == binding.source }

// 只在同季使用已确认的集号差。跨季必须有明确季号且没有偏移。
internal fun DanmakuSeriesBinding.expectedEpisode(item: EmbyItem): Int? {
    if (item.seriesId.isNullOrBlank() || !item.isNumberedDanmakuEpisode()) return null
    val anchor = danmakuEpisodeNumber(binding.episode) ?: return null
    val startSeason = season ?: return null
    val startEpisode = episode ?: return null
    val current = item.episodeNumber ?: return null
    if (anchor.season != null && anchor.season != startSeason) return null
    if (item.seasonNumber != startSeason) {
        return current.takeIf { anchor.season != null && anchor.episode == startEpisode }
    }
    val expected = anchor.episode.toLong() + current - startEpisode
    return expected.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}

internal fun danmakuSeriesEpisode(
    remembered: DanmakuSeriesBinding,
    item: EmbyItem,
    episodes: List<DanmakuEpisode>,
): DanmakuEpisode? {
    if (remembered.itemId == item.id) return episodes.singleOrNull { it.title == remembered.binding.episode }
    val expected = remembered.expectedEpisode(item) ?: return null
    return episodes.singleOrNull {
        val number = danmakuEpisodeNumber(it.title)
        number != null && number.episode == expected &&
            (number.season == item.seasonNumber || number.season == null && item.seasonNumber == remembered.season)
    }
}

internal class DanmakuSettings(
    private val prefs: SharedPreferences,
    val client: LogVarClient = LogVarClient(),
) {
    constructor(context: Context) : this(context.getSharedPreferences("danmaku", Context.MODE_PRIVATE))
    private val bindings = jsonObject(prefs.getString("bindings", null))
    private val seriesBindings = jsonObject(prefs.getString("series_bindings", null))
    var apis by mutableStateOf(readApis(prefs.getString("apis", null)))
        private set
    var defaultId by mutableStateOf(prefs.getString("default", null))
        private set
    var style by mutableStateOf(readStyle(prefs.getString("style", null)))
        private set

    fun saveApi(id: String?, name: String, url: String) {
        val old = apis.firstOrNull { it.id == id }
        val saved = DanmakuApi(if (old?.url == url) old.id else UUID.randomUUID().toString(), name, url)
        val first = defaultId == null || defaultId == old?.id
        if (old != null && old.id != saved.id) removeBindings(old.id)
        apis = if (old == null) apis + saved else apis.map { if (it.id == old.id) saved else it }
        if (first) defaultId = saved.id
        saveApis()
    }

    fun deleteApi(id: String) {
        removeBindings(id)
        apis = apis.filterNot { it.id == id }
        if (defaultId == id) defaultId = apis.firstOrNull()?.id
        saveApis()
    }

    fun selectDefault(id: String) {
        defaultId = id
        prefs.edit().putString("default", id).apply()
    }

    fun setDisplay(value: DanmakuStyle) {
        if (style == value) return
        style = value
        val data = JSONObject().put("enabled", value.enabled).put("scroll", value.scroll)
            .put("top", value.top).put("bottom", value.bottom).put("offset", value.offsetSeconds)
            .put("font", value.fontSize).put("outline", value.outlineTenths).put("speed", value.speedPercent)
            .put("opacity", value.opacityPercent).put("area", value.areaPercent).put("density", value.densityPercent)
        prefs.edit().putString("style", data.toString()).apply()
    }

    fun binding(key: String): DanmakuBinding? = bindings.optJSONObject(key)?.let {
        DanmakuBinding(it.optString("api"), it.optString("keyword"), it.optString("title"),
            it.optString("source"), it.optString("episode"))
    }

    fun rememberBinding(key: String, value: DanmakuBinding) {
        putBinding(key, value)
        saveBindings()
    }

    private fun putBinding(key: String, value: DanmakuBinding) {
        bindings.remove(key)
        if (bindings.length() >= 500) bindings.keys().let { if (it.hasNext()) { it.next(); it.remove() } }
        bindings.put(key, JSONObject().put("api", value.apiId).put("keyword", value.keyword)
            .put("title", value.title).put("source", value.source).put("episode", value.episode))
    }

    fun seriesBinding(key: String): DanmakuSeriesBinding? = seriesBindings.optJSONObject(key)?.let {
        val binding = it.optJSONObject("binding") ?: return@let null
        val season = it.optInt("season", -1).takeIf { number -> number > 0 }
        val episode = it.optInt("episode", -1).takeIf { number -> number > 0 }
        DanmakuSeriesBinding(DanmakuBinding(binding.optString("api"), binding.optString("keyword"),
            binding.optString("title"), binding.optString("source"), binding.optString("episode")), season, episode, it.optString("item"))
    }

    fun rememberSeriesBinding(key: String, value: DanmakuSeriesBinding) {
        putShared(key, value)
        saveBindings()
    }

    private fun putShared(key: String, value: DanmakuSeriesBinding) {
        seriesBindings.remove(key)
        if (seriesBindings.length() >= 500) seriesBindings.keys().let { if (it.hasNext()) { it.next(); it.remove() } }
        val binding = value.binding
        seriesBindings.put(key, JSONObject().put("season", value.season).put("episode", value.episode).put("item", value.itemId)
            .put("binding", JSONObject().put("api", binding.apiId).put("keyword", binding.keyword)
                .put("title", binding.title).put("source", binding.source).put("episode", binding.episode)))
    }

    fun saveChoice(exactKey: String, sharedKey: String?, value: DanmakuSeriesBinding) {
        putBinding(exactKey, value.binding)
        if (sharedKey != null) putShared(sharedKey, value)
        saveBindings()
    }

    fun forgetBinding(key: String) {
        bindings.remove(key)
        seriesBindings.remove(key)
        saveBindings()
    }

    fun moveBinding(from: String, to: String, value: DanmakuSeriesBinding, toEpisode: Boolean) {
        // 保留手动确认过的精确集数；缩小范围时仅移除选中的共享记录。
        seriesBindings.remove(from)
        if (toEpisode) putBinding(to, value.binding) else putShared(to, value)
        saveBindings()
    }

    private fun saveBindings() {
        prefs.edit().putString("bindings", bindings.toString())
            .putString("series_bindings", seriesBindings.toString()).apply()
    }

    private fun removeBindings(id: String) {
        val keys = bindings.keys()
        while (keys.hasNext()) if (binding(keys.next())?.apiId == id) keys.remove()
        val seriesKeys = seriesBindings.keys()
        while (seriesKeys.hasNext()) if (seriesBinding(seriesKeys.next())?.binding?.apiId == id) seriesKeys.remove()
    }

    private fun saveApis() {
        val data = JSONArray()
        apis.forEach { data.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        prefs.edit().putString("apis", data.toString()).putString("default", defaultId)
            .putString("bindings", bindings.toString()).putString("series_bindings", seriesBindings.toString()).apply()
    }
}

internal fun danmakuBindingKey(vararg parts: String): String {
    val hash = MessageDigest.getInstance("SHA-256")
    parts.forEach { hash.update(it.length.toString().toByteArray()); hash.update(0); hash.update(it.toByteArray()) }
    return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

private fun jsonObject(raw: String?) = try {
    if (raw == null) JSONObject() else JSONObject(raw)
} catch (_: JSONException) { JSONObject() }

private fun readApis(raw: String?): List<DanmakuApi> {
    val array = try { JSONArray(raw ?: "[]") } catch (_: JSONException) { return emptyList() }
    return buildList {
        repeat(array.length()) { index ->
            array.optJSONObject(index)?.let { add(DanmakuApi(it.getString("id"), it.getString("name"), it.getString("url"))) }
        }
    }
}

private fun readStyle(raw: String?): DanmakuStyle {
    val defaults = DanmakuStyle()
    val data = jsonObject(raw)
    return DanmakuStyle(data.optBoolean("enabled", defaults.enabled), data.optBoolean("scroll", defaults.scroll),
        data.optBoolean("top", defaults.top), data.optBoolean("bottom", defaults.bottom),
        data.optInt("offset", defaults.offsetSeconds), data.optInt("font", defaults.fontSize),
        data.optInt("outline", defaults.outlineTenths), data.optInt("speed", defaults.speedPercent),
        data.optInt("opacity", defaults.opacityPercent), data.optInt("area", defaults.areaPercent),
        data.optInt("density", defaults.densityPercent))
}

package com.mccray.heyingtv

import android.content.Context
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

internal class DanmakuSettings(context: Context) {
    private val prefs = context.getSharedPreferences("danmaku", Context.MODE_PRIVATE)
    private val bindings = jsonObject(prefs.getString("bindings", null))
    val client = LogVarClient()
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
        bindings.remove(key)
        if (bindings.length() >= 500) bindings.keys().let { if (it.hasNext()) { it.next(); it.remove() } }
        bindings.put(key, JSONObject().put("api", value.apiId).put("keyword", value.keyword)
            .put("title", value.title).put("source", value.source).put("episode", value.episode))
        prefs.edit().putString("bindings", bindings.toString()).apply()
    }

    private fun removeBindings(id: String) {
        val keys = bindings.keys()
        while (keys.hasNext()) if (binding(keys.next())?.apiId == id) keys.remove()
    }

    private fun saveApis() {
        val data = JSONArray()
        apis.forEach { data.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        prefs.edit().putString("apis", data.toString()).putString("default", defaultId)
            .putString("bindings", bindings.toString()).apply()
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

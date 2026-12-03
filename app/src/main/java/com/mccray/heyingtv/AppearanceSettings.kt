package com.mccray.heyingtv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class AppThemePreset(val key: String) {
    CinemaAmber("cinema_amber"),
    MidnightAzure("midnight_azure"),
    SilverMonolith("silver_monolith"),
    MossOlive("moss_olive"),
    VelvetMerlot("velvet_merlot"),
    JadeObsidian("jade_obsidian"),
    NebulaViolet("nebula_violet");

    companion object {
        val Default = CinemaAmber
        fun fromKey(key: String?): AppThemePreset = entries.firstOrNull { it.key == key } ?: Default
    }
}

internal class AppearanceSettings(context: Context) {
    private val prefs = context.getSharedPreferences("appearance_settings", Context.MODE_PRIVATE)
    var theme by mutableStateOf(AppThemePreset.fromKey(prefs.getString("theme_preset", null)))
        private set

    fun selectTheme(preset: AppThemePreset) {
        if (theme == preset) return
        theme = preset
        prefs.edit().putString("theme_preset", preset.key).apply()
    }
}

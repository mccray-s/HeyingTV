package com.mccray.heyingtv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class AppThemePreset(val key: String) {
    MidnightAzure("midnight_azure"),
    JadeObsidian("jade_obsidian"),
    CinemaAmber("cinema_amber"),
    NebulaViolet("nebula_violet");

    companion object {
        val Default = MidnightAzure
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

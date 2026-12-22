package com.oldchat.material.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class UiSettings(
    /** 0 跟随系统 / 1 浅色 / 2 深色 */
    val themeMode: Int = 0,
    val dynamicColor: Boolean = true,
    val reduceMotion: Boolean = false,
    val seenAnnouncementId: String = "",
    val seenUpdateCode: Int = 0,
)

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("ocnext_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<UiSettings> = _state

    private fun load() = UiSettings(
        themeMode = prefs.getInt("theme_mode", 0),
        dynamicColor = prefs.getBoolean("dynamic_color", true),
        reduceMotion = prefs.getBoolean("reduce_motion", false),
        seenAnnouncementId = prefs.getString("seen_announcement", "").orEmpty(),
        seenUpdateCode = prefs.getInt("seen_update", 0),
    )

    private fun update(transform: (UiSettings) -> UiSettings) {
        val next = transform(_state.value)
        _state.value = next
        prefs.edit()
            .putInt("theme_mode", next.themeMode)
            .putBoolean("dynamic_color", next.dynamicColor)
            .putBoolean("reduce_motion", next.reduceMotion)
            .putString("seen_announcement", next.seenAnnouncementId)
            .putInt("seen_update", next.seenUpdateCode)
            .apply()
    }

    fun setThemeMode(mode: Int) = update { it.copy(themeMode = mode.coerceIn(0, 2)) }
    fun setDynamicColor(enabled: Boolean) = update { it.copy(dynamicColor = enabled) }
    fun setReduceMotion(enabled: Boolean) = update { it.copy(reduceMotion = enabled) }
    fun markAnnouncementSeen(id: String) = update { it.copy(seenAnnouncementId = id) }
    fun markUpdateSeen(code: Int) = update { it.copy(seenUpdateCode = code) }
}
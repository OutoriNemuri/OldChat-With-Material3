package com.oldchat.material.core.network

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.UUID

/**
 * 稳定的设备标识（§3.4 登录字段 device_id / device_name）。
 *
 * device_id：优先 ANDROID_ID（卸载重装/恢复出厂后可能变化，但对「设备封禁」足够稳定），
 * 取不到时落一个持久化的随机 UUID，避免每次登录都被服务端当成新设备。
 */
object DeviceInfo {

    private const val PREFS = "device"
    private const val KEY_DEVICE_ID = "device_id"

    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_ID, null)?.let { return it }

        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()

        val id = if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            "a-" + androidId
        } else {
            "u-" + UUID.randomUUID().toString().replace("-", "")
        }
        prefs.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    /** 例如 "Xiaomi 23127PN0CC (Android 15)"。 */
    fun deviceName(): String {
        val model = listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { it.isNotBlank() && it != "unknown" }
            .joinToString(" ")
            .ifBlank { "Android" }
        return "$model (Android ${Build.VERSION.RELEASE})"
    }
}

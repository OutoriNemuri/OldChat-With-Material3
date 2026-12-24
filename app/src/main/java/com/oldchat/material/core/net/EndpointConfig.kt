package com.oldchat.material.core.net

import android.content.Context
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.BOOTSTRAP_URL
import com.oldchat.material.core.DEFAULT_BASE_URL
import com.oldchat.material.core.model.BootstrapInfo
import com.oldchat.material.core.model.ServerKeyDto
import kotlinx.serialization.encodeToString

/**
 * v3 接入点配置：bootstrap.json 下发的 base_url / server_keys 持久化。
 * 首次启动在拉取 bootstrap 之前使用官方默认 base http://39.106.204.155。
 */
class EndpointConfig(context: Context? = null) {
    private val prefs = context?.getSharedPreferences("oc_v3_endpoint", Context.MODE_PRIVATE)

    @Volatile
    var bootstrapUrl: String = BOOTSTRAP_URL
        private set

    @Volatile
    var baseUrl: String = prefs?.getString(KEY_BASE, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_BASE_URL
        private set

    @Volatile
    private var keys: List<ServerKeyDto> = loadKeys()

    private fun loadKeys(): List<ServerKeyDto> {
        val raw = prefs?.getString(KEY_KEYS, null) ?: return emptyList()
        return runCatching { AppJson.decodeFromString<List<ServerKeyDto>>(raw) }.getOrDefault(emptyList())
    }

    fun update(info: BootstrapInfo) {
        info.baseUrl.trim().trimEnd('/').takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let(::setBaseUrl)
        info.serverKeys?.takeIf { it.isNotEmpty() }?.let(::setKeys)
    }

    fun setBaseUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.isBlank() || clean == baseUrl) return
        baseUrl = clean
        prefs?.edit()?.putString(KEY_BASE, clean)?.apply()
    }

    fun setKeys(list: List<ServerKeyDto>) {
        if (list.isEmpty()) return
        keys = list
        prefs?.edit()?.putString(KEY_KEYS, AppJson.encodeToString(list))?.apply()
    }

    fun serverKeys(): List<ServerKeyDto> = keys

    /** active 优先；无 active 时取最后一把（与官方客户端一致） */
    fun activeKeys(): List<ServerKeyDto> {
        val all = keys.filter { it.publicHex.length == 64 }
        if (all.isEmpty()) return emptyList()
        return all.sortedWith(compareByDescending<ServerKeyDto> { it.active }.thenByDescending { it.keyId })
    }

    companion object {
        private const val KEY_BASE = "base_url"
        private const val KEY_KEYS = "server_keys"
    }
}

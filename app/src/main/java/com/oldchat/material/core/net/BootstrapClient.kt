package com.oldchat.material.core.net

import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.BOOTSTRAP_URL
import com.oldchat.material.core.model.BootstrapInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 官方引导接口（明文 HTTP GET http://oc.mcl0.cn/bootstrap.json）：
 * 下发 base_url、server_keys、公告与版本更新信息；失败静默，不阻塞启动。
 */
class BootstrapClient(
    private val http: HttpEngine,
    private val endpoints: EndpointConfig? = null,
) {
    suspend fun fetch(): BootstrapInfo? = withContext(Dispatchers.IO) {
        try {
            val raw = http.get(BOOTSTRAP_URL, 10_000L)
            if (raw.status == 200) {
                val info = AppJson.decodeFromString(BootstrapInfo.serializer(), raw.body)
                endpoints?.update(info)
                Log.i(TAG, "bootstrap ok base=${endpoints?.baseUrl ?: info.baseUrl} keys=${info.serverKeys?.size ?: 0}")
                info
            } else {
                Log.w(TAG, "bootstrap HTTP ${raw.status}")
                null
            }
        } catch (e: Exception) {
            Log.d(TAG, "bootstrap fetch failed: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val TAG = "OcBootstrap"
    }
}

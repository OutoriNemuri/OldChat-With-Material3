package com.oldchat.material.core.net

import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.BOOTSTRAP_PATH
import com.oldchat.material.core.GATEWAY_BASE
import com.oldchat.material.core.model.BootstrapInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 启动时拉取 /bootstrap.json：公告、新版本、备份网关（失败静默，不阻塞启动） */
class BootstrapClient(private val http: HttpEngine) {
    suspend fun fetch(): BootstrapInfo? = withContext(Dispatchers.IO) {
        try {
            val raw = http.get(GATEWAY_BASE + BOOTSTRAP_PATH, 10_000L)
            if (raw.status == 200) {
                AppJson.decodeFromString(BootstrapInfo.serializer(), raw.body)
            } else null
        } catch (e: Exception) {
            Log.d(TAG, "bootstrap fetch failed: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val TAG = "OcBootstrap"
    }
}
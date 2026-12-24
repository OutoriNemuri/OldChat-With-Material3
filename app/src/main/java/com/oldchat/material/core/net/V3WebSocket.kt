package com.oldchat.material.core.net

import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.V3_WS_PATH
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * 官方 v3 WebSocket 通道（逆向报告 §6）：
 * ws(s)://{baseHost}/v3/ws，全部帧为 Noise 二进制帧；hello → hello_ok，25s ping。
 * 一次 [runSession] 持续到连接关闭/失败；重连策略由 SyncEngine 外层控制。
 */
class V3WebSocket(
    private val transport: V3Transport,
    private val tokenProvider: () -> String,
) {
    private var client: OkHttpClient? = null

    suspend fun runSession(
        pts: Long,
        foreground: Boolean,
        onJson: (JsonObject) -> Unit,
        onUnauthorized: () -> Unit = {},
    ): String {
        val token = tokenProvider()
        if (token.isBlank()) return "no_token"
        val base = transport.currentHost().trimEnd('/')
        val wsUrl = base.replaceFirst("http://", "ws://").replaceFirst("https://", "wss://") + V3_WS_PATH
        val http = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
        client = http
        val closed = CompletableDeferred<String>()
        val helloOk = CompletableDeferred<JsonObject>()
        val localScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var heartbeat: Job? = null
        val lastFrameAt = java.util.concurrent.atomic.AtomicLong(0L)

        val socket = http.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    localScope.launch {
                        try {
                            val hello = buildJsonObject {
                                put("type", "hello")
                                put("token", token)
                                put("pts", pts)
                                put("foreground", foreground)
                            }.toString()
                            webSocket.send(transport.encryptWsFrame(hello).toByteString())
                        } catch (e: Exception) {
                            closed.complete("hello_send_fail:${e.javaClass.simpleName}")
                            runCatching { webSocket.close(1000, "hello fail") }
                            return@launch
                        }
                        val ok = withTimeoutOrNull(12_000L) { helloOk.await() }
                        if (ok == null) {
                            Log.w(TAG, "ws hello timeout")
                            closed.complete("hello_timeout")
                            runCatching { webSocket.close(1000, "hello timeout") }
                            return@launch
                        }
                        Log.i(TAG, "ws hello_ok")
                        lastFrameAt.set(System.currentTimeMillis())
                        heartbeat = localScope.launch {
                            while (isActive) {
                                delay(25_000L)
                                if (System.currentTimeMillis() - lastFrameAt.get() > 75_000L) {
                                    Log.w(TAG, "ws heartbeat timeout")
                                    closed.complete("heartbeat_timeout")
                                    runCatching { webSocket.close(1000, "timeout") }
                                    return@launch
                                }
                                runCatching {
                                    webSocket.send(transport.encryptWsFrame("""{"type":"ping"}""").toByteString())
                                }
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    lastFrameAt.set(System.currentTimeMillis())
                    val text = try {
                        transport.decryptWsFrame(bytes.toByteArray())
                    } catch (e: Exception) {
                        Log.w(TAG, "ws decrypt failed: ${e.javaClass.simpleName}")
                        closed.complete("decrypt_fail")
                        transport.resetSession()
                        runCatching { webSocket.close(1001, "decrypt") }
                        return
                    }
                    val obj = runCatching { AppJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                        "hello_ok" -> {
                            helloOk.complete(obj)
                            runCatching { onJson(obj) }
                        }
                        "error" -> {
                            val err = obj["err"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            Log.w(TAG, "ws error: $err")
                            if (err == "UNAUTHORIZED") onUnauthorized()
                            closed.complete("error:$err")
                            runCatching { webSocket.close(1000, "error") }
                        }
                        null -> Unit
                        else -> runCatching { onJson(obj) }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    runCatching { webSocket.close(1000, null) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.complete("closed:$code")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "ws failure: ${t.javaClass.simpleName} http=${response?.code}")
                    closed.complete("failure:${t.javaClass.simpleName}")
                }
            },
        )
        val reason = closed.await()
        heartbeat?.cancel()
        localScope.cancel()
        runCatching { socket.cancel() }
        client = null
        return reason
    }

    fun close() {
        runCatching { client?.dispatcher?.cancelAll() }
    }

    companion object {
        private const val TAG = "OcWs"
    }
}

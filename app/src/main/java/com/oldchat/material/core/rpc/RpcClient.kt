package com.oldchat.material.core.rpc

import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.GATEWAY_BASE
import com.oldchat.material.core.MAX_BATCH_CALLS
import com.oldchat.material.core.RPC_PATH
import com.oldchat.material.core.net.HttpEngine
import com.oldchat.material.core.net.RawResponse
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException

data class RpcCall(
    val id: Int,
    val method: String,
    val params: JsonObject = EMPTY_PARAMS,
) {
    companion object {
        val EMPTY_PARAMS: JsonObject = JsonObject(emptyMap())
    }
}

/**
 * 旧聊 Next 开放网关客户端（02-RPC-PROTOCOL）。
 *
 * 唯一负责：信封构造、批量切分（≤16）、id 对账、HTTP 状态码 → OcError 翻译、
 * 令牌桶限流、FloodWait 全局暂停、日志脱敏。不缓存业务数据、不写 Room。
 */
class RpcClient(
    private val http: HttpEngine,
    private val tokenProvider: () -> String,
    val bucket: TokenBucket = TokenBucket(),
    val backoff: Backoff = Backoff(),
    private val baseUrlProvider: () -> String = { GATEWAY_BASE },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    /** 会话失效回调（由 AppContainer 注入：清 token、停同步、回登录页） */
    var onUnauthorized: () -> Unit = {}

    /** 可观测计数器（开发者信息用，内存即可） */
    @Volatile var totalRequests: Int = 0; private set
    @Volatile var floodWaitCount: Int = 0; private set
    @Volatile var lastError: String? = null; private set

    suspend fun callRaw(
        method: String,
        params: JsonObject = RpcCall.EMPTY_PARAMS,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): RpcOutcome<JsonObject> = executeBatch(listOf(RpcCall(1, method, params)), timeoutMs).first()

    suspend fun <T> call(
        method: String,
        params: JsonObject = RpcCall.EMPTY_PARAMS,
        deserializer: DeserializationStrategy<T>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): RpcOutcome<T> = when (val raw = callRaw(method, params, timeoutMs)) {
        is RpcOutcome.Ok -> try {
            RpcOutcome.Ok(AppJson.decodeFromJsonElement(deserializer, raw.value))
        } catch (e: Exception) {
            Log.w(TAG, "decode $method failed: ${e.javaClass.simpleName}")
            RpcOutcome.Err(OcError.Transport("响应解析失败"))
        }
        is RpcOutcome.Err -> raw
    }

    /** 批量调用：自动按 16 条切分；返回顺序与入参一致 */
    suspend fun batch(
        calls: List<RpcCall>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<RpcOutcome<JsonObject>> {
        if (calls.isEmpty()) return emptyList()
        return calls.chunked(MAX_BATCH_CALLS).flatMap { executeBatch(it, timeoutMs) }
    }

    private suspend fun executeBatch(calls: List<RpcCall>, timeoutMs: Long): List<RpcOutcome<JsonObject>> {
        backoff.awaitPause()
        bucket.acquire()
        val token = tokenProvider()
        val payload = buildJsonObject {
            if (token.isNotBlank()) put("token", token)
            putJsonArray("calls") {
                calls.forEach { c ->
                    addJsonObject {
                        put("id", c.id)
                        put("m", c.method)
                        put("p", c.params)
                    }
                }
            }
        }.toString()
        totalRequests += 1
        val started = nowMs()
        val raw: RawResponse = try {
            http.postJson(baseUrlProvider() + RPC_PATH, payload, timeoutMs)
        } catch (e: IOException) {
            lastError = "IO:${e.javaClass.simpleName}"
            Log.w(TAG, "rpc transport error (${calls.size} calls): ${e.javaClass.simpleName}")
            return calls.map { RpcOutcome.Err(OcError.Transport(e.message)) }
        } catch (e: Exception) {
            lastError = "EX:${e.javaClass.simpleName}"
            return calls.map { RpcOutcome.Err(OcError.Transport(e.message)) }
        }
        val ms = nowMs() - started
        // 结构化日志：method / status / ms / bytes，不含 token 与 body
        Log.d(TAG, "rpc ${calls.joinToString(",") { it.method }} status=${raw.status} ms=$ms bytes=${raw.body.length}")
        return parse(calls, raw)
    }

    internal fun parse(calls: List<RpcCall>, raw: RawResponse): List<RpcOutcome<JsonObject>> {
        return when {
            raw.status == 200 -> parse200(calls, raw)
            raw.status == 429 -> parse429(calls, raw)
            raw.status == 400 || raw.status == 401 || raw.status == 403 || raw.status == 405 ||
                raw.status == 413 || raw.status == 502 -> parseGatewayError(calls, raw)
            else -> calls.map { RpcOutcome.Err(OcError.Transport("HTTP ${raw.status}")) }
        }
    }

    private fun parse200(calls: List<RpcCall>, raw: RawResponse): List<RpcOutcome<JsonObject>> {
        val root = runCatching { AppJson.parseToJsonElement(raw.body) as? JsonObject }.getOrNull()
            ?: return calls.map { RpcOutcome.Err(OcError.Transport("空响应或非 JSON")) }
        val results = root["results"] as? JsonArray
        if (results == null) {
            val err = root["err"]?.jsonPrimitive?.contentOrNull
            if (err != null) return calls.map { RpcOutcome.Err(gatewayError(err, root["msg"]?.jsonPrimitive?.contentOrNull, 200)) }
            return calls.map { RpcOutcome.Err(OcError.Transport("协议异常：缺少 results")) }
        }
        val byId = HashMap<Int, JsonObject>()
        for (el in results) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.jsonPrimitive?.intOrNull ?: continue
            byId[id] = obj
        }
        return calls.map { call ->
            val obj = byId[call.id]
            if (obj == null) {
                RpcOutcome.Err(OcError.Transport("协议异常：结果缺失（id=${call.id}）"))
            } else {
                val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull ?: false
                if (ok) {
                    val r = obj["r"] as? JsonObject ?: RpcCall.EMPTY_PARAMS
                    RpcOutcome.Ok(r)
                } else {
                    val err = obj["err"]?.jsonPrimitive?.contentOrNull ?: "UNKNOWN"
                    val msg = obj["msg"]?.jsonPrimitive?.contentOrNull
                    lastError = err
                    RpcOutcome.Err(gatewayError(err, msg, 200))
                }
            }
        }
    }

    private fun gatewayError(err: String, msg: String?, status: Int): OcError = when (err) {
        "UNAUTHORIZED" -> {
            onUnauthorized()
            OcError.Unauthorized
        }
        else -> if (status == 200) OcError.Method(err, msg) else OcError.Gateway(err, msg, status)
    }

    private fun parseGatewayError(calls: List<RpcCall>, raw: RawResponse): List<RpcOutcome<JsonObject>> {
        val root = runCatching { AppJson.parseToJsonElement(raw.body) as? JsonObject }.getOrNull()
        val first = (root?.get("results") as? JsonArray)?.firstOrNull() as? JsonObject
        val err = first?.get("err")?.jsonPrimitive?.contentOrNull
            ?: root?.get("err")?.jsonPrimitive?.contentOrNull
            ?: if (raw.status == 401) "UNAUTHORIZED" else "HTTP_${raw.status}"
        val msg = first?.get("msg")?.jsonPrimitive?.contentOrNull
            ?: root?.get("msg")?.jsonPrimitive?.contentOrNull
        lastError = err
        val error = gatewayError(err, msg, raw.status)
        return calls.map { RpcOutcome.Err(error) }
    }

    private fun parse429(calls: List<RpcCall>, raw: RawResponse): List<RpcOutcome<JsonObject>> {
        floodWaitCount += 1
        val text = raw.body.trim()
        var code = "RATE_LIMITED"
        var seconds: Int? = null
        if (text.startsWith("FLOOD_WAIT_")) {
            code = "FLOOD_WAIT"
            seconds = text.removePrefix("FLOOD_WAIT_").toIntOrNull()
        } else {
            val root = runCatching { AppJson.parseToJsonElement(raw.body) as? JsonObject }.getOrNull()
            code = root?.get("err")?.jsonPrimitive?.contentOrNull ?: code
        }
        if (seconds == null) seconds = raw.retryAfterSec?.toInt()
        if (seconds == null) seconds = if (code == "CACHE_REUSE_REQUIRED") 30 else 30
        val wait = seconds.coerceIn(1, 300)
        backoff.pause(wait)
        lastError = code
        val cleanError = OcError.FloodWait(wait, code)
        return calls.map { RpcOutcome.Err(cleanError) }
    }

    companion object {
        fun empty(): JsonObject = JsonObject(emptyMap())
        private const val TAG = "OcRpc"
        const val DEFAULT_TIMEOUT_MS = 15_000L
        const val POLL_TIMEOUT_MS = 35_000L      // 覆盖 25s 挂起 + 网络余量
        const val UPLOAD_TIMEOUT_MS = 60_000L
    }
}
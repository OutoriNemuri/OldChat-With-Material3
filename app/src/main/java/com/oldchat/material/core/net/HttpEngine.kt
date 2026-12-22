package com.oldchat.material.core.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class RawResponse(
    val status: Int,
    val contentType: String?,
    val retryAfterSec: Long?,
    val body: String,
)

interface HttpEngine {
    /** 只传 Content-Type: application/json —— 禁止 Authorization / X-* 自定义头（网关 CORS 约束） */
    @Throws(IOException::class)
    suspend fun postJson(url: String, body: String, timeoutMs: Long = 15_000L): RawResponse

    @Throws(IOException::class)
    suspend fun get(url: String, timeoutMs: Long = 15_000L): RawResponse
}

class OkHttpEngine(
    private val baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
) : HttpEngine {

    private val clients = HashMap<Long, OkHttpClient>()

    private fun clientFor(timeoutMs: Long): OkHttpClient = synchronized(clients) {
        clients.getOrPut(timeoutMs) {
            baseClient.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        }
    }

    override suspend fun postJson(url: String, body: String, timeoutMs: Long): RawResponse {
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return clientFor(timeoutMs).newCall(request).execute().use { resp ->
            RawResponse(
                status = resp.code,
                contentType = resp.header("Content-Type"),
                retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull(),
                body = resp.body?.string().orEmpty(),
            )
        }
    }

    override suspend fun get(url: String, timeoutMs: Long): RawResponse {
        val request = Request.Builder().url(url).get().build()
        return clientFor(timeoutMs).newCall(request).execute().use { resp ->
            RawResponse(
                status = resp.code,
                contentType = resp.header("Content-Type"),
                retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull(),
                body = resp.body?.string().orEmpty(),
            )
        }
    }

    /** 下载二进制（媒体） */
    @Throws(IOException::class)
    fun getBytes(url: String, timeoutMs: Long = 60_000L): ByteArray {
        val request = Request.Builder().url(url).get().build()
        return clientFor(timeoutMs).newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            resp.body?.bytes() ?: throw IOException("empty body")
        }
    }
}
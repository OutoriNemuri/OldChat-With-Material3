package com.oldchat.material.core.net

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

data class RawResponse(
    val status: Int,
    val contentType: String?,
    val retryAfterSec: Long?,
    val body: String,
)

data class RawBytesResponse(
    val status: Int,
    val contentType: String?,
    val retryAfterSec: Long?,
    val bytes: ByteArray,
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
            baseClient.newBuilder().apply {
                if (timeoutMs > 0) callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            }.build()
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

    /** v3 Noise 帧传输：原始二进制 POST */
    @Throws(IOException::class)
    suspend fun postBytes(
        url: String,
        body: ByteArray,
        contentType: String = "application/octet-stream",
        timeoutMs: Long = 30_000L,
    ): RawBytesResponse {
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(contentType.toMediaTypeOrNull()))
            .build()
        return clientFor(timeoutMs).newCall(request).execute().use { resp ->
            RawBytesResponse(
                status = resp.code,
                contentType = resp.header("Content-Type"),
                retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull(),
                bytes = resp.body?.bytes() ?: ByteArray(0),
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

    /**
     * 直传文件（media.uploadInit 返回的 put_url + put_headers）。
     * 过滤 OkHttp 禁止手动设置的 Content-Length/Host/Connection，Content-Type 以 put_headers 为准。
     */
    @Throws(IOException::class)
    suspend fun uploadFile(
        url: String,
        method: String,
        file: File,
        mime: String,
        headers: Map<String, String>,
        timeoutMs: Long = 120_000L,
    ): RawResponse {
        val lower = headers.entries.associate { it.key.lowercase() to it.value }
        val contentType = lower["content-type"]?.takeIf { it.isNotBlank() } ?: mime.ifBlank { "application/octet-stream" }
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) ->
            if (k.lowercase() !in RESTRICTED_HEADERS) builder.header(k, v)
        }
        val body = file.asRequestBody(contentType.toMediaTypeOrNull())
        builder.method(method.uppercase(), body)
        return clientFor(timeoutMs).newCall(builder.build()).execute().use { resp ->
            RawResponse(
                status = resp.code,
                contentType = resp.header("Content-Type"),
                retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull(),
                body = resp.body?.string().orEmpty(),
            )
        }
    }

    companion object {
        private val RESTRICTED_HEADERS = setOf("content-length", "host", "connection", "transfer-encoding")
    }
}

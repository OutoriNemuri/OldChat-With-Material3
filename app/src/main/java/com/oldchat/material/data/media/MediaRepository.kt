package com.oldchat.material.data.media

import android.content.Context
import android.util.Base64
import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.MAX_BATCH_CALLS
import com.oldchat.material.core.model.MediaCheckResult
import com.oldchat.material.core.model.MediaUrlItem
import com.oldchat.material.core.model.MediaUrlsResult
import com.oldchat.material.core.model.UploadChunkResult
import com.oldchat.material.core.model.UploadCompleteResult
import com.oldchat.material.core.model.UploadInitResult
import com.oldchat.material.core.net.OkHttpEngine
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.MediaDao
import com.oldchat.material.data.db.MediaEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 媒体管线（05-MEDIA-PIPELINE）：
 * - 本地永久缓存：files/media/<media_id>_<used_kind>，命中绝不会再调 media.getUrls
 * - 短期 URL 缓存 + (media_id, kind) 60 秒内最多 2 次记账 + 负缓存
 * - in-flight 去重；上传：sha256 → media.check → uploadInit → 512KiB 分片 → uploadComplete
 */
class MediaRepository(
    context: Context,
    private val mediaDao: MediaDao,
    private val rpc: RpcClient,
    private val http: OkHttpEngine,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val rootDir: File = File(context.filesDir, "media").apply { mkdirs() }
    private val urlCache = ConcurrentHashMap<String, MediaUrlItem>()
    private val lastUrlRequestAt = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap<String, Deferred<File?>>()

    fun localFile(mediaId: Long, kind: String): File? {
        if (mediaId <= 0) return null
        val exact = File(rootDir, "${mediaId}_$kind")
        if (exact.exists() && exact.length() > 0) return exact
        if (kind == "thumb") {
            val orig = File(rootDir, "${mediaId}_orig")
            if (orig.exists() && orig.length() > 0) return orig
        }
        return null
    }

    /** 进入会话时预取：批量合并，最多 20 项/批 */
    suspend fun prefetch(refs: List<MediaRef>) {
        val need = refs.distinct().filter { localFile(it.mediaId, it.kind.wire) == null }.take(20)
        if (need.isEmpty()) return
        for (ref in need) {
            runCatching { load(ref.mediaId, ref.chatId, ref.kind.wire) }
        }
    }

    suspend fun load(mediaId: Long, chatId: Long, kind: String = "thumb"): File? {
        if (mediaId <= 0) return null
        localFile(mediaId, kind)?.let { return it }
        val key = "$mediaId:$kind"
        inFlight[key]?.let { return runCatching { it.await() }.getOrNull() }
        val deferred = scope.async(Dispatchers.IO) {
            try {
                fetch(mediaId, chatId, kind)
            } catch (e: Exception) {
                Log.w(TAG, "media fetch failed $key: ${e.javaClass.simpleName}")
                null
            }
        }
        inFlight[key] = deferred
        return try {
            deferred.await()
        } finally {
            inFlight.remove(key, deferred)
        }
    }

    private suspend fun fetch(mediaId: Long, chatId: Long, kind: String): File? {
        val now = nowMs()
        val neg = mediaDao.get("$mediaId:$kind")
        if (neg != null && neg.state == 2 && neg.expiresAt > now) return null
        val item = getUrl(mediaId, chatId, kind) ?: return null
        val usedKind = item.usedKind.ifBlank { kind }
        val target = File(rootDir, "${mediaId}_$usedKind")
        if (target.exists() && target.length() > 0) return target
        val bytes = try {
            http.getBytes(item.url)
        } catch (e: Exception) {
            if (item.fallbackUrl.isNotBlank()) http.getBytes(item.fallbackUrl) else throw e
        }
        val tmp = File(rootDir, "${mediaId}_${usedKind}.part")
        tmp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        mediaDao.upsert(
            MediaEntity(
                cacheKey = "$mediaId:$usedKind",
                mediaId = mediaId,
                kind = kind,
                usedKind = usedKind,
                localPath = target.absolutePath,
                state = 1,
                expiresAt = item.expiresAt,
                lastAccessMs = now,
            ),
        )
        return target
    }

    private suspend fun getUrl(mediaId: Long, chatId: Long, kind: String): MediaUrlItem? {
        val key = "$mediaId:$kind"
        val now = nowMs()
        val cached = urlCache[key]
        if (cached != null && cached.expiresAt > now + 5 * 60_000) return cached
        // 同键 60 秒内最多 2 次：若刚请求过且仍有缓存，直接复用缓存
        val last = lastUrlRequestAt[key]
        if (cached != null && last != null && now - last < 60_000) return cached
        val params = buildJsonObject {
            put("chat_id", chatId)
            putJsonArray("items") {
                addJsonObject {
                    put("media_id", mediaId)
                    put("kind", kind)
                }
            }
        }
        lastUrlRequestAt[key] = now
        val res = rpc.call("media.getUrls", params, MediaUrlsResult.serializer())
        if (res is RpcOutcome.Ok) {
            val item = res.value.urls?.firstOrNull()
            if (item != null) {
                if (item.err.isNotBlank()) {
                    val permanent = item.err in setOf("FILE_EXPIRED", "MEDIA_NOT_FOUND", "PERMISSION_DENIED")
                    mediaDao.upsert(
                        MediaEntity(
                            cacheKey = key,
                            mediaId = mediaId,
                            kind = kind,
                            usedKind = kind,
                            localPath = null,
                            state = 2,
                            expiresAt = now + if (permanent) 100L * 24 * 3600 * 1000 else 60_000,
                            lastAccessMs = now,
                        ),
                    )
                    return null
                }
                urlCache[key] = item
                return item
            }
        }
        return null
    }

    // ---------------- 上传 ----------------

    suspend fun upload(
        file: File,
        mime: String,
        filename: String,
        width: Int = 0,
        height: Int = 0,
        duration: Long = 0,
    ): RpcOutcome<Long> = withContext(Dispatchers.IO) {
        if (file.length() > 50 * 1024 * 1024) {
            return@withContext RpcOutcome.Err(com.oldchat.material.core.rpc.OcError.Method("INVALID_FILE_SIZE"))
        }
        val sha256 = sha256Hex(file)
        val size = file.length()
        // 1. 秒传检查
        val checkParams = buildJsonObject {
            put("sha256", sha256)
            put("size", size)
        }
        val check = rpc.call("media.check", checkParams, MediaCheckResult.serializer())
        if (check is RpcOutcome.Ok && check.value.exists && check.value.mediaId > 0) {
            cacheUploaded(file, check.value.mediaId)
            return@withContext RpcOutcome.Ok(check.value.mediaId)
        }
        if (check is RpcOutcome.Err && check.error is com.oldchat.material.core.rpc.OcError.Unauthorized) return@withContext check
        // 2. 初始化
        val initParams = buildJsonObject {
            put("sha256", sha256)
            put("size", size)
            put("mime", mime)
            put("filename", filename)
            put("transport", "proxy")
            put("accept_put", true)
        }
        val init = rpc.call("media.uploadInit", initParams, UploadInitResult.serializer())
        val initValue = when (init) {
            is RpcOutcome.Ok -> init.value
            is RpcOutcome.Err -> return@withContext init
        }
        if (initValue.exists && initValue.mediaId > 0) {
            cacheUploaded(file, initValue.mediaId)
            return@withContext RpcOutcome.Ok(initValue.mediaId)
        }
        val uploadId = initValue.uploadId
        if (uploadId.isBlank()) return@withContext RpcOutcome.Err(com.oldchat.material.core.rpc.OcError.Transport("uploadInit 未返回 upload_id"))
        // 3. 分片：原始字节 ≤ 512 KiB/片，一片一请求（绝不并批）
        var offset = 0L
        val bytes = file.readBytes()
        while (offset < size) {
            val end = minOf(offset + com.oldchat.material.core.UPLOAD_CHUNK_BYTES, size).toInt()
            val chunk = bytes.copyOfRange(offset.toInt(), end)
            val b64 = Base64.encodeToString(chunk, Base64.NO_WRAP)
            val chunkParams = buildJsonObject {
                put("upload_id", uploadId)
                put("offset", offset)
                put("data_b64", b64)
            }
            val chunkRes = rpc.call("media.uploadChunk", chunkParams, UploadChunkResult.serializer(), RpcClient.UPLOAD_TIMEOUT_MS)
            val next = when (chunkRes) {
                is RpcOutcome.Ok -> chunkRes.value.nextOffset
                is RpcOutcome.Err -> return@withContext chunkRes
            }
            if (next <= offset) return@withContext RpcOutcome.Err(com.oldchat.material.core.rpc.OcError.Transport("分片上传未前进"))
            offset = next
        }
        // 4. 完成
        val completeParams = buildJsonObject {
            put("upload_id", uploadId)
            put("width", width)
            put("height", height)
            put("duration", duration)
        }
        return@withContext when (val done = rpc.call("media.uploadComplete", completeParams, UploadCompleteResult.serializer(), RpcClient.UPLOAD_TIMEOUT_MS)) {
            is RpcOutcome.Ok -> {
                val mediaId = done.value.mediaId
                if (mediaId > 0) cacheUploaded(file, mediaId)
                RpcOutcome.Ok(mediaId)
            }
            is RpcOutcome.Err -> done
        }
    }

    /** 上传成功后顺手写入本地缓存：不要刚传完又去服务器下载自己发的图 */
    private suspend fun cacheUploaded(file: File, mediaId: Long) {
        runCatching {
            val target = File(rootDir, "${mediaId}_orig")
            if (!target.exists()) file.copyTo(target, overwrite = true)
            mediaDao.upsert(
                MediaEntity(
                    cacheKey = "$mediaId:orig",
                    mediaId = mediaId,
                    kind = "orig",
                    usedKind = "orig",
                    localPath = target.absolutePath,
                    state = 1,
                    expiresAt = Long.MAX_VALUE,
                    lastAccessMs = nowMs(),
                ),
            )
        }
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "OcMedia"
    }
}
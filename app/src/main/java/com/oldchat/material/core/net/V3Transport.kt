package com.oldchat.material.core.net

import android.util.Log
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.V3_KEYS_PATH
import com.oldchat.material.core.V3_RPC_PATH
import com.oldchat.material.core.model.KeysResult
import com.oldchat.material.core.model.ServerKeyDto
import com.oldchat.material.core.noise.NoiseCrypto
import com.oldchat.material.core.rpc.RpcTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okio.ByteString.Companion.decodeBase64
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

/**
 * 旧聊 Next 官方客户端 v3 传输层（逆向报告 §4）：
 * - POST {baseHost}/v3/rpc，请求/响应均为 Noise_NK_25519_ChaChaPoly_SHA256 二进制帧
 * - 长连接 WS 复用同一会话密钥/计数器（见 V3WebSocket）
 * - SESSION_REQUIRED：先票据续期帧（type=3），失败再全量重新握手
 */
class V3Transport(
    private val http: OkHttpEngine,
    private val endpoints: EndpointConfig,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : RpcTransport {

    private class Session(
        val host: String,
        val keyId: Int,
        val sessionId: ByteArray,
        val ticket: ByteArray,
        val c2sKey: ByteArray,
        val s2cKey: ByteArray,
        val expiresAt: Long,
        @Volatile var sendCounter: Long,
    )

    private val sessionLock = Any()
    private val handshakeMutex = Mutex()
    @Volatile private var session: Session? = null
    @Volatile private var needsTicketResume = false
    private val reconnectCount = AtomicLong(0)

    override suspend fun execute(jsonPayload: String, timeoutMs: Long): RawResponse {
        ensureSession()
        var attempt = 0
        var resume = needsTicketResume
        var lastIo: IOException? = null
        while (attempt < 3) {
            attempt += 1
            val host = endpoints.baseUrl
            try {
                val frame = synchronized(sessionLock) {
                    val s = session ?: throw IOException("no v3 session")
                    buildDataFrame(s, jsonPayload.toByteArray(Charsets.UTF_8), resume)
                }
                val resp = http.postBytes(
                    url = host + V3_RPC_PATH,
                    body = frame,
                    contentType = "application/octet-stream",
                    timeoutMs = timeoutMs,
                )
                if (resp.status == 200) {
                    val plain = try {
                        synchronized(sessionLock) { decryptFrame(session ?: throw IOException("no session"), resp.bytes) }
                    } catch (e: Exception) {
                        Log.w(TAG, "decrypt failed: ${e.javaClass.simpleName}")
                        if (attempt < 3) {
                            resetSession()
                            ensureSession()
                            resume = false
                            continue
                        }
                        throw IOException("v3 decrypt failed")
                    }
                    Log.d(TAG, "v3 rpc ok bytes=${plain.size} attempt=$attempt")
                    return RawResponse(200, "application/json", null, String(plain, Charsets.UTF_8))
                }
                val text = String(resp.bytes, Charsets.UTF_8)
                if ((resp.status == 401 || resp.status == 403) &&
                    (text.contains("SESSION_REQUIRED") || text.contains("REPLAY_DETECTED"))
                ) {
                    if (attempt == 1) {
                        // 首次：票据续期帧重发
                        resume = true
                        continue
                    }
                    // 再次失败：清会话完整重新握手
                    resetSession()
                    ensureSession()
                    resume = false
                    continue
                }
                return RawResponse(resp.status, resp.contentType, resp.retryAfterSec, text)
            } catch (e: IOException) {
                lastIo = e
                Log.w(TAG, "v3 transport io error attempt=$attempt: ${e.javaClass.simpleName}")
                if (attempt == 1) {
                    resetSession()
                    ensureSession()
                    resume = false
                    continue
                }
                throw e
            }
        }
        throw lastIo ?: IOException("v3 rpc retry exhausted")
    }

    suspend fun ensureSession() {
        val host = endpoints.baseUrl
        val now = nowMs()
        val current = session
        if (current != null && current.host == host && now < current.expiresAt - 60_000L) return
        handshakeMutex.withLock {
            val fresh = session
            val t = nowMs()
            if (fresh != null && fresh.host == endpoints.baseUrl && t < fresh.expiresAt - 60_000L) return
            doHandshake(endpoints.baseUrl, forceRefreshKeys = false)
        }
    }

    private suspend fun doHandshake(host: String, forceRefreshKeys: Boolean) {
        var keys = endpoints.activeKeys()
        if (keys.isEmpty() || forceRefreshKeys) keys = fetchKeys(host)
        var lastError: Exception? = null
        for (key in keys) {
            try {
                val s = handshakeWithKey(host, key)
                synchronized(sessionLock) {
                    session = s
                    needsTicketResume = false
                }
                reconnectCount.incrementAndGet()
                Log.i(TAG, "v3 handshake ok key_id=${key.keyId} host=$host session=${s.sessionId.joinToString("") { "%02x".format(it) }.take(8)}")
                return
            } catch (e: Exception) {
                lastError = e
                e.printStackTrace()
                Log.w(TAG, "handshake key_id=${key.keyId} failed: ${e.javaClass.simpleName}")
            }
        }
        // 缓存的 key 可能已轮换：强制拉一次 /v3/keys 再试
        if (!forceRefreshKeys) {
            val refreshed = fetchKeys(host)
            for (key in refreshed) {
                if (keys.any { it.keyId == key.keyId && it.publicHex == key.publicHex }) continue
                try {
                    val s = handshakeWithKey(host, key)
                    synchronized(sessionLock) { session = s; needsTicketResume = false }
                    return
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }
        throw IOException("v3 handshake failed: ${lastError?.javaClass?.simpleName ?: "no key"}")
    }

    private suspend fun fetchKeys(host: String): List<ServerKeyDto> {
        try {
            val raw = http.get(host + V3_KEYS_PATH, 10_000L)
            if (raw.status == 200) {
                val parsed = AppJson.decodeFromString(KeysResult.serializer(), raw.body)
                parsed.keys?.takeIf { it.isNotEmpty() }?.let {
                    endpoints.setKeys(it)
                    Log.d(TAG, "fetched ${it.size} server keys")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetch /v3/keys failed: ${e.javaClass.simpleName}")
        }
        return endpoints.activeKeys()
    }

    private suspend fun handshakeWithKey(host: String, key: ServerKeyDto): Session {
        val sPub = NoiseCrypto.hexToBytes(key.publicHex)
        // Noise 初始：h = PROTOCOL（原始 ASCII 字节，不能再哈希一次）；ck = h
        var h = NoiseCrypto.PROTOCOL.toByteArray(Charsets.US_ASCII)
        var ck = h
        h = NoiseCrypto.sha256(h, NoiseCrypto.PROLOGUE)
        h = NoiseCrypto.sha256(h, sPub)
        val (ePriv, ePub) = NoiseCrypto.generateKeyPair()
        h = NoiseCrypto.sha256(h, ePub)
        val es = NoiseCrypto.x25519(ePriv, sPub)
        val (ck1, k1) = NoiseCrypto.hkdf2(ck, es)
        ck = ck1
        val ct1 = NoiseCrypto.aeadSeal(k1, NoiseCrypto.noiseNonce(0), NoiseCrypto.HANDSHAKE_PAYLOAD, h)
        h = NoiseCrypto.sha256(h, ct1)
        val msg1 = NoiseCrypto.encodeHeader(1, key.keyId, 0, ByteArray(16)) + ePub + ct1
        val resp = http.postBytes(host + V3_RPC_PATH, msg1, "application/octet-stream", 15_000L)
        if (resp.status != 200) throw IOException("handshake HTTP ${resp.status}")
        val bytes = resp.bytes
        if (bytes.size < 26 + 48) throw IOException("handshake resp too short ${bytes.size}")
        if (bytes[0].toInt() != 0x01 || NoiseCrypto.frameType(bytes) != 2) {
            throw IOException("handshake resp bad header")
        }
        val sid = bytes.copyOfRange(2, 18)
        val msg2 = bytes.copyOfRange(26, bytes.size)
        val sE = msg2.copyOfRange(0, 32)
        val ct2 = msg2.copyOfRange(32, msg2.size)
        h = NoiseCrypto.sha256(h, sE)
        val ee = NoiseCrypto.x25519(ePriv, sE)
        val (ck2, k2) = NoiseCrypto.hkdf2(ck, ee)
        ck = ck2
        val pt = NoiseCrypto.aeadOpen(k2, NoiseCrypto.noiseNonce(0), ct2, h)
        val info = runCatching { AppJson.parseToJsonElement(String(pt, Charsets.UTF_8)) as JsonObject }.getOrNull()
            ?: throw IOException("handshake payload not json")
        val ticketStr = info["ticket"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val ticket = if (ticketStr.isNotBlank()) {
            runCatching { ticketStr.decodeBase64()?.toByteArray() }.getOrNull() ?: ByteArray(0)
        } else ByteArray(0)
        val expiresAt = info["expires_at"]?.jsonPrimitive?.longOrNull
            ?: (nowMs() + 7L * 24 * 3600 * 1000)
        val (c2s, s2c) = NoiseCrypto.hkdf2(ck, ByteArray(0))
        val initialCounter = (((nowMs() * 1000L) and 0xFFFFFFFFFFFFL) shl 16)
        return Session(host, key.keyId, sid, ticket, c2s, s2c, expiresAt, initialCounter)
    }

    /** 调用方需持有 sessionLock */
    private fun buildDataFrame(s: Session, payload: ByteArray, resume: Boolean): ByteArray {
        s.sendCounter += 1
        val counter = s.sendCounter
        if (resume && s.ticket.isNotEmpty()) {
            val hdr = NoiseCrypto.encodeHeader(3, s.keyId, counter, s.sessionId)
            val len = s.ticket.size
            val lenBytes = byteArrayOf(((len ushr 8) and 0xFF).toByte(), (len and 0xFF).toByte())
            val aad = hdr + lenBytes + s.ticket
            val ct = NoiseCrypto.aeadSeal(s.c2sKey, NoiseCrypto.noiseNonce(counter), payload, aad)
            return aad + ct
        }
        val hdr = NoiseCrypto.encodeHeader(0, s.keyId, counter, s.sessionId)
        val ct = NoiseCrypto.aeadSeal(s.c2sKey, NoiseCrypto.noiseNonce(counter), payload, hdr)
        return hdr + ct
    }

    /** 调用方需持有 sessionLock */
    private fun decryptFrame(s: Session, frame: ByteArray): ByteArray {
        if (frame.size < 26 + 16) throw IOException("frame too short")
        if (frame[0].toInt() != 0x01) throw IOException("bad frame magic")
        val type = NoiseCrypto.frameType(frame)
        if (type != 0) throw IOException("unexpected frame type $type")
        val hdr = frame.copyOfRange(0, 26)
        val ct = frame.copyOfRange(26, frame.size)
        val counter = NoiseCrypto.readCounter(hdr)
        return NoiseCrypto.aeadOpen(s.s2cKey, NoiseCrypto.noiseNonce(counter), ct, hdr)
    }

    // ---------------- WebSocket 复用 ----------------

    suspend fun encryptWsFrame(text: String): ByteArray {
        ensureSession()
        return synchronized(sessionLock) {
            buildDataFrame(session ?: throw IOException("no session"), text.toByteArray(Charsets.UTF_8), resume = false)
        }
    }

    fun decryptWsFrame(frame: ByteArray): String {
        return synchronized(sessionLock) {
            String(decryptFrame(session ?: throw IOException("no session"), frame), Charsets.UTF_8)
        }
    }

    fun resetSession() {
        synchronized(sessionLock) {
            session = null
            needsTicketResume = false
        }
    }

    fun currentHost(): String = endpoints.baseUrl

    companion object {
        private const val TAG = "OcV3"
    }
}

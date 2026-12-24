package com.oldchat.material.core.noise

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Noise_NK_25519_ChaChaPoly_SHA256 原语（对齐 OldChat Next 1.1.11 逆向报告 §4）。
 * 纯 Kotlin/JVM + BouncyCastle lightweight API，不依赖 Android Keystore / JCE Provider。
 */
object NoiseCrypto {
    const val PROTOCOL = "Noise_NK_25519_ChaChaPoly_SHA256"
    val PROLOGUE = "ocnext-v3".toByteArray(Charsets.US_ASCII)
    val HANDSHAKE_PAYLOAD = """{"client":"ocnext-android"}""".toByteArray(Charsets.UTF_8)

    private val random = SecureRandom()

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach { md.update(it) }
        return md.digest()
    }

    /** Noise HKDF(ck, ikm) → (out1, out2)，与官方简化 2 输出 HKDF 一致 */
    fun hkdf2(ck: ByteArray, ikm: ByteArray): Pair<ByteArray, ByteArray> {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ck, "HmacSHA256"))
        val t1 = mac.doFinal(ikm)
        mac.init(SecretKeySpec(t1, "HmacSHA256"))
        val out1 = mac.doFinal(byteArrayOf(0x01))
        mac.init(SecretKeySpec(t1, "HmacSHA256"))
        val out2 = mac.doFinal(out1 + byteArrayOf(0x02))
        return out1 to out2
    }

    /** 12 字节 nonce = 4 零字节 + counter(8 字节小端) */
    fun noiseNonce(counter: Long): ByteArray {
        val out = ByteArray(12)
        for (i in 0 until 8) out[4 + i] = ((counter ushr (8 * i)) and 0xFF).toByte()
        return out
    }

    /** 26 字节帧头：[0]=0x01，[1]=(type&3)<<6|(keyId&63)，[2..18]=sid，[18..26]=counter 大端 */
    fun encodeHeader(type: Int, keyId: Int, counter: Long, sessionId: ByteArray): ByteArray {
        val out = ByteArray(26)
        out[0] = 0x01
        out[1] = (((type and 3) shl 6) or (keyId and 63)).toByte()
        val sid = if (sessionId.size == 16) sessionId else ByteArray(16)
        System.arraycopy(sid, 0, out, 2, 16)
        for (i in 0 until 8) out[18 + i] = ((counter ushr (56 - 8 * i)) and 0xFF).toByte()
        return out
    }

    fun readCounter(header: ByteArray, offset: Int = 18): Long {
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (header[offset + i].toLong() and 0xFF)
        return v
    }

    fun frameType(header: ByteArray): Int = ((header[1].toInt() and 0xFF) ushr 6) and 3

    fun frameKeyId(header: ByteArray): Int = header[1].toInt() and 63

    fun generateKeyPair(): Pair<ByteArray, ByteArray> {
        val priv = ByteArray(32)
        X25519.generatePrivateKey(random, priv)
        val pub = ByteArray(32)
        X25519.generatePublicKey(priv, 0, pub, 0)
        return priv to pub
    }

    fun x25519(privateKey: ByteArray, peerPublic: ByteArray): ByteArray {
        val out = ByteArray(32)
        val ok = X25519.calculateAgreement(privateKey, 0, peerPublic, 0, out, 0)
        if (!ok) throw IllegalArgumentException("X25519 agreement failed")
        return out
    }

    fun aeadSeal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, ParametersWithIV(KeyParameter(key), nonce))
        if (aad.isNotEmpty()) cipher.processAADBytes(aad, 0, aad.size)
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOf(len)
    }

    fun aeadOpen(key: ByteArray, nonce: ByteArray, ciphertextAndTag: ByteArray, aad: ByteArray): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(false, ParametersWithIV(KeyParameter(key), nonce))
        if (aad.isNotEmpty()) cipher.processAADBytes(aad, 0, aad.size)
        val out = ByteArray(cipher.getOutputSize(ciphertextAndTag.size))
        var len = cipher.processBytes(ciphertextAndTag, 0, ciphertextAndTag.size, out, 0)
        len += cipher.doFinal(out, len)
        return out.copyOf(len)
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "invalid hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}

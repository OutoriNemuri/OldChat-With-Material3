package com.oldchat.material.core.noise

import org.junit.Assert.assertEquals
import org.junit.Test

class NoiseCryptoTest {
    private fun hx(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun `handshake primitives match python reference vector`() {
        val sPub = NoiseCrypto.hexToBytes("e31a2df4e006db86b706753eb2713f971f504914e50a8b89733352700770a241")
        val priv = ByteArray(32) { it.toByte() }
        val ePub = ByteArray(32)
        org.bouncycastle.math.ec.rfc7748.X25519.generatePublicKey(priv, 0, ePub, 0)
        assertEquals("8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f", hx(ePub))
        var h = NoiseCrypto.PROTOCOL.toByteArray(Charsets.US_ASCII)
        var ck = h
        h = NoiseCrypto.sha256(h, NoiseCrypto.PROLOGUE)
        h = NoiseCrypto.sha256(h, sPub)
        h = NoiseCrypto.sha256(h, ePub)
        val es = NoiseCrypto.x25519(priv, sPub)
        val (ck1, key) = NoiseCrypto.hkdf2(ck, es)
        ck = ck1
        assertEquals("08f3b7d69a4c99189f5c6f8e6fcad1dd62e6227007240c2b8150571a22b0a117", hx(key))
        val ct = NoiseCrypto.aeadSeal(key, NoiseCrypto.noiseNonce(0), NoiseCrypto.HANDSHAKE_PAYLOAD, h)
        assertEquals("28b77e732a102934981e1eee6634efc7d6744131bd3a094756ca10b87500219fa5b0d0cb6c2333405674ed", hx(ct))
    }
}

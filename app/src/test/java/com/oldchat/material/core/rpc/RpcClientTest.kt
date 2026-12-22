package com.oldchat.material.core.rpc

import com.oldchat.material.core.net.HttpEngine
import com.oldchat.material.core.net.RawResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RpcClientTest {

    private class FakeHttp(var response: RawResponse?, val fail: Boolean = false) : HttpEngine {
        var lastBody: String? = null
        override suspend fun postJson(url: String, body: String, timeoutMs: Long): RawResponse {
            lastBody = body
            if (fail) throw IOException("boom")
            return response!!
        }

        override suspend fun get(url: String, timeoutMs: Long): RawResponse = error("unused")
    }

    private fun client(http: HttpEngine, token: String = "tok") = RpcClient(
        http = http,
        tokenProvider = { token },
        bucket = TokenBucket(ratePerSec = 1000.0, capacity = 1000.0),
    )

    @Test
    fun `200 ok and method error split correctly`() = runTest {
        val http = FakeHttp(
            RawResponse(
                200,
                "application/json",
                null,
                """{"results":[{"id":1,"ok":true,"r":{"pts":42}},{"id":2,"ok":false,"err":"NOT_FRIEND"}]}""",
            ),
        )
        val results = client(http).batch(
            listOf(RpcCall(1, "sync.getState"), RpcCall(2, "friends.list")),
        )
        assertEquals(42L, (results[0] as RpcOutcome.Ok).value["pts"].toString().toLong())
        val err = (results[1] as RpcOutcome.Err).error as OcError.Method
        assertEquals("NOT_FRIEND", err.err)
        assertTrue(http.lastBody!!.contains("tok"))
    }

    @Test
    fun `429 plain text flood wait pauses global backoff`() = runTest {
        val backoff = Backoff()
        val http = FakeHttp(RawResponse(429, "text/plain", null, "FLOOD_WAIT_7"))
        val rpc = RpcClient(http, { "" }, TokenBucket(1000.0, 1000.0), backoff)
        val res = rpc.callRaw("dialogs.get")
        val e = (res as RpcOutcome.Err).error as OcError.FloodWait
        assertEquals(7, e.seconds)
        assertTrue(backoff.pausedSecondsLeft() in 6..7)
    }

    @Test
    fun `403 gateway error is envelope level`() = runTest {
        val http = FakeHttp(RawResponse(403, "application/json", null, """{"err":"METHOD_NOT_ALLOWED","msg":"nope"}"""))
        val res = client(http).callRaw("checkin.do")
        val e = (res as RpcOutcome.Err).error as OcError.Gateway
        assertEquals("METHOD_NOT_ALLOWED", e.err)
        assertEquals(403, e.status)
    }

    @Test
    fun `401 status maps to gateway error`() = runTest {
        val http = FakeHttp(RawResponse(401, "application/json", null, """{"err":"UNAUTHORIZED"}"""))
        var called = false
        val rpc = client(http).also { it.onUnauthorized = { called = true } }
        val res = rpc.callRaw("users.me")
        assertTrue((res as RpcOutcome.Err).error is OcError.Unauthorized)
        assertTrue(called)
    }

    @Test
    fun `io failure maps to transport`() = runTest {
        val res = client(FakeHttp(null, fail = true)).callRaw("users.me")
        assertTrue((res as RpcOutcome.Err).error is OcError.Transport)
    }

    @Test
    fun `missing result id is protocol transport error`() = runTest {
        val http = FakeHttp(RawResponse(200, "application/json", null, """{"results":[]}"""))
        val res = client(http).callRaw("users.me")
        assertTrue((res as RpcOutcome.Err).error is OcError.Transport)
    }

    @Test
    fun `batch splits over 16 calls`() = runTest {
        var calls = 0
        val engine = object : HttpEngine {
            override suspend fun postJson(url: String, body: String, timeoutMs: Long): RawResponse {
                calls += 1
                val ids = Regex("\"id\":(\\d+)").findAll(body).map { it.groupValues[1] }.joinToString(",") { """{"id":$it,"ok":true,"r":{}}""" }
                return RawResponse(200, "application/json", null, """{"results":[$ids]}""")
            }

            override suspend fun get(url: String, timeoutMs: Long): RawResponse = error("unused")
        }
        val list = (1..33).map { RpcCall(it, "users.get") }
        val results = client(engine).batch(list)
        assertEquals(33, results.size)
        assertEquals(3, calls)
    }
}
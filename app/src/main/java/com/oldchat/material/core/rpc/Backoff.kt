package com.oldchat.material.core.rpc

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * 进程级令牌桶：服务端网关限制单 IP 6 req/s（突发 18）。
 * 超预算时排队而不是失败。
 */
class TokenBucket(
    private val ratePerSec: Double = 6.0,
    capacity: Double = 18.0,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val capacity = capacity.coerceAtLeast(1.0)
    private var tokens = this.capacity
    private var lastMs = nowMs()
    private val mutex = Mutex()

    private fun refill(now: Long) {
        val elapsed = (now - lastMs).coerceAtLeast(0)
        if (elapsed > 0) {
            tokens = (tokens + elapsed / 1000.0 * ratePerSec).coerceAtMost(capacity)
            lastMs = now
        }
    }

    suspend fun acquire() {
        while (true) {
            val wait = mutex.withLock {
                val now = nowMs()
                refill(now)
                if (tokens >= 1.0) {
                    tokens -= 1.0
                    0L
                } else {
                    ((1.0 - tokens) / ratePerSec * 1000.0).toLong().coerceAtLeast(16L)
                }
            }
            if (wait <= 0L) return
            delay(wait)
        }
    }
}

/**
 * 退避与全局暂停：
 * - FloodWait(n) → 全局暂停 n 秒（同步引擎一并暂停 poll）
 * - 网络/5xx → 2s → 4s → 8s → 30s（±20% 抖动），成功即重置
 */
class Backoff(private val nowMs: () -> Long = System::currentTimeMillis) {
    @Volatile
    private var pausedUntilMs: Long = 0L

    fun pause(seconds: Int) {
        val until = nowMs() + seconds.coerceAtLeast(1) * 1000L
        if (until > pausedUntilMs) pausedUntilMs = until
    }

    fun pausedSecondsLeft(): Int {
        val left = pausedUntilMs - nowMs()
        return if (left <= 0) 0 else ((left + 999) / 1000).toInt()
    }

    suspend fun awaitPause() {
        val left = pausedUntilMs - nowMs()
        if (left > 0) delay(left)
    }

    /** attempt 从 0 开始：2, 4, 8, 30, 30 ... */
    fun delayMs(attempt: Int): Long {
        val base = when (attempt.coerceAtLeast(0)) {
            0 -> 2_000L
            1 -> 4_000L
            2 -> 8_000L
            else -> 30_000L
        }
        val jitter = base * 0.2
        return (base - jitter + Random.nextDouble(0.0, jitter * 2)).toLong()
    }
}
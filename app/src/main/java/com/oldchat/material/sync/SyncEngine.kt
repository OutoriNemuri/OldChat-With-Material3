package com.oldchat.material.sync

import android.util.Log
import androidx.room.withTransaction
import com.oldchat.material.core.model.DifferenceResult
import com.oldchat.material.core.model.GetStateResult
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.PollResult
import com.oldchat.material.core.rpc.OcError
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.data.db.KvDao
import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.repo.DialogRepository
import com.oldchat.material.data.repo.MessageRepository
import com.oldchat.material.data.repo.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** pts 持久化（单写者）：只接受 newPts > oldPts；reconcile 时允许 reset 到服务端值 */
class PtsStore(private val kvDao: KvDao, private val session: SessionStore) {
    private val mutex = Mutex()

    @Volatile
    var pts: Long = 0L
        private set

    suspend fun load() {
        mutex.withLock { pts = kvDao.get(KEY)?.toLongOrNull() ?: session.pts }
    }

    suspend fun set(newPts: Long) {
        mutex.withLock { setLocked(newPts) }
    }

    /** 在 Room 事务内调用（由调用方持锁/串行保证） */
    suspend fun setLocked(newPts: Long) {
        if (newPts > pts) {
            pts = newPts
            kvDao.set(KEY, newPts.toString())
            session.updatePts(newPts)
        }
    }

    suspend fun reset(newPts: Long) {
        mutex.withLock {
            pts = newPts
            kvDao.set(KEY, newPts.toString())
            session.updatePts(newPts)
        }
    }

    companion object {
        private const val KEY = "pts"
    }
}

/**
 * 同步引擎（03-SYNC-ENGINE）：
 * - 唯一 pts 写者；sync.poll(pts, timeout=25, limit=200) 长轮询（单独 35s 超时）
 * - 事件与 pts 必须在同一个 Room 事务里落库
 * - 群聊不写 pts → 每次 poll 返回后顺手 chaseGroups(): dialogs.get(since_ms) + 按 top_seq 缺口补拉
 * - too_long / pts 超前 → 重置 pts 为 server_pts 并 dialogs.get 对齐
 */
class SyncEngine(
    private val session: SessionStore,
    private val rpc: RpcClient,
    private val db: OcDatabase,
    private val dialogRepo: DialogRepository,
    private val messageRepo: MessageRepository,
    private val userRepo: UserRepository,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
    private val onNewMessage: (MessageDto) -> Unit = {},
    private val onState: (SyncState) -> Unit = {},
) {
    enum class SyncState { Idle, Syncing, Polling, CatchingUp, Paused, Backoff, Stopped, Unauthorized }

    private val ptsStore = PtsStore(db.kvDao(), session)
    private val dispatcher = EventDispatcher(db, messageRepo, dialogRepo, userRepo, session, onNewMessage)

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var needCatchUp = false
    private var job: Job? = null

    fun start() {
        if (running) return
        running = true
        job = scope.launch { runLoop() }
    }

    fun stop() {
        running = false
        job?.cancel()
        job = null
        onState(SyncState.Stopped)
    }

    /** 退到后台：等当前 poll 返回后停止（不取消 HTTP，避免服务端误判） */
    fun pause() {
        paused = true
        onState(SyncState.Paused)
    }

    /** 回到前台：先 sync.getDifference 追平再恢复 poll */
    fun resume() {
        if (paused) {
            paused = false
            needCatchUp = true
        }
    }

    /**
     * 登录后首次同步：users.me → sync.getState → dialogs.get(since_ms=缓存) → 对有缺口的会话补拉历史
     */
    suspend fun initialSync(): OcError? {
        onState(SyncState.Syncing)
        ptsStore.load()
        val me = userRepo.refreshMe()
        if (me is RpcOutcome.Err) {
            if (me.error is OcError.Unauthorized) return me.error
        }
        val state = rpc.call("sync.getState", RpcClient.empty(), GetStateResult.serializer())
        if (state is RpcOutcome.Ok) {
            ptsStore.reset(state.value.pts)
        } else if (state is RpcOutcome.Err && state.error is OcError.Unauthorized) {
            return state.error
        }
        val dialogs = dialogRepo.syncDialogs()
        if (dialogs is RpcOutcome.Err) return dialogs.error
        if (dialogs is RpcOutcome.Ok) {
            for (d in dialogs.value) {
                if (d.topSeq > messageRepo.maxSeq(d.chatId)) {
                    messageRepo.pullNew(d.chatId)
                }
            }
        }
        return null
    }

    private suspend fun runLoop() {
        var failures = 0
        while (running && currentCoroutineContext().isActive) {
            if (paused) {
                delay(300)
                continue
            }
            try {
                rpc.backoff.awaitPause()
                if (needCatchUp) {
                    needCatchUp = false
                    onState(SyncState.CatchingUp)
                    catchUp()
                }
                if (!running) break
                onState(SyncState.Polling)
                val params = buildJsonObject {
                    put("pts", ptsStore.pts)
                    put("timeout", 25)
                    put("limit", 200)
                }
                val res = rpc.call("sync.poll", params, PollResult.serializer(), RpcClient.POLL_TIMEOUT_MS)
                when (res) {
                    is RpcOutcome.Ok -> {
                        failures = 0
                        handlePoll(res.value)
                    }
                    is RpcOutcome.Err -> {
                        val err = res.error
                        if (err is OcError.Unauthorized) {
                            running = false
                            onState(SyncState.Unauthorized)
                            onUnauthorized()
                            return
                        }
                        failures += 1
                        onState(SyncState.Backoff)
                        delay(rpc.backoff.delayMs(failures - 1))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += 1
                Log.w(TAG, "sync loop error: ${e.javaClass.simpleName}")
                delay(rpc.backoff.delayMs(failures - 1))
            }
        }
        onState(SyncState.Stopped)
    }

    private suspend fun handlePoll(result: PollResult) {
        if (result.tooLong) {
            reconcile(result)
            return
        }
        // 1. 事件与 pts 在同一事务里落库
        db.withTransaction {
            dispatcher.apply(result.events.orEmpty())
            ptsStore.setLocked(result.pts)
        }
        // 2. 群聊不写 pts：顺手用 dialogs.get(since_ms) 追赶
        chaseGroups()
    }

    private suspend fun chaseGroups() {
        val res = dialogRepo.syncDialogs()
        if (res is RpcOutcome.Ok) {
            for (d in res.value) {
                if (d.topSeq > messageRepo.maxSeq(d.chatId)) {
                    messageRepo.pullNew(d.chatId)
                }
            }
        }
    }

    /** too_long（离线太久或 pts 超前）：不逐条补事件，直接对齐 */
    private suspend fun reconcile(trigger: PollResult) {
        onState(SyncState.CatchingUp)
        val state = rpc.call("sync.getState", RpcClient.empty(), GetStateResult.serializer())
        val serverPts = when (state) {
            is RpcOutcome.Ok -> state.value.pts
            is RpcOutcome.Err -> if (trigger.serverPts > 0) trigger.serverPts else trigger.pts
        }
        val dialogs = dialogRepo.syncDialogs()
        if (dialogs is RpcOutcome.Ok) {
            for (d in dialogs.value) {
                if (d.topSeq > messageRepo.maxSeq(d.chatId)) messageRepo.pullNew(d.chatId)
            }
        }
        ptsStore.reset(serverPts)
    }

    /** 回前台：sync.getDifference 追平（实测无 has_more，以 r.pts >= server_pts 为完成条件） */
    private suspend fun catchUp() {
        var cur = ptsStore.pts
        var guard = 0
        while (guard < 10) {
            guard += 1
            val params = buildJsonObject {
                put("pts", cur)
                put("limit", 200)
            }
            when (val res = rpc.call("sync.getDifference", params, DifferenceResult.serializer())) {
                is RpcOutcome.Ok -> {
                    val r = res.value
                    db.withTransaction {
                        dispatcher.apply(r.events.orEmpty())
                        if (r.pts > cur) ptsStore.setLocked(r.pts)
                    }
                    cur = maxOf(cur, r.pts)
                    if (r.events.isNullOrEmpty() || cur >= r.serverPts) break
                }
                is RpcOutcome.Err -> break
            }
        }
        chaseGroups()
    }

    companion object {
        private const val TAG = "OcSync"
    }
}
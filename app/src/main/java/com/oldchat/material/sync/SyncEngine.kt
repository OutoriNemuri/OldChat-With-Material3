package com.oldchat.material.sync

import android.util.Log
import androidx.room.withTransaction
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.DifferenceResult
import com.oldchat.material.core.model.GetStateResult
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.PollResult
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.net.V3Transport
import com.oldchat.material.core.net.V3WebSocket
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean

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
 * v3 同步引擎（对齐官方客户端 1.1.11 逆向报告 §6）：
 * - 初始同步：users.me → sync.getState → dialogs.get → 按 top_seq 缺口补拉
 * - 实时：/v3/ws Noise 帧 hello/upd/msg/chat/msg_delete/msg_edit/read_outbox
 * - 断线回退：sync.getDifference(pts, limit=200) 循环追平 + 退避重连
 * - 事件与 pts 必须在同一个 Room 事务里落库；不再调用旧版 sync.poll / sync.batch
 */
class SyncEngine(
    private val session: SessionStore,
    private val rpc: RpcClient,
    private val transport: V3Transport,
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
    private val ws = V3WebSocket(transport) { session.token }
    private val wsChannel = Channel<JsonObject>(Channel.UNLIMITED)
    private val syncMutex = Mutex()
    private val chatDao = db.chatDao()
    private val messageDao = db.messageDao()

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var needCatchUp = false
    @Volatile private var wsConnected = false
    @Volatile private var refreshTick = 0
    private var job: Job? = null
    private var wsConsumer: Job? = null

    fun start() {
        if (running) return
        running = true
        wsConsumer = scope.launch {
            for (obj in wsChannel) {
                runCatching { processWsJson(obj) }.onFailure {
                    Log.w(TAG, "ws message handling error: ${it.javaClass.simpleName}")
                }
            }
        }
        job = scope.launch { runLoop() }
    }

    fun stop() {
        running = false
        ws.close()
        job?.cancel()
        job = null
        scope.launch { wsConsumer?.cancelAndJoin(); wsConsumer = null }
        onState(SyncState.Stopped)
    }

    /** 退到后台：关闭 WS，回到前台后重连并用 getDifference 追平 */
    fun pause() {
        paused = true
        ws.close()
        onState(SyncState.Paused)
    }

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
        if (me is RpcOutcome.Err && me.error is OcError.Unauthorized) return me.error
        val state = rpc.call("sync.getState", RpcClient.empty(), GetStateResult.serializer())
        if (state is RpcOutcome.Ok) {
            if (ptsStore.pts <= 0L) ptsStore.reset(state.value.pts)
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
                if (session.token.isBlank()) {
                    delay(1000)
                    continue
                }
                onState(SyncState.Polling)
                val helloSeen = AtomicBoolean(false)
                val reason = ws.runSession(
                    pts = ptsStore.pts,
                    foreground = true,
                    onJson = { obj ->
                        if (obj["type"]?.jsonPrimitive?.contentOrNull == "hello_ok") helloSeen.set(true)
                        wsChannel.trySend(obj)
                    },
                    onUnauthorized = { scope.launch { handleUnauthorized() } },
                )
                wsConnected = false
                if (!running) break
                if (reason == "error:UNAUTHORIZED") {
                    handleUnauthorized()
                    return
                }
                if (reason == "no_token") {
                    delay(1000)
                    continue
                }
                if (helloSeen.get()) failures = 0 else failures += 1
                if (!paused && running) {
                    // WS 断开期间用 sync.getDifference 兜底追赶
                    runCatching { catchUp() }.onFailure { Log.d(TAG, "fallback catchUp failed: ${it.javaClass.simpleName}") }
                }
                onState(SyncState.Backoff)
                delay(rpc.backoff.delayMs(failures.coerceAtLeast(0)).coerceAtMost(30_000L))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += 1
                Log.w(TAG, "sync loop error: ${e.javaClass.simpleName}")
                delay(rpc.backoff.delayMs(failures - 1).coerceAtMost(30_000L))
            }
        }
        onState(SyncState.Stopped)
    }

    private suspend fun handleUnauthorized() {
        if (!running) return
        running = false
        ws.close()
        onState(SyncState.Unauthorized)
        onUnauthorized()
    }

    // ---------------- v3 WebSocket 消息 ----------------

    private suspend fun processWsJson(obj: JsonObject) {
        when (obj.str("type")) {
            "hello_ok" -> {
                wsConnected = true
                onState(SyncState.Polling)
            }
            "upd" -> {
                val r = runCatching { AppJson.decodeFromJsonElement(PollResult.serializer(), obj) }.getOrNull() ?: return
                val cur = ptsStore.pts
                syncMutex.withLock {
                    db.withTransaction {
                        dispatcher.apply(r.events.orEmpty())
                        if (r.pts > cur) ptsStore.setLocked(r.pts)
                    }
                }
                if (r.tooLong) {
                    reconcile(r.serverPts)
                } else if (r.pts > cur + 1 || r.hasMore) {
                    catchUp()
                }
                // 偶尔校正会话列表（官方无 dialogs.push，依赖 upd/chat + 定期 dialogs.get）
                refreshTick += 1
                if (refreshTick % 40 == 0) chaseGroups()
            }
            "msg" -> {
                val cid = obj.long("chat_id") ?: 0
                val msgObj = obj["message"] as? JsonObject ?: return
                val dto = runCatching { AppJson.decodeFromJsonElement(MessageDto.serializer(), msgObj) }
                    .getOrNull()?.normalized(cid) ?: return
                val chatId = dto.chatId.takeIf { it > 0 } ?: cid
                if (chatId <= 0) return
                val sender = (obj["sender"] as? JsonObject)?.let {
                    runCatching { AppJson.decodeFromJsonElement(PublicUser.serializer(), it) }.getOrNull()
                }
                db.withTransaction {
                    messageRepo.upsertMessages(chatId, listOf(dto))
                    sender?.takeIf { it.userId > 0 }?.let { userRepo.upsertUsers(listOf(it)) }
                    val chat = chatDao.get(chatId)
                    if (chat != null) {
                        val mine = dto.senderId == session.userId
                        chatDao.upsert(
                            chat.copy(
                                topSeq = maxOf(chat.topSeq, dto.seq),
                                lastPreview = MessageRepository.previewOf(dto),
                                activityMs = dto.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                                unread = if (mine) chat.unread else chat.unread + 1,
                            ),
                        )
                    }
                }
                if (chatId > 0 && sender?.userId == session.userId) {
                    dialogRepo.updateOutboxRead(chatId, dto.seq)
                }
                onNewMessage(dto)
            }
            "chat" -> {
                val cid = obj.long("chat_id") ?: return
                val chat = chatDao.get(cid)
                if (chat == null) {
                    dialogRepo.syncDialogs()
                } else {
                    val topSeq = obj.long("top_seq") ?: chat.topSeq
                    val preview = obj.str("last_preview") ?: obj.str("preview") ?: chat.lastPreview
                    chatDao.upsert(
                        chat.copy(
                            topSeq = maxOf(chat.topSeq, topSeq),
                            lastPreview = preview,
                            activityMs = obj.long("activity_ms") ?: obj.long("activityMs") ?: chat.activityMs,
                        ),
                    )
                }
            }
            "msg_delete" -> {
                val cid = obj.long("chat_id") ?: return
                val seq = obj.long("seq") ?: return
                val rows = messageDao.bySeqs(cid, listOf(seq))
                if (rows.isNotEmpty()) {
                    messageDao.upsertAll(rows.map { it.copy(deleted = true, body = "") })
                }
                val chat = chatDao.get(cid)
                if (chat != null) {
                    val isLatest = (obj["is_latest"]?.jsonPrimitive?.contentOrNull == "true") ||
                        (obj["is_latest"] as? kotlinx.serialization.json.JsonPrimitive)?.let { runCatching { it.content.toBoolean() }.getOrDefault(false) } == true
                    if (isLatest) {
                        chatDao.upsert(chat.copy(lastPreview = obj.str("last_preview") ?: "消息已撤回"))
                    }
                }
            }
            "msg_edit" -> {
                val cid = obj.long("chat_id") ?: return
                val seq = obj.long("seq") ?: return
                val body = obj.str("body") ?: return
                messageDao.applyEdit(cid, seq, body, 1)
            }
            "read_outbox" -> {
                val cid = obj.long("chat_id") ?: return
                val seq = obj.long("read_seq") ?: return
                dialogRepo.updateOutboxRead(cid, seq)
            }
            "presence", "pong", "rpc_resp" -> Unit
            else -> Log.d(TAG, "ws ignored type=${obj.str("type")}")
        }
    }

    // ---------------- getDifference 追平 / 会话历史 ----------------

    private suspend fun reconcile(serverPtsHint: Long) {
        onState(SyncState.CatchingUp)
        val state = rpc.call("sync.getState", RpcClient.empty(), GetStateResult.serializer())
        val serverPts = when (state) {
            is RpcOutcome.Ok -> state.value.pts
            is RpcOutcome.Err -> if (serverPtsHint > 0) serverPtsHint else ptsStore.pts
        }
        val dialogs = dialogRepo.syncDialogs()
        if (dialogs is RpcOutcome.Ok) {
            for (d in dialogs.value) {
                if (d.topSeq > messageRepo.maxSeq(d.chatId)) messageRepo.pullNew(d.chatId)
            }
        }
        ptsStore.reset(serverPts)
    }

    /** 用 sync.getDifference 追平到 server_pts（支持 has_more 分页与 too_long 重置） */
    private suspend fun catchUp() {
        var tooLong = false
        var resetPts = 0L
        syncMutex.withLock {
            var cur = ptsStore.pts
            var guard = 0
            while (guard < 30) {
                guard += 1
                val params = buildJsonObject {
                    put("pts", cur)
                    put("limit", 200)
                }
                when (val res = rpc.call("sync.getDifference", params, DifferenceResult.serializer())) {
                    is RpcOutcome.Ok -> {
                        val r = res.value
                        if (r.tooLong) {
                            tooLong = true
                            resetPts = r.serverPts
                            break
                        }
                        db.withTransaction {
                            dispatcher.apply(r.events.orEmpty())
                            if (r.pts > cur) ptsStore.setLocked(r.pts)
                        }
                        cur = maxOf(cur, r.pts)
                        val server = maxOf(r.serverPts, r.pts)
                        if (!r.hasMore && cur >= server) break
                        if (r.events.isNullOrEmpty() && !r.hasMore) break
                        if (cur == ptsStore.pts && r.pts <= cur && !r.hasMore) break
                    }
                    is RpcOutcome.Err -> {
                        if (res.error is OcError.Unauthorized) handleUnauthorized()
                        break
                    }
                }
            }
        }
        if (tooLong) reconcile(resetPts)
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

    private fun JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun String.toLongOrNull(): Long? = runCatching { toLong() }.getOrNull()

    companion object {
        private const val TAG = "OcSync"
    }
}

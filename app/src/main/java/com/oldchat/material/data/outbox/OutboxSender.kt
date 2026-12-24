package com.oldchat.material.data.outbox

import android.util.Log
import androidx.room.withTransaction
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.OfficialQuota
import com.oldchat.material.core.model.SendResult
import com.oldchat.material.core.rpc.OcError
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.db.OutboxEntity
import com.oldchat.material.data.repo.MessageRepository
import com.oldchat.material.data.toEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.security.SecureRandom

/**
 * 发件箱（04 §4）：单协程串行消费、random_id 幂等复用、指数退避、跨进程可恢复。
 * 本地待发消息以负数 seq 占位，收到回执后在同一事务里删除占位行并写入真实 seq 行。
 */
class OutboxSender(
    private val db: OcDatabase,
    private val rpc: RpcClient,
    private val session: SessionStore,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit = {},
) {
    private val outboxDao = db.outboxDao()
    private val messageDao = db.messageDao()
    private val chatDao = db.chatDao()
    private val random = SecureRandom()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            runCatching { outboxDao.resetSending() }
            while (isActive) {
                val item = runCatching { outboxDao.nextDue(System.currentTimeMillis()) }.getOrNull()
                if (item == null) {
                    delay(400)
                    continue
                }
                runCatching { process(item) }.onFailure { Log.w(TAG, "outbox process error: ${it.javaClass.simpleName}") }
            }
        }
    }

    private fun newRandomId(): Long {
        while (true) {
            val v = random.nextLong() and Long.MAX_VALUE
            if (v != 0L) return v
        }
    }

    /** 乐观入队：插入 messages(seq=-outboxId, state=1) + outbox(pending)，同一事务 */
    suspend fun enqueueSend(
        chatId: Long,
        type: Int,
        body: String,
        mediaId: Long? = null,
        replySeq: Long? = null,
        mentions: List<Long> = emptyList(),
    ): Long {
        val me = session.userId
        val randomId = newRandomId()
        val now = System.currentTimeMillis()
        val payload = buildJsonObject {
            put("chat_id", chatId)
            put("random_id", randomId)
            put("type", type)
            put("body", body)
            if (mediaId != null) put("media_id", mediaId) else put("media_id", JsonNull)
            if (replySeq != null) put("reply_seq", replySeq)
            if (mentions.isNotEmpty()) {
                putJsonArray("mentions") { mentions.forEach { add(it) } }
            }
        }.toString()
        return db.withTransaction {
            val oid = outboxDao.insert(
                OutboxEntity(
                    kind = "send",
                    chatId = chatId,
                    seqOrNull = null,
                    payloadJson = payload,
                    randomId = randomId,
                    state = "pending",
                    createdAtMs = now,
                ),
            )
            messageDao.insertIgnore(
                MessageEntity(
                    chatId = chatId,
                    seq = -oid,
                    senderId = me,
                    randomId = randomId,
                    type = type,
                    body = body,
                    mediaId = mediaId,
                    replySeq = replySeq,
                    editVer = 0,
                    deleted = false,
                    extJson = null,
                    createdAt = now,
                    state = 1,
                ),
            )
            chatDao.get(chatId)?.let { c ->
                val preview = when (type) {
                    1 -> body.take(80)
                    2 -> "[图片]"
                    3 -> "[语音]"
                    4 -> "[文件] ${body.take(40)}".trim()
                    else -> body.take(80)
                }
                chatDao.updateTop(chatId, c.topSeq, preview, now)
            }
            oid
        }
    }

    /** 长按失败消息重发 */
    suspend fun retry(outboxId: Long) {
        val item = outboxDao.get(outboxId) ?: return
        outboxDao.update(item.copy(state = "pending", attempts = 0, nextRetryAtMs = 0))
        messageDao.updateState(item.chatId, -outboxId, 1)
    }

    /** 删除本地失败消息 */
    suspend fun cancel(outboxId: Long) {
        val item = outboxDao.get(outboxId) ?: return
        db.withTransaction {
            messageDao.delete(item.chatId, -outboxId)
            outboxDao.delete(outboxId)
        }
    }

    private suspend fun process(item: OutboxEntity) {
        when (item.kind) {
            "send" -> processSend(item)
            else -> outboxDao.delete(item.id)
        }
    }

    private suspend fun processSend(item: OutboxEntity) {
        val params = runCatching { AppJson.parseToJsonElement(item.payloadJson) as JsonObject }.getOrNull() ?: run {
            outboxDao.delete(item.id)
            return
        }
        // 发送中
        outboxDao.update(item.copy(state = "sending"))
        val res = rpc.callRaw("messages.send", params, RpcClient.UPLOAD_TIMEOUT_MS)
        when (res) {
            is RpcOutcome.Ok -> {
                val raw = res.value
                val type = params["type"]?.jsonPrimitive?.intOrNull ?: 1
                val body = params["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val mediaId = params["media_id"]?.jsonPrimitive?.longOrNull
                val replySeq = params["reply_seq"]?.jsonPrimitive?.longOrNull
                // v3 成功时 r 直接是消息对象（也兼容 {message:{...}, seq, created_at, official_quota} 旧 envelope）
                val msgObj = (raw["message"] as? JsonObject) ?: raw
                val parsed = runCatching {
                    AppJson.decodeFromJsonElement(MessageDto.serializer(), msgObj)
                }.getOrNull()
                val fallbackSeq = raw["seq"]?.jsonPrimitive?.longOrNull ?: parsed?.seq ?: 0L
                val fallbackCreated = raw["created_at"]?.jsonPrimitive?.longOrNull ?: parsed?.createdAt ?: 0L
                val fallbackId = runCatching {
                    (raw["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                }.getOrNull() ?: 0L
                val real = (parsed ?: MessageDto(chatId = item.chatId, seq = fallbackSeq)).normalized(item.chatId).let { m ->
                    m.copy(
                        seq = m.seq.takeIf { it > 0 } ?: fallbackSeq,
                        senderId = m.senderId.takeIf { it > 0 } ?: session.userId,
                        randomId = m.randomId.takeIf { it > 0 } ?: (item.randomId ?: 0L),
                        type = if (m.type > 0) m.type else type,
                        body = m.body.ifEmpty { body },
                        mediaId = m.mediaId ?: mediaId,
                        replySeq = m.replySeq ?: replySeq,
                        createdAt = m.createdAt.takeIf { it > 0 } ?: if (fallbackCreated > 0) fallbackCreated else System.currentTimeMillis(),
                    )
                }.let { m -> if (m.seq <= 0 && fallbackId > 0) m.copy(seq = fallbackId) else m }
                if (real.seq <= 0) {
                    // 服务端应答缺少 seq（异常响应），按可重试处理
                    val attempts = item.attempts + 1
                    outboxDao.update(item.copy(state = "pending", attempts = attempts, nextRetryAtMs = System.currentTimeMillis() + rpc.backoff.delayMs(attempts - 1)))
                    return
                }
                val quota = (raw["official_quota"] as? JsonObject)?.let {
                    runCatching { AppJson.decodeFromJsonElement(OfficialQuota.serializer(), it) }.getOrNull()
                }
                db.withTransaction {
                    messageDao.delete(item.chatId, -item.id)
                    messageDao.upsertAll(listOf(real.copy(chatId = item.chatId).toEntity(0)))
                    val chat = chatDao.get(item.chatId)
                    if (chat != null) {
                        chatDao.updateTop(
                            item.chatId,
                            maxOf(chat.topSeq, real.seq),
                            MessageRepository.previewOf(real),
                            if (real.createdAt > 0) real.createdAt else System.currentTimeMillis(),
                        )
                    }
                    outboxDao.delete(item.id)
                    quota?.let { q ->
                        chatDao.updateQuota(item.chatId, q.limit, q.used, q.remaining, q.dayKey)
                    }
                }
            }
            is RpcOutcome.Err -> {
                val err = res.error
                when {
                    err is OcError.Unauthorized -> {
                        outboxDao.update(item.copy(state = "pending"))
                        onUnauthorized()
                        delay(1000)
                    }
                    err is OcError.Method && err.err in PERMANENT_ERRORS -> {
                        outboxDao.update(item.copy(state = "failed_permanent"))
                        messageDao.updateState(item.chatId, -item.id, 2)
                    }
                    else -> {
                        val attempts = item.attempts + 1
                        val wait = rpc.backoff.delayMs(attempts - 1)
                        outboxDao.update(
                            item.copy(
                                state = "pending",
                                attempts = attempts,
                                nextRetryAtMs = System.currentTimeMillis() + wait,
                            ),
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "OcOutbox"
        private val PERMANENT_ERRORS = setOf(
            "MESSAGE_TOO_LONG", "EMPTY_BODY", "CARD_INVALID", "EMPTY_PARAM", "BAD_PARAMS",
            "IMAGE_TOO_LARGE", "INVALID_FILE_SIZE", "PERMISSION_DENIED", "NOT_MEMBER",
            "GROUP_MUTED", "USER_MUTED", "NOT_FRIEND", "CHAT_NOT_FOUND", "MEDIA_NOT_FOUND",
            "FILE_EXPIRED", "RED_PACKET_CANNOT_RECALL", "CANNOT_CHAT_SELF",
        )
    }
}
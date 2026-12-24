package com.oldchat.material.data.repo

import androidx.room.withTransaction
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.DeleteResult
import com.oldchat.material.core.model.EditResult
import com.oldchat.material.core.model.HistoryResult
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.ReadResult
import com.oldchat.material.core.rpc.OcError
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.ChatDao
import com.oldchat.material.data.db.MessageDao
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class MessageRepository(
    private val db: OcDatabase,
    private val rpc: RpcClient,
    private val userRepo: UserRepository,
    private val dialogRepo: DialogRepository,
) {
    private val messageDao: MessageDao = db.messageDao()
    private val chatDao: ChatDao = db.chatDao()
    private val memberDao = db.chatMemberDao()

    fun observeMessages(chatId: Long): Flow<List<MessageEntity>> = messageDao.observeLatest(chatId, 80)

    suspend fun maxSeq(chatId: Long): Long = messageDao.maxSeq(chatId) ?: 0L

    /**
     * 补齐新消息：本地有缓存时只拉缺失的 seq 区间（anchor=local_max, dir="after"），
     * 本地为空时拉最新一页（anchor=0, dir="before"）。
     */
    suspend fun pullNew(chatId: Long, limit: Int = 50): RpcOutcome<Unit> {
        val localMax = messageDao.maxSeq(chatId) ?: 0L
        var guard = 0
        if (localMax > 0) {
            var anchor = localMax
            while (guard < 10) {
                guard += 1
                val res = fetchHistory(chatId, anchor, "after", limit)
                if (res is RpcOutcome.Err) return res
                val value = (res as RpcOutcome.Ok).value
                if (!value.hasMoreAfter) break
                val newMax = messageDao.maxSeq(chatId) ?: anchor
                if (newMax <= anchor) break
                anchor = newMax
            }
            return RpcOutcome.Ok(Unit)
        }
        // 本地无缓存：最新一页
        val res = fetchHistory(chatId, 0, "before", limit)
        return if (res is RpcOutcome.Ok) RpcOutcome.Ok(Unit) else res as RpcOutcome.Err
    }

    /** 向上翻页（本地已有最早 seq） */
    suspend fun loadOlder(chatId: Long, limit: Int = 50): RpcOutcome<Boolean> {
        val minSeq = messageDao.minSeq(chatId) ?: return RpcOutcome.Ok(false)
        if (minSeq <= 1) return RpcOutcome.Ok(false)
        val res = fetchHistory(chatId, minSeq, "before", limit)
        return when (res) {
            is RpcOutcome.Ok -> RpcOutcome.Ok(res.value.hasMoreBefore)
            is RpcOutcome.Err -> res
        }
    }

    private suspend fun fetchHistory(chatId: Long, anchorSeq: Long, dir: String, limit: Int): RpcOutcome<HistoryResult> {
        val known = userRepo.cachedVersions()
        val params = buildJsonObject {
            put("chat_id", chatId)
            put("anchor_seq", anchorSeq)
            put("dir", dir)
            put("limit", limit)
            putJsonObject("known") { known.forEach { (k, v) -> put(k.toString(), v) } }
        }
        return when (val res = rpc.call("messages.getHistory", params, HistoryResult.serializer())) {
            is RpcOutcome.Ok -> {
                val value = res.value
                userRepo.upsertUsers(value.users.orEmpty())
                val verByUser = value.users.orEmpty().associate { it.userId to it.profileVer }
                val members = value.members.orEmpty()
                if (members.isNotEmpty()) {
                    memberDao.upsertAll(members.map { it.toEntity(chatId, verByUser[it.userId] ?: 0) })
                }
                val messages = value.messages.orEmpty()
                if (messages.isNotEmpty()) upsertMessages(chatId, messages)
                if (value.outboxReadSeq > 0) dialogRepo.updateOutboxRead(chatId, value.outboxReadSeq)
                RpcOutcome.Ok(value)
            }
            is RpcOutcome.Err -> res
        }
    }

    /** upsert 规则（04 §3）：edit_ver 不回退；deleted 是终态 */
    suspend fun upsertMessages(chatId: Long, messages: List<MessageDto>) {
        val normalized = messages.filter { it.seq > 0 }.map { it.normalized(chatId) }
        if (normalized.isEmpty()) return
        val existing = messageDao.bySeqs(chatId, normalized.map { it.seq }).associateBy { it.seq }
        val merged = normalized.map { dto ->
            val old = existing[dto.seq]
            val incoming = dto.toEntity()
            if (old == null) incoming
            else incoming.copy(
                body = if (dto.editVer > old.editVer) dto.body else old.body,
                editVer = maxOf(dto.editVer, old.editVer),
                deleted = old.deleted || dto.deleted,
                state = 0,
            )
        }
        messageDao.upsertAll(merged)
    }

    /** 发送成功后回执替换：删除负数占位行 + 写入真实 seq 行（同一事务由调用方保证） */
    suspend fun applyReceipt(chatId: Long, negativeSeq: Long, real: MessageDto, fallbackPreview: String) {
        messageDao.delete(chatId, negativeSeq)
        upsertMessages(chatId, listOf(real.copy(chatId = chatId)))
        val chat = chatDao.get(chatId) ?: return
        val newTop = maxOf(chat.topSeq, real.seq)
        val now = if (real.createdAt > 0) real.createdAt else System.currentTimeMillis()
        chatDao.updateTop(chatId, newTop, previewOf(real, fallbackPreview), now)
    }

    suspend fun markRead(chatId: Long) {
        val chat = chatDao.get(chatId) ?: return
        val top = chat.topSeq
        if (top <= 0) return
        val params = buildJsonObject {
            put("chat_id", chatId)
            // 官方客户端固定发送 2^62-1，服务端直接把 read_seq 抬到会话 top_seq
            put("max_seq", 4611686018427387903L)
        }
        when (val res = rpc.call("messages.read", params, ReadResult.serializer())) {
            is RpcOutcome.Ok -> {
                // 实测：服务端忽略 max_seq，直接把 read_seq 抬到会话 top_seq（单调不回退）
                val readSeq = maxOf(res.value.readSeq, top)
                dialogRepo.markReadLocal(chatId, readSeq)
            }
            is RpcOutcome.Err -> {
                // 至少先在本地清掉角标，下次进入会话再上报
                dialogRepo.markReadLocal(chatId, top)
            }
        }
    }

    suspend fun editMessage(chatId: Long, seq: Long, newBody: String): RpcOutcome<Int> {
        val params = buildJsonObject {
            put("chat_id", chatId)
            put("seq", seq)
            put("body", newBody)
        }
        return when (val res = rpc.call("messages.edit", params, EditResult.serializer())) {
            is RpcOutcome.Ok -> {
                messageDao.applyEdit(chatId, seq, newBody, res.value.editVer)
                RpcOutcome.Ok(res.value.editVer)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun deleteMessage(chatId: Long, seq: Long): RpcOutcome<Unit> {
        val params = buildJsonObject {
            put("chat_id", chatId)
            put("seq", seq)
        }
        return when (val res = rpc.call("messages.delete", params, DeleteResult.serializer())) {
            is RpcOutcome.Ok -> {
                val rows = messageDao.bySeqs(chatId, listOf(seq))
                if (rows.isNotEmpty()) {
                    messageDao.upsertAll(rows.map { it.copy(deleted = true, body = "") })
                }
                RpcOutcome.Ok(Unit)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun withTransaction(block: suspend () -> Unit) {
        db.withTransaction { block() }
    }

    companion object {
        fun previewOf(m: MessageDto, fallback: String = ""): String = when (m.type) {
            1 -> {
                val trimmed = m.body.trim()
                if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                    val obj = runCatching { AppJson.parseToJsonElement(trimmed) as? kotlinx.serialization.json.JsonObject }.getOrNull()
                    val text = (obj?.get("text") as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                    when {
                        !text.isNullOrBlank() -> text
                        obj?.containsKey("quote") == true -> "[回复]"
                        else -> m.body
                    }
                } else m.body
            }
            2 -> "[图片]"
            3 -> "[语音]"
            4 -> "[文件] ${m.body.ifBlank { "" }}".trim()
            5 -> "[红包]"
            6 -> m.body
            7 -> "[名片]"
            8 -> "[小程序]"
            9 -> "[视频]"
            else -> fallback.ifBlank { m.body }
        }
    }
}
package com.oldchat.material.sync

import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.SyncEvent
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.EventEntity
import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.repo.DialogRepository
import com.oldchat.material.data.repo.MessageRepository
import com.oldchat.material.data.repo.UserRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 按 events[].kind (1..8) 分派到本地数据层；在 SyncEngine 的 Room 事务内执行 */
class EventDispatcher(
    private val db: OcDatabase,
    private val messageRepo: MessageRepository,
    private val dialogRepo: DialogRepository,
    private val userRepo: UserRepository,
    private val session: SessionStore,
    private val onNewMessage: (MessageDto) -> Unit = {},
) {
    private val chatDao = db.chatDao()
    private val messageDao = db.messageDao()
    private val eventDao = db.eventDao()

    suspend fun apply(events: List<SyncEvent>) {
        for (event in events) {
            runCatching { applyOne(event) }
        }
    }

    private suspend fun applyOne(event: SyncEvent) {
        val payload = event.payload ?: JsonObject(emptyMap())
        val chatId = event.chatId.takeIf { it > 0 } ?: payload.long("chat_id") ?: 0L
        when (event.kind) {
            1 -> {
                // v3：payload = { message: {...V3 消息...}, ... }；兼容旧版 payload 直接是消息对象
                val msgObj = (payload["message"] as? JsonObject) ?: payload
                val raw = runCatching { AppJson.decodeFromJsonElement(MessageDto.serializer(), msgObj) }.getOrNull() ?: return
                val cid = raw.chatId.takeIf { it > 0 } ?: chatId
                if (cid <= 0) return
                val dto = raw.normalized(cid)
                messageRepo.upsertMessages(cid, listOf(dto))
                val chat = chatDao.get(cid)
                if (chat != null) {
                    val mine = dto.senderId == session.userId
                    chatDao.upsert(
                        chat.copy(
                            topSeq = maxOf(chat.topSeq, dto.seq),
                            lastPreview = MessageRepository.previewOf(dto),
                            activityMs = if (dto.createdAt > 0) dto.createdAt else event.createdAt,
                            unread = if (mine) chat.unread else chat.unread + 1,
                        ),
                    )
                }
                onNewMessage(dto.copy(chatId = cid))
            }
            2 -> {
                // v3：payload = {chat_id} 清空该会话未读；兼容旧版 {read_seq}
                if (chatId > 0) {
                    val readSeq = payload.long("read_seq")
                        ?: chatDao.get(chatId)?.let { maxOf(it.readSeq, it.topSeq) }
                        ?: return
                    dialogRepo.markReadLocal(chatId, readSeq)
                }
            }
            3 -> {
                // v3：payload = {chat_id, read_seq} 自己发出消息的已读位置推进；兼容 outbox_read_seq
                val seq = payload.long("read_seq") ?: payload.long("outbox_read_seq") ?: return
                if (chatId > 0) dialogRepo.updateOutboxRead(chatId, seq)
            }
            4 -> {
                // 群内被 @
                val chat = if (chatId > 0) chatDao.get(chatId) else null
                if (chat != null) chatDao.upsert(chat.copy(unread = chat.unread + 1, mentions = chat.mentions + 1))
                eventDao.insert(EventEntity(kind = 4, payloadJson = payload.toString(), createdAt = event.createdAt))
            }
            5 -> {
                // 加入会话
                if (chatId > 0 && chatDao.get(chatId) == null) {
                    val title = payload["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    chatDao.upsert(shellChat(chatId, title, event.createdAt))
                }
            }
            6 -> {
                if (chatId > 0) chatDao.delete(chatId)
            }
            7 -> {
                // 会话设置：服务端为准覆盖本地
                val muted = payload["muted"]?.jsonPrimitive?.booleanOrNull ?: return
                val muteUntil = payload.long("mute_until") ?: 0L
                val folded = payload["folded"]?.jsonPrimitive?.booleanOrNull ?: false
                if (chatId > 0) chatDao.updateSettings(chatId, muted, muteUntil, folded)
            }
            8 -> {
                eventDao.insert(EventEntity(kind = 8, payloadJson = payload.toString(), createdAt = event.createdAt))
            }
        }
    }

    private fun JsonObject.long(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull

    private fun shellChat(chatId: Long, title: String, ts: Long) = ChatEntity(
        chatId = chatId,
        type = 2,
        topSeq = 0,
        readSeq = 0,
        outboxReadSeq = 0,
        unread = 0,
        mentions = 0,
        activityMs = ts,
        lastPreview = "",
        title = title,
        avatarMediaId = null,
        avatarUrl = "",
        peerUserId = 0,
        pinned = false,
        muted = false,
        muteUntil = 0,
        folded = false,
        role = 1,
        groupNick = "",
        announcement = "",
        announcementMode = "",
        announcementUpdatedAt = 0,
        membersVer = 0,
        memberCount = 0,
        globalMute = false,
        joinApproval = false,
        isOfficial = false,
    )
}
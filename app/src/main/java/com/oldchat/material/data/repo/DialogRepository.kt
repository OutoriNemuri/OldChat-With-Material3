package com.oldchat.material.data.repo

import com.oldchat.material.core.model.ChatInfoResult
import com.oldchat.material.core.model.ChatInfoResult as InfoResult
import com.oldchat.material.core.model.DialogDto
import com.oldchat.material.core.model.DialogsResult
import com.oldchat.material.core.model.MembersDiffResult
import com.oldchat.material.core.model.OkResult
import com.oldchat.material.core.model.OpenDirectResult
import com.oldchat.material.core.model.OfficialQuota
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.ChatDao
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.ChatMemberDao
import com.oldchat.material.data.db.KvDao
import com.oldchat.material.data.db.KvMetaEntity
import com.oldchat.material.data.toEntity
import com.oldchat.material.data.toPublicUser
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class DialogRepository(
    private val chatDao: ChatDao,
    private val memberDao: ChatMemberDao,
    private val kvDao: KvDao,
    private val rpc: RpcClient,
    private val userRepo: UserRepository,
) {
    fun observeChats(): Flow<List<ChatEntity>> = chatDao.observeAll()
    fun observeChat(chatId: Long): Flow<ChatEntity?> = chatDao.observe(chatId)
    fun observeMembers(chatId: Long) = memberDao.observeByChat(chatId)
    suspend fun getChat(chatId: Long): ChatEntity? = chatDao.get(chatId)
    suspend fun getMembers(chatId: Long) = memberDao.getByChat(chatId)

    suspend fun serverMs(): Long = kvDao.get(KEY_SERVER_MS)?.toLongOrNull() ?: 0L
    suspend fun setServerMs(ms: Long) {
        if (ms > 0) kvDao.set(KEY_SERVER_MS, ms.toString())
    }

    /**
     * dialogs.get：始终带 since_ms（首次 0 = 全量；之后必须传缓存的 server_ms）。
     * 返回本次变动的会话列表。
     */
    suspend fun syncDialogs(): RpcOutcome<List<DialogDto>> {
        val since = serverMs()
        val params = buildJsonObject {
            put("since_ms", since)
            put("limit", 200)
        }
        return when (val res = rpc.call("dialogs.get", params, DialogsResult.serializer())) {
            is RpcOutcome.Ok -> {
                val value = res.value
                val list = value.dialogs.orEmpty()
                if (list.isNotEmpty()) mergeDialogs(list)
                setServerMs(value.serverMs)
                RpcOutcome.Ok(list)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun mergeDialogs(dialogs: List<DialogDto>) {
        val rows = dialogs.filter { it.chatId > 0 }.map { it.toEntity(chatDao.get(it.chatId)) }
        if (rows.isNotEmpty()) chatDao.upsertAll(rows)
        // 合并进本地用户表，保证会话列表能显示昵称/头像
        val users = dialogs.mapNotNull { d ->
            if (d.type == 1 && d.peerUserId > 0) {
                com.oldchat.material.core.model.PublicUser(
                    userId = d.peerUserId,
                    nickname = d.title,
                    avatarMediaId = d.avatarMediaId,
                    avatarUrl = d.avatarUrl,
                )
            } else null
        }
        if (users.isNotEmpty()) userRepo.upsertUsers(users)
    }

    suspend fun openDirect(peerUserId: Long): RpcOutcome<ChatEntity> {
        val params = buildJsonObject { put("peer_user_id", peerUserId) }
        return when (val res = rpc.call("chats.openDirect", params, OpenDirectResult.serializer())) {
            is RpcOutcome.Ok -> {
                val chat = res.value.chat
                val entity = chat.toEntity(chatDao.get(chat.chatId))
                chatDao.upsert(entity)
                RpcOutcome.Ok(entity)
            }
            is RpcOutcome.Err -> res
        }
    }

    /** chats.getInfo：补充群标题/头像/公告/官方频道配额，仅在打开会话或数据缺失时调用 */
    suspend fun fetchInfo(chatId: Long): RpcOutcome<ChatInfoResult> {
        val params = buildJsonObject { put("chat_id", chatId) }
        return when (val res = rpc.call("chats.getInfo", params, InfoResult.serializer())) {
            is RpcOutcome.Ok -> {
                val info = res.value
                if (info.chat.chatId > 0) {
                    val entity = info.chat.toEntity(chatDao.get(chatId)).copy(
                        role = if (info.myRole > 0) info.myRole else info.chat.role,
                    )
                    chatDao.upsert(entity)
                }
                info.officialQuota?.let { updateQuota(chatId, it) }
                RpcOutcome.Ok(info)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun updateQuota(chatId: Long, quota: OfficialQuota) {
        chatDao.updateQuota(chatId, quota.limit, quota.used, quota.remaining, quota.dayKey)
    }

    /** chat.members.diff：增量参数 since_ver（不是 ver） */
    suspend fun refreshMembers(chatId: Long): RpcOutcome<Int> {
        val chat = chatDao.get(chatId) ?: return RpcOutcome.Err(com.oldchat.material.core.rpc.OcError.Method("CHAT_NOT_FOUND"))
        var sinceVer = chat.membersVer
        var totalNew = 0
        var guard = 0
        while (guard < 8) {
            guard += 1
            val params = buildJsonObject {
                put("chat_id", chatId)
                put("since_ver", sinceVer)
                put("limit", 200)
            }
            when (val res = rpc.call("chat.members.diff", params, MembersDiffResult.serializer())) {
                is RpcOutcome.Ok -> {
                    val value = res.value
                    val users = value.users.orEmpty()
                    userRepo.upsertUsers(users)
                    val verByUser = users.associate { it.userId to it.profileVer }
                    val members = value.members.orEmpty()
                    if (members.isNotEmpty()) {
                        memberDao.upsertAll(members.map { it.toEntity(chatId, verByUser[it.userId] ?: 0) })
                        totalNew += members.size
                    }
                    if (value.effectiveVer > 0) sinceVer = value.effectiveVer
                    val activeCount = memberDao.getByChat(chatId).count { !it.left }
                    chatDao.updateMembersMeta(chatId, sinceVer, activeCount)
                    if (!value.hasMore || value.members.isNullOrEmpty()) {
                        return RpcOutcome.Ok(totalNew)
                    }
                }
                is RpcOutcome.Err -> return res
            }
        }
        return RpcOutcome.Ok(totalNew)
    }

    suspend fun setSettings(chatId: Long, muted: Boolean, muteUntil: Long = 0, folded: Boolean = false): RpcOutcome<Unit> {
        val params = buildJsonObject {
            put("chat_id", chatId)
            put("muted", muted)
            put("mute_until", muteUntil)
            put("folded", folded)
        }
        return when (val res = rpc.call("dialogs.setSettings", params, OkResult.serializer())) {
            is RpcOutcome.Ok -> {
                chatDao.updateSettings(chatId, muted, muteUntil, folded)
                RpcOutcome.Ok(Unit)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun markReadLocal(chatId: Long, readSeq: Long) = chatDao.markRead(chatId, readSeq)
    suspend fun updateOutboxRead(chatId: Long, seq: Long) = chatDao.updateOutboxRead(chatId, seq)
    suspend fun updateTop(chatId: Long, topSeq: Long, preview: String, activityMs: Long) =
        chatDao.updateTop(chatId, topSeq, preview, activityMs)

    suspend fun removeChat(chatId: Long) = chatDao.delete(chatId)

    suspend fun createGroup(title: String, memberIds: List<Long>): RpcOutcome<ChatEntity> {
        val params = buildJsonObject {
            put("title", title)
            put("member_ids", kotlinx.serialization.json.JsonArray(memberIds.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
        // v3 chats.createGroup 成功通常只返回 {}；随后刷新会话列表定位新群
        return when (val res = rpc.callRaw("chats.createGroup", params)) {
            is RpcOutcome.Ok -> {
                val raw = res.value
                val chatObj = raw["chat"] as? kotlinx.serialization.json.JsonObject
                val returned = chatObj?.let {
                    runCatching {
                        com.oldchat.material.core.AppJson.decodeFromJsonElement(DialogDto.serializer(), it)
                    }.getOrNull()
                }
                if (returned != null && returned.chatId > 0) {
                    val entity = returned.toEntity(chatDao.get(returned.chatId))
                    chatDao.upsert(entity)
                    return RpcOutcome.Ok(entity)
                }
                val refreshed = syncDialogs()
                val candidates = when (refreshed) {
                    is RpcOutcome.Ok -> refreshed.value
                    is RpcOutcome.Err -> chatDao.observeAll().let { emptyList() }
                }
                val dto = candidates.filter { it.type == 2 && it.title == title }.maxByOrNull { it.chatId }
                    ?: candidates.filter { it.type == 2 }.maxByOrNull { it.activityMs }
                if (dto != null) {
                    val entity = dto.toEntity(chatDao.get(dto.chatId))
                    chatDao.upsert(entity)
                    RpcOutcome.Ok(entity)
                } else {
                    RpcOutcome.Err(com.oldchat.material.core.rpc.OcError.Method("GROUP_CREATED_NOT_FOUND"))
                }
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun leaveGroup(chatId: Long): RpcOutcome<Unit> {
        val params = buildJsonObject { put("chat_id", chatId) }
        return when (val res = rpc.call("chats.leave", params, OkResult.serializer())) {
            is RpcOutcome.Ok -> {
                chatDao.delete(chatId)
                RpcOutcome.Ok(Unit)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun joinGroup(chatId: Long, reason: String = ""): RpcOutcome<OkResult> {
        val params = buildJsonObject {
            put("chat_id", chatId)
            put("reason", reason)
        }
        return rpc.call("chats.join", params, OkResult.serializer())
    }

    suspend fun onlineCount(chatId: Long): RpcOutcome<Int> {
        val params = buildJsonObject { put("chat_id", chatId) }
        return when (val res = rpc.call("chat.onlineCount", params, com.oldchat.material.core.model.OnlineCountResult.serializer())) {
            is RpcOutcome.Ok -> RpcOutcome.Ok(res.value.online)
            is RpcOutcome.Err -> res
        }
    }

    suspend fun putMeta(key: String, value: String) = kvDao.put(KvMetaEntity(key, value))

    companion object {
        const val KEY_SERVER_MS = "dialogs_server_ms"
    }
}
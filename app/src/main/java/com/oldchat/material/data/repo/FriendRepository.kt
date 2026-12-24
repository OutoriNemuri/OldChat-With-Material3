package com.oldchat.material.data.repo

import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.FriendItem
import com.oldchat.material.core.model.FriendRequestItem
import com.oldchat.material.core.model.FriendsResult
import com.oldchat.material.core.model.OkResult
import com.oldchat.material.core.model.RequestIdResult
import com.oldchat.material.core.model.RequestsResult
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.KvDao
import com.oldchat.material.data.db.KvMetaEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class FriendRepository(
    private val kvDao: KvDao,
    private val rpc: RpcClient,
    private val userRepo: UserRepository,
) {
    private val _friends = MutableStateFlow<List<FriendItem>>(emptyList())
    val friends: StateFlow<List<FriendItem>> = _friends

    private val _requests = MutableStateFlow<List<FriendRequestItem>>(emptyList())
    val requests: StateFlow<List<FriendRequestItem>> = _requests

    private var loaded = false

    /** 从本地缓存恢复（冷启动直接可用） */
    suspend fun ensureLoaded() {
        if (loaded) return
        loaded = true
        kvDao.get(KEY_FRIENDS)?.let { json ->
            runCatching { AppJson.decodeFromString<List<FriendItem>>(json) }.getOrNull()?.let { _friends.value = it }
        }
        kvDao.get(KEY_REQUESTS)?.let { json ->
            runCatching { AppJson.decodeFromString<List<FriendRequestItem>>(json) }.getOrNull()?.let { _requests.value = it }
        }
    }

    suspend fun refreshFriends(): RpcOutcome<Unit> {
        val res = rpc.call("friends.list", RpcClient.empty(), FriendsResult.serializer())
        if (res is RpcOutcome.Ok) {
            val list = res.value.friends.orEmpty().map { it.normalized() }
            _friends.value = list
            userRepo.upsertUsers(list.map { it.user })
            kvDao.put(KvMetaEntity(KEY_FRIENDS, AppJson.encodeToString(list)))
            return RpcOutcome.Ok(Unit)
        }
        return res as RpcOutcome.Err
    }

    suspend fun refreshRequests(): RpcOutcome<Unit> {
        val res = rpc.call("friends.requests", RpcClient.empty(), RequestsResult.serializer())
        if (res is RpcOutcome.Ok) {
            val list = res.value.requests.orEmpty().map { it.normalized() }
            _requests.value = list
            userRepo.upsertUsers(list.map { it.fromUser })
            kvDao.put(KvMetaEntity(KEY_REQUESTS, AppJson.encodeToString(list)))
            return RpcOutcome.Ok(Unit)
        }
        return res as RpcOutcome.Err
    }

    suspend fun sendRequest(toUserId: Long): RpcOutcome<Long> {
        val params = buildJsonObject { put("to_user_id", toUserId) }
        return when (val res = rpc.call("friends.request", params, RequestIdResult.serializer())) {
            is RpcOutcome.Ok -> RpcOutcome.Ok(res.value.requestId)
            is RpcOutcome.Err -> res
        }
    }

    suspend fun respond(requestId: Long, accept: Boolean): RpcOutcome<Long> {
        val params = buildJsonObject {
            put("request_id", requestId)
            put("accept", accept)
        }
        return when (val res = rpc.call("friends.respond", params, OkResult.serializer())) {
            is RpcOutcome.Ok -> {
                _requests.value = _requests.value.map { if (it.id == requestId) it.copy(status = if (accept) 1 else 2) else it }
                kvDao.put(KvMetaEntity(KEY_REQUESTS, AppJson.encodeToString(_requests.value)))
                refreshFriends()
                RpcOutcome.Ok(res.value.chatId)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun remark(friendUserId: Long, remark: String): RpcOutcome<Unit> {
        val params = buildJsonObject {
            put("friend_user_id", friendUserId)
            put("remark", remark)
        }
        return when (val res = rpc.call("friends.remark", params, OkResult.serializer())) {
            is RpcOutcome.Ok -> {
                _friends.value = _friends.value.map { if (it.user.userId == friendUserId) it.copy(remark = remark) else it }
                kvDao.put(KvMetaEntity(KEY_FRIENDS, AppJson.encodeToString(_friends.value)))
                RpcOutcome.Ok(Unit)
            }
            is RpcOutcome.Err -> res
        }
    }

    companion object {
        private const val KEY_FRIENDS = "friends_cache"
        private const val KEY_REQUESTS = "friend_requests_cache"
    }
}
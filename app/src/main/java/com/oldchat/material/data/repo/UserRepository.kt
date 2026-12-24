package com.oldchat.material.data.repo

import com.oldchat.material.core.model.MeResult
import com.oldchat.material.core.model.ProfileResult
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.model.UserResult
import com.oldchat.material.core.model.UsersResult
import com.oldchat.material.core.rpc.OcError
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.data.db.UserDao
import com.oldchat.material.data.db.UserEntity
import com.oldchat.material.data.db.UserVersionRow
import com.oldchat.material.data.toEntity
import com.oldchat.material.data.toPublicUser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class UserRepository(
    private val userDao: UserDao,
    private val rpc: RpcClient,
    private val session: SessionStore,
) {

    fun observeAll(): Flow<List<PublicUser>> = userDao.observeAll().map { list -> list.map(UserEntity::toPublicUser) }

    suspend fun getLocal(userId: Long): PublicUser? = userDao.getById(userId)?.toPublicUser()

    suspend fun cachedVersions(): Map<Long, Int> = userDao.versions().associate { it.userId to it.profileVer }

    suspend fun upsertUsers(users: List<PublicUser>) {
        if (users.isEmpty()) return
        val now = System.currentTimeMillis()
        userDao.upsertAll(users.filter { it.userId > 0 }.map { it.toEntity(now) })
        // 当前登录用户的信息也同步到会话快照
        val meId = session.userId
        users.firstOrNull { it.userId == meId }?.let { session.updateUser(it) }
    }

    /** 只请求本地缺失的用户（v3 users.get 单次 ids ≤ 50，不再传 known_vers） */
    suspend fun ensureUsers(ids: Collection<Long>): RpcOutcome<Unit> {
        val need = ids.filter { it > 0 }.distinct()
        if (need.isEmpty()) return RpcOutcome.Ok(Unit)
        val existing = userDao.getByIds(need).associateBy { it.userId }
        val missing = need.filter { it !in existing }
        if (missing.isEmpty()) return RpcOutcome.Ok(Unit)
        for (chunk in missing.chunked(50)) {
            val params = buildJsonObject { putJsonArray("ids") { chunk.forEach { add(it) } } }
            when (val res = rpc.call("users.get", params, UsersResult.serializer())) {
                is RpcOutcome.Ok -> upsertUsers(res.value.all)
                is RpcOutcome.Err -> return res
            }
        }
        return RpcOutcome.Ok(Unit)
    }

    /** 强制刷新指定用户（忽略本地缓存，v3 单次 ids ≤ 50） */
    suspend fun refreshUsers(ids: Collection<Long>): RpcOutcome<List<PublicUser>> {
        val need = ids.filter { it > 0 }.distinct()
        if (need.isEmpty()) return RpcOutcome.Ok(emptyList())
        val all = mutableListOf<PublicUser>()
        for (chunk in need.chunked(50)) {
            val params = buildJsonObject { putJsonArray("ids") { chunk.forEach { add(it) } } }
            when (val res = rpc.call("users.get", params, UsersResult.serializer())) {
                is RpcOutcome.Ok -> {
                    val users = res.value.all
                    upsertUsers(users)
                    all += users
                }
                is RpcOutcome.Err -> return res
            }
        }
        return RpcOutcome.Ok(all)
    }

    suspend fun refreshMe(): RpcOutcome<PublicUser> {
        return when (val res = rpc.call("users.me", RpcClient.empty(), MeResult.serializer())) {
            is RpcOutcome.Ok -> {
                val user = res.value.user
                if (user.userId > 0) {
                    upsertUsers(listOf(user))
                    session.updateUser(user)
                }
                RpcOutcome.Ok(user)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun findUser(q: String): RpcOutcome<PublicUser> {
        val params = buildJsonObject { put("q", q) }
        return when (val res = rpc.call("users.find", params, UserResult.serializer())) {
            is RpcOutcome.Ok -> {
                upsertUsers(listOf(res.value.user))
                RpcOutcome.Ok(res.value.user)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun profile(userId: Long): RpcOutcome<ProfileResult> {
        val params = buildJsonObject { put("user_id", userId) }
        return when (val res = rpc.call("users.profile", params, ProfileResult.serializer())) {
            is RpcOutcome.Ok -> {
                upsertUsers(listOf(res.value.user))
                RpcOutcome.Ok(res.value)
            }
            is RpcOutcome.Err -> res
        }
    }

    fun versionsFlow(): Flow<List<UserVersionRow>> = userDao.observeAll().let { flow ->
        flow.map { _ -> emptyList() } // 占位：版本表只用于本地查询
    }
}
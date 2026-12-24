package com.oldchat.material.data.repo

import com.oldchat.material.core.model.CommentResult
import com.oldchat.material.core.model.LikeResult
import com.oldchat.material.core.model.MomentCommentDto
import com.oldchat.material.core.model.MomentDto
import com.oldchat.material.core.model.MomentResult
import com.oldchat.material.core.model.MomentsResult
import com.oldchat.material.core.model.OkResult
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.MomentDao
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.data.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

class MomentRepository(
    private val momentDao: MomentDao,
    private val rpc: RpcClient,
    private val userRepo: UserRepository,
    private val session: SessionStore,
) {
    fun observeMoments(): Flow<List<MomentEntity>> = momentDao.observeAll()
    fun observeComments(momentId: Long) = momentDao.observeComments(momentId)

    suspend fun getMoment(id: Long): MomentEntity? = momentDao.get(id)

    suspend fun refreshFeed(scope: String = "friends", beforeId: Long = 0, limit: Int = 20): RpcOutcome<Boolean> {
        val params = buildJsonObject {
            put("before_id", beforeId)
            put("limit", limit)
            put("scope", scope)
        }
        return handleFeed(rpc.call("moments.feed", params, MomentsResult.serializer()))
    }

    suspend fun refreshUser(userId: Long, beforeId: Long = 0, limit: Int = 20): RpcOutcome<Boolean> {
        val params = buildJsonObject {
            put("user_id", userId)
            put("before_id", beforeId)
            put("limit", limit)
        }
        return handleFeed(rpc.call("moments.user", params, MomentsResult.serializer()))
    }

    private suspend fun handleFeed(res: RpcOutcome<MomentsResult>): RpcOutcome<Boolean> {
        if (res is RpcOutcome.Ok) {
            val value = res.value
            val moments = value.moments.orEmpty()
            userRepo.upsertUsers(moments.map { it.author })
            if (moments.isNotEmpty()) {
                momentDao.upsertAll(moments.map { it.toEntity() })
                for (m in moments) {
                    val comments = m.comments.orEmpty()
                    if (comments.isNotEmpty()) {
                        userRepo.upsertUsers(comments.map { c ->
                            if (c.author.userId > 0) c.author else PublicUser(userId = c.userId, nickname = c.authorName)
                        }.filter { it.userId > 0 })
                        comments.forEach { momentDao.upsertComment(it.toEntity().copy(momentId = m.id)) }
                    }
                }
            }
            return RpcOutcome.Ok(value.hasMore)
        }
        return res as RpcOutcome.Err
    }

    suspend fun create(
        body: String,
        mediaIds: List<Long> = emptyList(),
        location: String = "",
        visibility: Int = 0,
    ): RpcOutcome<MomentDto> {
        val params = buildJsonObject {
            put("body", body)
            put("media_ids", JsonArray(mediaIds.map { JsonPrimitive(it) }))
            put("media_urls", JsonArray(emptyList()))
            put("location", location)
            put("visibility", visibility)
        }
        // v3 成功只返回 {}；随后刷新 feed，不依赖 create 回包
        return when (val res = rpc.callRaw("moments.create", params)) {
            is RpcOutcome.Ok -> {
                val raw = res.value
                val obj = (raw["moment"] as? JsonObject)?.takeIf { it["id"]?.jsonPrimitive?.contentOrNull != null }
                    ?: raw.takeIf { it["id"]?.jsonPrimitive?.contentOrNull != null }
                val parsed = obj?.let {
                    runCatching { com.oldchat.material.core.AppJson.decodeFromJsonElement(MomentDto.serializer(), it) }.getOrNull()
                }
                if (parsed != null && parsed.id > 0) {
                    userRepo.upsertUsers(listOf(parsed.author))
                    momentDao.upsert(parsed.toEntity())
                    RpcOutcome.Ok(parsed)
                } else {
                    runCatching { refreshFeed("friends") }
                    val me = userRepo.getLocal(session.userId)
                    RpcOutcome.Ok(
                        MomentDto(
                            body = body,
                            author = me ?: PublicUser(userId = session.userId),
                            mediaIds = mediaIds,
                            location = location,
                            visibility = visibility,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun like(momentId: Long): RpcOutcome<LikeResult> {
        val params = buildJsonObject { put("moment_id", momentId) }
        // v3 成功只返回 {}；客户端需自行翻转本地 liked 与计数
        return when (val res = rpc.callRaw("moments.like", params)) {
            is RpcOutcome.Ok -> {
                val old = momentDao.get(momentId)
                val raw = res.value
                val parsedLiked = (raw["liked"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
                val parsedCount = raw["like_count"]?.jsonPrimitive?.longOrNull?.toInt()
                    ?: raw["likeCount"]?.jsonPrimitive?.longOrNull?.toInt()
                val newLiked = parsedLiked ?: !(old?.liked ?: false)
                val newCount = parsedCount ?: run {
                    val base = old?.likeCount ?: 0
                    (base + if (newLiked) 1 else -1).coerceAtLeast(0)
                }
                if (old != null) momentDao.updateLike(momentId, newLiked, newCount)
                RpcOutcome.Ok(LikeResult(liked = newLiked, likeCount = newCount))
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun comment(momentId: Long, body: String, replyToUserId: Long = 0): RpcOutcome<MomentCommentDto> {
        val params = buildJsonObject {
            put("moment_id", momentId)
            put("reply_to_user_id", replyToUserId)
            put("body", body)
        }
        // v3 成功只返回 {}；客户端刷新或本地插入
        return when (val res = rpc.callRaw("moments.comment", params)) {
            is RpcOutcome.Ok -> {
                val raw = res.value
                val obj = (raw["comment"] as? JsonObject)?.takeIf { it["id"]?.jsonPrimitive?.contentOrNull != null }
                    ?: raw.takeIf { it["id"]?.jsonPrimitive?.contentOrNull != null }
                val parsed = obj?.let {
                    runCatching { com.oldchat.material.core.AppJson.decodeFromJsonElement(MomentCommentDto.serializer(), it) }.getOrNull()
                }
                if (parsed != null && parsed.id > 0) {
                    userRepo.upsertUsers(listOf(parsed.author))
                    momentDao.upsertComment(parsed.toEntity().copy(momentId = momentId))
                    val moment = momentDao.get(momentId)
                    if (moment != null) momentDao.updateCommentCount(momentId, moment.commentCount + 1)
                    return RpcOutcome.Ok(parsed)
                }
                val me = userRepo.getLocal(session.userId) ?: PublicUser(userId = session.userId)
                val now = System.currentTimeMillis()
                val local = MomentCommentDto(
                    id = now,
                    momentId = momentId,
                    author = me,
                    replyToUserId = replyToUserId,
                    body = body,
                    createdAt = now,
                )
                momentDao.upsertComment(local.toEntity().copy(momentId = momentId))
                val moment = momentDao.get(momentId)
                if (moment != null) momentDao.updateCommentCount(momentId, moment.commentCount + 1)
                RpcOutcome.Ok(local)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun delete(momentId: Long): RpcOutcome<Unit> {
        val params = buildJsonObject { put("moment_id", momentId) }
        return when (val res = rpc.call("moments.delete", params, com.oldchat.material.core.model.OkResult.serializer())) {
            is RpcOutcome.Ok -> {
                momentDao.delete(momentId)
                RpcOutcome.Ok(Unit)
            }
            is RpcOutcome.Err -> res
        }
    }
}
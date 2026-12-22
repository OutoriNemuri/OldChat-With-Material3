package com.oldchat.material.data.repo

import com.oldchat.material.core.model.CommentResult
import com.oldchat.material.core.model.LikeResult
import com.oldchat.material.core.model.MomentCommentDto
import com.oldchat.material.core.model.MomentDto
import com.oldchat.material.core.model.MomentResult
import com.oldchat.material.core.model.MomentsResult
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.db.MomentDao
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.data.toEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MomentRepository(
    private val momentDao: MomentDao,
    private val rpc: RpcClient,
    private val userRepo: UserRepository,
) {
    fun observeMoments(): Flow<List<MomentEntity>> = momentDao.observeAll()
    fun observeComments(momentId: Long) = momentDao.observeComments(momentId)

    suspend fun getMoment(id: Long): MomentEntity? = momentDao.get(id)

    suspend fun refreshFeed(scope: String = "", beforeId: Long = 0, limit: Int = 20): RpcOutcome<Boolean> {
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
                        userRepo.upsertUsers(comments.map { it.author })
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
        return when (val res = rpc.call("moments.create", params, MomentResult.serializer())) {
            is RpcOutcome.Ok -> {
                val moment = res.value.moment
                if (moment.id > 0) {
                    userRepo.upsertUsers(listOf(moment.author))
                    momentDao.upsert(moment.toEntity())
                }
                RpcOutcome.Ok(moment)
            }
            is RpcOutcome.Err -> res
        }
    }

    suspend fun like(momentId: Long): RpcOutcome<LikeResult> {
        val params = buildJsonObject { put("moment_id", momentId) }
        return when (val res = rpc.call("moments.like", params, LikeResult.serializer())) {
            is RpcOutcome.Ok -> {
                momentDao.updateLike(momentId, res.value.liked, res.value.likeCount)
                RpcOutcome.Ok(res.value)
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
        return when (val res = rpc.call("moments.comment", params, CommentResult.serializer())) {
            is RpcOutcome.Ok -> {
                val c = res.value.comment
                if (c.id > 0) {
                    userRepo.upsertUsers(listOf(c.author))
                    momentDao.upsertComment(c.toEntity().copy(momentId = momentId))
                    val moment = momentDao.get(momentId)
                    if (moment != null) momentDao.updateCommentCount(momentId, moment.commentCount + 1)
                }
                RpcOutcome.Ok(c)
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
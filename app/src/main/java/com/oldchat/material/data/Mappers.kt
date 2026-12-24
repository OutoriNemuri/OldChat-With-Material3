package com.oldchat.material.data

import com.oldchat.material.core.model.DialogDto
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.MomentCommentDto
import com.oldchat.material.core.model.MomentDto
import com.oldchat.material.core.model.PublicChatMember
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.ChatMemberEntity
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.data.db.MomentCommentEntity
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.data.db.UserEntity
import com.oldchat.material.core.AppJson
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

fun PublicUser.toEntity(now: Long = System.currentTimeMillis()) = UserEntity(
    userId = userId,
    username = username,
    uidCode = uidCode,
    nickname = nickname,
    avatarMediaId = avatarMediaId,
    avatarUrl = avatarUrl,
    coverUrl = coverUrl,
    bio = bio,
    title = title,
    titleColor = titleColor,
    badge = badge,
    reputationScore = reputationScore,
    profileVer = profileVer,
    updatedAtMs = now,
)

fun UserEntity.toPublicUser() = PublicUser(
    userId = userId,
    username = username,
    uidCode = uidCode,
    nickname = nickname,
    avatarMediaId = avatarMediaId,
    avatarUrl = avatarUrl,
    coverUrl = coverUrl,
    bio = bio,
    title = title,
    titleColor = titleColor,
    badge = badge,
    reputationScore = reputationScore,
    profileVer = profileVer,
)

fun DialogDto.toEntity(existing: ChatEntity? = null): ChatEntity {
    val extTitle = ext?.get("title")?.jsonPrimitive?.contentOrNull
    val extAvatar = ext?.get("avatar_url")?.jsonPrimitive?.contentOrNull
    val extAnnouncement = ext?.get("announcement")?.jsonPrimitive?.contentOrNull
    val extOfficial = ext?.get("is_official")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    val extAnnouncementMode = ext?.get("announcement_mode")?.jsonPrimitive?.contentOrNull
    val extAnnouncementUpdated = ext?.get("announcement_updated_at")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
    val extGlobalMute = ext?.get("global_mute")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    val extJoinApproval = ext?.get("join_approval")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    val extDiscoverable = ext?.get("discoverable")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    val extMuted = ext?.get("muted")?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull()
    return ChatEntity(
        chatId = chatId,
        type = if (type == 0) existing?.type ?: 1 else type,
        topSeq = topSeq,
        readSeq = maxOf(readSeq, if (chatId == existing?.chatId) existing.readSeq else 0),
        outboxReadSeq = maxOf(outboxReadSeq, if (chatId == existing?.chatId) existing.outboxReadSeq else 0),
        unread = unread,
        mentions = mentions,
        activityMs = if (activityMs > 0) activityMs else existing?.activityMs ?: 0,
        lastPreview = lastPreview,
        title = title.ifBlank { extTitle ?: existing?.title.orEmpty() },
        avatarMediaId = avatarMediaId ?: existing?.avatarMediaId,
        avatarUrl = avatarUrl.ifBlank { extAvatar ?: existing?.avatarUrl.orEmpty() },
        peerUserId = if (peerUserId > 0) peerUserId else existing?.peerUserId ?: 0,
        pinned = pinned,
        muted = muted || extMuted == true,
        muteUntil = maxOf(muteUntil, mutedUntil),
        folded = folded,
        role = if (role > 0) role else existing?.role ?: 1,
        groupNick = groupNick.ifBlank { existing?.groupNick.orEmpty() },
        announcement = announcement.ifBlank { extAnnouncement ?: existing?.announcement.orEmpty() },
        announcementMode = announcementMode.ifBlank { extAnnouncementMode ?: existing?.announcementMode.orEmpty() },
        announcementUpdatedAt = if (announcementUpdatedAt > 0) announcementUpdatedAt else (extAnnouncementUpdated ?: existing?.announcementUpdatedAt ?: 0),
        membersVer = if (membersVer > 0) membersVer else existing?.membersVer ?: 0,
        memberCount = if (memberCount > 0) memberCount else existing?.memberCount ?: 0,
        globalMute = globalMute || extGlobalMute == true,
        joinApproval = joinApproval || extJoinApproval == true,
        isOfficial = isOfficial || (extOfficial == true) || existing?.isOfficial == true,
        left = existing?.left ?: false,
        officialQuotaLimit = existing?.officialQuotaLimit ?: 0,
        officialQuotaUsed = existing?.officialQuotaUsed ?: 0,
        officialQuotaRemaining = existing?.officialQuotaRemaining ?: -1,
        officialQuotaDayKey = existing?.officialQuotaDayKey.orEmpty(),
    )
}

fun MessageDto.toEntity(state: Int = 0): MessageEntity {
    val dto = normalized()
    return MessageEntity(
        chatId = dto.chatId,
        seq = dto.seq,
        senderId = dto.senderId,
        randomId = dto.randomId,
        type = dto.type,
        body = dto.body,
        mediaId = dto.mediaId,
        replySeq = dto.replySeq,
        editVer = dto.editVer,
        deleted = dto.deleted,
        extJson = dto.ext?.toString(),
        createdAt = dto.createdAt,
        state = state,
    )
}

fun PublicChatMember.toEntity(chatId: Long, profileVer: Int = 0) = ChatMemberEntity(
    chatId = chatId,
    userId = userId,
    role = role,
    groupNick = groupNick,
    groupTitle = groupTitle,
    memberVer = memberVer,
    left = left,
    profileVer = profileVer,
)

fun MomentDto.toEntity(): MomentEntity = MomentEntity(
    id = id,
    authorId = author.userId,
    authorJson = AppJson.encodeToString(author),
    body = body,
    mediaIdsJson = AppJson.encodeToString(mediaIds.orEmpty()),
    location = location,
    visibility = visibility,
    likeCount = likeCount,
    commentCount = commentCount,
    liked = liked,
    createdAt = createdAt,
)

fun MomentEntity.author() = runCatching { AppJson.decodeFromString<PublicUser>(authorJson) }.getOrDefault(PublicUser(userId = authorId))

fun MomentEntity.mediaIds(): List<Long> = runCatching { AppJson.decodeFromString<List<Long>>(mediaIdsJson) }.getOrDefault(emptyList())

fun MomentCommentDto.toEntity(): MomentCommentEntity {
    val effectiveAuthor = if (author.userId > 0) author else PublicUser(
        userId = userId,
        nickname = authorName,
    )
    return MomentCommentEntity(
        momentId = momentId,
        id = id,
        authorId = effectiveAuthor.userId,
        authorJson = AppJson.encodeToString(effectiveAuthor),
        replyToUserId = replyToUserId,
        body = body,
        createdAt = createdAt,
    )
}

fun MomentCommentEntity.author() = runCatching { AppJson.decodeFromString<PublicUser>(authorJson) }.getOrDefault(PublicUser(userId = authorId))

@Suppress("unused")
private fun unusedJsonObjectHelper(o: JsonObject) = o
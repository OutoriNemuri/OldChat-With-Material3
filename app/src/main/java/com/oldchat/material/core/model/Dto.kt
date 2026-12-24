package com.oldchat.material.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// ---------- 用户 ----------

@Serializable
data class PublicUser(
    @SerialName("user_id") val userId: Long = 0,
    val username: String = "",
    @SerialName("uid_code") val uidCode: String = "",
    val nickname: String = "",
    @SerialName("avatar_media_id") val avatarMediaId: Long? = null,
    @SerialName("avatar_url") val avatarUrl: String = "",
    @SerialName("cover_url") val coverUrl: String = "",
    val bio: String = "",
    val title: String = "",
    @SerialName("title_color") val titleColor: String = "",
    val badge: String = "",
    @SerialName("reputation_score") val reputationScore: Int = 0,
    @SerialName("profile_ver") val profileVer: Int = 0,
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("presence_status") val presenceStatus: String = "",
    @SerialName("presence_text") val presenceText: String = "",
) {
    val displayName: String get() = nickname.ifBlank { username.ifBlank { "用户 $userId" } }
}

@Serializable
data class TitleDto(
    val id: Int = 0,
    @SerialName("title_id") val titleId: String = "",
    val name: String = "",
    val color: String = "",
)

@Serializable
data class LoginResult(
    val token: String = "",
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("device_id") val deviceId: Long = 0,
    val user: PublicUser = PublicUser(),
    val email: String = "",
    val coins: Int = 0,
    val pts: Long = 0,
    @SerialName("auto_accept_group_invite") val autoAcceptGroupInvite: Boolean = false,
    @SerialName("checked_in_today") val checkedInToday: Boolean = false,
    @SerialName("checkin_streak") val checkinStreak: Int = 0,
    @SerialName("checkin_days") val checkinDays: JsonElement? = null,
    @SerialName("show_checkin_streak") val showCheckinStreak: Boolean = false,
    @SerialName("scratch_remaining") val scratchRemaining: Int = 0,
    val reviewer: Boolean = false,
) {
    val effectiveToken: String get() = token.ifBlank { accessToken }
}

@Serializable
data class MeResult(
    val user: PublicUser = PublicUser(),
    val email: String = "",
    val coins: Int = 0,
    val pts: Long = 0,
    @SerialName("muted_until") val mutedUntil: Long = 0,
    @SerialName("mute_reason") val muteReason: String = "",
    @SerialName("auto_accept_group_invite") val autoAcceptGroupInvite: Boolean = false,
    @SerialName("checked_in_today") val checkedInToday: Boolean = false,
    @SerialName("checkin_streak") val checkinStreak: Int = 0,
    @SerialName("checkin_days") val checkinDays: JsonElement? = null,
)

@Serializable
data class UsersResult(
    val users: List<PublicUser>? = null,
    /** v3 部分接口兼容 members 键 */
    val members: List<PublicUser>? = null,
) {
    val all: List<PublicUser> get() = users ?: members.orEmpty()
}

@Serializable
data class UserResult(val user: PublicUser = PublicUser())

@Serializable
data class ProfileResult(
    val user: PublicUser = PublicUser(),
    @SerialName("is_friend") val isFriend: Boolean = false,
    @SerialName("is_blocked") val isBlocked: Boolean = false,
    val coins: Int = 0,
    @SerialName("reputation_score") val reputationScore: Int = 0,
    val titles: List<TitleDto>? = null,
)

// ---------- 好友 ----------

@Serializable
data class FriendItem(
    val user: PublicUser = PublicUser(),
    @SerialName("chat_id") val chatId: Long = 0,
    @SerialName("peer_user_id") val peerUserId: Long = 0,
    val remark: String = "",
    @SerialName("remark_name") val remarkName: String = "",
    @SerialName("is_online") val isOnline: Boolean = false,
    @SerialName("presence_status") val presenceStatus: String = "",
    @SerialName("presence_text") val presenceText: String = "",
    val uid: Long = 0,
    val ncuid: Long = 0,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("user_title") val userTitle: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
) {
    /** 兼容 v3 的嵌套 user 与扁平字段两种返回 */
    fun normalized(): FriendItem {
        val uidValue = user.userId.takeIf { it > 0 } ?: peerUserId.takeIf { it > 0 } ?: uid.takeIf { it > 0 } ?: ncuid
        val name = displayName.ifBlank { user.nickname }
        val merged = user.copy(
            userId = uidValue,
            nickname = user.nickname.ifBlank { name },
            title = user.title.ifBlank { userTitle },
            avatarUrl = user.avatarUrl.ifBlank { avatarUrl },
            isOnline = user.isOnline || isOnline || presenceStatus == "online",
            presenceStatus = user.presenceStatus.ifBlank { presenceStatus },
            presenceText = user.presenceText.ifBlank { presenceText },
        )
        return copy(
            user = merged,
            peerUserId = if (peerUserId > 0) peerUserId else uidValue,
            remark = remark.ifBlank { remarkName },
            isOnline = merged.isOnline,
        )
    }
}

@Serializable
data class FriendsResult(val friends: List<FriendItem>? = null)

@Serializable
data class FriendRequestItem(
    val id: Long = 0,
    @SerialName("from_user") val fromUser: PublicUser = PublicUser(),
    val status: Int = 0,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("from_uid") val fromUid: Long = 0,
    @SerialName("from_ncuid") val fromNcuid: Long = 0,
    @SerialName("from_display_name") val fromDisplayName: String = "",
    @SerialName("from_username") val fromUsername: String = "",
    @SerialName("from_title") val fromTitle: String = "",
    @SerialName("avatar_url") val avatarUrl: String = "",
) {
    fun normalized(): FriendRequestItem {
        val uidValue = fromUser.userId.takeIf { it > 0 } ?: fromUid.takeIf { it > 0 } ?: fromNcuid
        val merged = fromUser.copy(
            userId = uidValue,
            username = fromUser.username.ifBlank { fromUsername },
            nickname = fromUser.nickname.ifBlank { fromDisplayName },
            title = fromUser.title.ifBlank { fromTitle },
            avatarUrl = fromUser.avatarUrl.ifBlank { avatarUrl },
        )
        return copy(fromUser = merged)
    }
}

@Serializable
data class RequestsResult(val requests: List<FriendRequestItem>? = null)

@Serializable
data class RequestIdResult(@SerialName("request_id") val requestId: Long = 0)

@Serializable
data class OkResult(val ok: Boolean = false, @SerialName("chat_id") val chatId: Long = 0)

// ---------- 会话 / 群 ----------

@Serializable
data class OfficialQuota(
    val limit: Int = 0,
    val used: Int = 0,
    val remaining: Int = 0,
    @SerialName("day_key") val dayKey: String = "",
)

@Serializable
data class DialogDto(
    @SerialName("chat_id") val chatId: Long = 0,
    val type: Int = 1,
    @SerialName("top_seq") val topSeq: Long = 0,
    @SerialName("read_seq") val readSeq: Long = 0,
    @SerialName("outbox_read_seq") val outboxReadSeq: Long = 0,
    val unread: Int = 0,
    val mentions: Int = 0,
    @SerialName("activity_ms") val activityMs: Long = 0,
    @SerialName("last_preview") val lastPreview: String = "",
    val title: String = "",
    @SerialName("avatar_media_id") val avatarMediaId: Long? = null,
    @SerialName("avatar_url") val avatarUrl: String = "",
    val pinned: Boolean = false,
    val muted: Boolean = false,
    @SerialName("mute_until") val muteUntil: Long = 0,
    @SerialName("muted_until") val mutedUntil: Long = 0,
    val folded: Boolean = false,
    val role: Int = 1,
    @SerialName("group_nick") val groupNick: String = "",
    val announcement: String = "",
    @SerialName("announcement_mode") val announcementMode: String = "",
    @SerialName("announcement_updated_at") val announcementUpdatedAt: Long = 0,
    @SerialName("global_mute") val globalMute: Boolean = false,
    @SerialName("join_approval") val joinApproval: Boolean = false,
    @SerialName("is_official") val isOfficial: Boolean = false,
    @SerialName("members_ver") val membersVer: Int = 0,
    @SerialName("member_count") val memberCount: Int = 0,
    @SerialName("peer_user_id") val peerUserId: Long = 0,
    val ext: JsonObject? = null,
)

@Serializable
data class DialogsResult(
    val dialogs: List<DialogDto>? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("server_ms") val serverMs: Long = 0,
)

@Serializable
data class PublicChatMember(
    @SerialName("user_id") val userId: Long = 0,
    val role: Int = 1,
    @SerialName("member_ver") val memberVer: Int = 0,
    val left: Boolean = false,
    @SerialName("group_nick") val groupNick: String = "",
    @SerialName("group_title") val groupTitle: String = "",
    @SerialName("ban_until") val banUntil: Long = 0,
)

@Serializable
data class ChatInfoResult(
    val chat: DialogDto = DialogDto(),
    @SerialName("my_role") val myRole: Int = 0,
    @SerialName("my_member") val myMember: PublicChatMember? = null,
    @SerialName("pending_join_count") val pendingJoinCount: Int = 0,
    @SerialName("official_quota") val officialQuota: OfficialQuota? = null,
)

@Serializable
data class OpenDirectResult(val chat: DialogDto = DialogDto(), val created: Boolean = false)

@Serializable
data class MembersDiffResult(
    val members: List<PublicChatMember>? = null,
    val users: List<PublicUser>? = null,
    @SerialName("next_ver") val nextVer: Int = 0,
    val version: Int = 0,
    @SerialName("since_ver") val sinceVer: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
) {
    val effectiveVer: Int get() = nextVer.takeIf { it > 0 } ?: version.takeIf { it > 0 } ?: sinceVer
}

@Serializable
data class OnlineCountResult(val online: Int = 0)

// ---------- 消息 ----------

@Serializable
data class MessageDto(
    @SerialName("chat_id") val chatId: Long = 0,
    val seq: Long = 0,
    @SerialName("sender_id") val senderId: Long = 0,
    @SerialName("random_id") val randomId: Long = 0,
    val type: Int = 1,
    val body: String = "",
    @SerialName("media_id") val mediaId: Long? = null,
    @SerialName("reply_seq") val replySeq: Long? = null,
    @SerialName("edit_ver") val editVer: Int = 0,
    val deleted: Boolean = false,
    val ext: JsonObject? = null,
    @SerialName("created_at") val createdAt: Long = 0,
    // 旧版/兼容字段
    @SerialName("from_uid") val fromUid: Long = 0,
    @SerialName("msg_type") val msgType: Int = 0,
    @SerialName("media_url") val mediaUrl: String = "",
) {
    fun normalized(fallbackChatId: Long = 0): MessageDto = copy(
        chatId = chatId.takeIf { it > 0 } ?: fallbackChatId,
        senderId = senderId.takeIf { it > 0 } ?: fromUid,
        type = if (msgType > 0) msgType else type,
    )
}

@Serializable
data class HistoryResult(
    val messages: List<MessageDto>? = null,
    val users: List<PublicUser>? = null,
    val members: List<PublicChatMember>? = null,
    @SerialName("has_more_before") val hasMoreBefore: Boolean = false,
    @SerialName("has_more_after") val hasMoreAfter: Boolean = false,
    @SerialName("outbox_read_seq") val outboxReadSeq: Long = 0,
)

@Serializable
data class SendResult(
    val seq: Long = 0,
    @SerialName("created_at") val createdAt: Long = 0,
    val deduped: Boolean = false,
    val message: MessageDto? = null,
    @SerialName("official_quota") val officialQuota: OfficialQuota? = null,
)

@Serializable
data class EditResult(val seq: Long = 0, @SerialName("edit_ver") val editVer: Int = 0)

@Serializable
data class DeleteResult(val ok: Boolean = false, @SerialName("is_latest") val isLatest: Boolean = false)

@Serializable
data class ReadResult(@SerialName("read_seq") val readSeq: Long = 0)

// ---------- 同步 ----------

@Serializable
data class GetStateResult(val pts: Long = 0, @SerialName("server_ms") val serverMs: Long = 0)

@Serializable
data class SyncEvent(
    val pts: Long = 0,
    val kind: Int = 0,
    @SerialName("chat_id") val chatId: Long = 0,
    val payload: JsonObject? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class PollResult(
    @SerialName("too_long") val tooLong: Boolean = false,
    val pts: Long = 0,
    @SerialName("server_pts") val serverPts: Long = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    val events: List<SyncEvent>? = null,
)

@Serializable
data class DifferenceResult(
    val pts: Long = 0,
    @SerialName("server_pts") val serverPts: Long = 0,
    val events: List<SyncEvent>? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("too_long") val tooLong: Boolean = false,
)

// ---------- 媒体 ----------

@Serializable
data class MediaCheckResult(
    val exists: Boolean = false,
    @SerialName("media_id") val mediaId: Long = 0,
    @SerialName("media_ref") val mediaRef: String = "",
    val size: Long = 0,
    val mime: String = "",
    val md5: String = "",
    val url: String = "",
)

@Serializable
data class UploadInitResult(
    val exists: Boolean = false,
    @SerialName("media_id") val mediaId: Long = 0,
    @SerialName("upload_id") val uploadId: String = "",
    val mode: String = "",
    @SerialName("upload_method") val uploadMethod: String = "",
    @SerialName("put_url") val putUrl: String = "",
    @SerialName("put_headers") val putHeaders: Map<String, String>? = null,
    @SerialName("expires_at") val expiresAt: Long = 0,
)

@Serializable
data class UploadChunkResult(
    @SerialName("upload_id") val uploadId: String = "",
    @SerialName("next_offset") val nextOffset: Long = 0,
    val offset: Long = 0,
    val uploaded: Long = 0,
)

@Serializable
data class UploadCompleteResult(
    @SerialName("media_id") val mediaId: Long = 0,
    @SerialName("media_ref") val mediaRef: String = "",
    val size: Long = 0,
    val mime: String = "",
    val md5: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val url: String = "",
)

@Serializable
data class MediaUrlItem(
    @SerialName("media_id") val mediaId: Long = 0,
    val kind: String = "",
    @SerialName("used_kind") val usedKind: String = "",
    val url: String = "",
    @SerialName("fallback_url") val fallbackUrl: String = "",
    @SerialName("expires_at") val expiresAt: Long = 0,
    @SerialName("ttl_ms") val ttlMs: Long = 0,
    val err: String = "",
)

@Serializable
data class MediaUrlsResult(val urls: List<MediaUrlItem>? = null)

// ---------- 朋友圈 ----------

@Serializable
data class MomentDto(
    val id: Long = 0,
    val author: PublicUser = PublicUser(),
    val body: String = "",
    @SerialName("media_ids") val mediaIds: List<Long>? = null,
    @SerialName("media_urls") val mediaUrls: List<String>? = null,
    val location: String = "",
    val visibility: Int = 0,
    @SerialName("like_count") val likeCount: Int = 0,
    @SerialName("comment_count") val commentCount: Int = 0,
    val liked: Boolean = false,
    val comments: List<MomentCommentDto>? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class MomentCommentDto(
    val id: Long = 0,
    @SerialName("moment_id") val momentId: Long = 0,
    val author: PublicUser = PublicUser(),
    @SerialName("user_id") val userId: Long = 0,
    @SerialName("author_name") val authorName: String = "",
    @SerialName("reply_to_user_id") val replyToUserId: Long = 0,
    @SerialName("reply_to_name") val replyToName: String = "",
    val body: String = "",
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class MomentsResult(
    val moments: List<MomentDto>? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class MomentResult(val moment: MomentDto = MomentDto())

@Serializable
data class LikeResult(val liked: Boolean = false, @SerialName("like_count") val likeCount: Int = 0)

@Serializable
data class CommentResult(val comment: MomentCommentDto = MomentCommentDto())

// ---------- bootstrap ----------

@Serializable
data class AnnouncementDto(
    val id: String = "",
    val title: String = "",
    val body: String = "",
    val force: Boolean = false,
    val url: String = "",
)

@Serializable
data class UpdateDto(
    @SerialName("version_code") val versionCode: Int = 0,
    @SerialName("version_name") val versionName: String = "",
    val changelog: String = "",
    @SerialName("apk_url") val apkUrl: String = "",
    @SerialName("apk_size") val apkSize: Long = 0,
    val sha256: String = "",
    val force: Boolean = false,
)

@Serializable
data class ServerKeyDto(
    @SerialName("key_id") val keyId: Int = 0,
    @SerialName("public_hex") val publicHex: String = "",
    val active: Boolean = false,
    @SerialName("created_at") val createdAt: Long = 0,
)

@Serializable
data class KeysResult(val keys: List<ServerKeyDto>? = null)

@Serializable
data class BootstrapInfo(
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("backup_urls") val backupUrls: List<String>? = null,
    @SerialName("server_keys") val serverKeys: List<ServerKeyDto>? = null,
    val announcement: AnnouncementDto? = null,
    val update: UpdateDto? = null,
    @SerialName("dev_update") val devUpdate: UpdateDto? = null,
)
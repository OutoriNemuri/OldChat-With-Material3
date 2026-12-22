package com.oldchat.material.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

// ---------------- Entities ----------------

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val userId: Long,
    val username: String,
    val uidCode: String,
    val nickname: String,
    val avatarMediaId: Long?,
    val avatarUrl: String,
    val coverUrl: String,
    val bio: String,
    val title: String,
    val titleColor: String,
    val badge: String,
    val reputationScore: Int,
    val profileVer: Int,
    val updatedAtMs: Long,
)

@Entity(tableName = "chats")
data class ChatEntity(
    @PrimaryKey val chatId: Long,
    val type: Int,
    val topSeq: Long,
    val readSeq: Long,
    val outboxReadSeq: Long,
    val unread: Int,
    val mentions: Int,
    val activityMs: Long,
    val lastPreview: String,
    val title: String,
    val avatarMediaId: Long?,
    val avatarUrl: String,
    val peerUserId: Long,
    val pinned: Boolean,
    val muted: Boolean,
    val muteUntil: Long,
    val folded: Boolean,
    val role: Int,
    val groupNick: String,
    val announcement: String,
    val announcementMode: String,
    val announcementUpdatedAt: Long,
    val membersVer: Int,
    val memberCount: Int,
    val globalMute: Boolean,
    val joinApproval: Boolean,
    val isOfficial: Boolean,
    val left: Boolean = false,
    val officialQuotaLimit: Int = 0,
    val officialQuotaUsed: Int = 0,
    val officialQuotaRemaining: Int = -1,
    val officialQuotaDayKey: String = "",
)

@Entity(tableName = "messages", primaryKeys = ["chatId", "seq"])
data class MessageEntity(
    val chatId: Long,
    /** 服务端 seq；本地待发消息用负数占位（-outbox.id） */
    val seq: Long,
    val senderId: Long,
    val randomId: Long,
    val type: Int,
    val body: String,
    val mediaId: Long?,
    val replySeq: Long?,
    val editVer: Int,
    val deleted: Boolean,
    val extJson: String?,
    val createdAt: Long,
    /** 0 正常 / 1 发送中 / 2 发送失败 / 3 本地删除待同步 */
    val state: Int = 0,
)

@Entity(tableName = "chat_members", primaryKeys = ["chatId", "userId"])
data class ChatMemberEntity(
    val chatId: Long,
    val userId: Long,
    val role: Int,
    val groupNick: String,
    val groupTitle: String,
    val memberVer: Int,
    val left: Boolean,
    val profileVer: Int,
)

@Entity(tableName = "moments")
data class MomentEntity(
    @PrimaryKey val id: Long,
    val authorId: Long,
    val authorJson: String,
    val body: String,
    val mediaIdsJson: String,
    val location: String,
    val visibility: Int,
    val likeCount: Int,
    val commentCount: Int,
    val liked: Boolean,
    val createdAt: Long,
)

@Entity(tableName = "moment_comments", primaryKeys = ["momentId", "id"])
data class MomentCommentEntity(
    val momentId: Long,
    val id: Long,
    val authorId: Long,
    val authorJson: String,
    val replyToUserId: Long,
    val body: String,
    val createdAt: Long,
)

@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** send / edit / delete / upload ... */
    val kind: String,
    val chatId: Long,
    val seqOrNull: Long?,
    val payloadJson: String,
    val randomId: Long?,
    /** pending / sending / sent / failed_permanent */
    val state: String = "pending",
    val attempts: Int = 0,
    val nextRetryAtMs: Long = 0,
    val createdAtMs: Long = 0,
)

@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: Int,
    val payloadJson: String,
    val createdAt: Long,
    val read: Boolean = false,
)

@Entity(tableName = "kv_meta")
data class KvMetaEntity(
    @PrimaryKey val key: String,
    val value: String,
)

@Entity(tableName = "media")
data class MediaEntity(
    /** "mediaId:usedKind" */
    @PrimaryKey val cacheKey: String,
    val mediaId: Long,
    val kind: String,
    val usedKind: String,
    val localPath: String?,
    /** 0 none / 1 ready / 2 failed(负缓存) */
    val state: Int,
    val expiresAt: Long,
    val lastAccessMs: Long,
    val sha256: String = "",
)

// ---------------- DAOs ----------------

data class UserVersionRow(val userId: Long, val profileVer: Int)

@Dao
interface UserDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<UserEntity>)

    @Query("SELECT * FROM users WHERE userId = :userId LIMIT 1")
    suspend fun getById(userId: Long): UserEntity?

    @Query("SELECT * FROM users WHERE userId IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<UserEntity>

    @Query("SELECT userId AS userId, profileVer AS profileVer FROM users")
    suspend fun versions(): List<UserVersionRow>

    @Query("SELECT * FROM users")
    fun observeAll(): Flow<List<UserEntity>>
}

@Dao
interface ChatDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: ChatEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ChatEntity>)

    @Query("SELECT * FROM chats WHERE chatId = :chatId LIMIT 1")
    suspend fun get(chatId: Long): ChatEntity?

    @Query("SELECT * FROM chats WHERE chatId = :chatId LIMIT 1")
    fun observe(chatId: Long): Flow<ChatEntity?>

    @Query("SELECT * FROM chats ORDER BY pinned DESC, activityMs DESC")
    fun observeAll(): Flow<List<ChatEntity>>

    @Query("DELETE FROM chats WHERE chatId = :chatId")
    suspend fun delete(chatId: Long)

    @Query("UPDATE chats SET readSeq = :readSeq, unread = 0, mentions = 0 WHERE chatId = :chatId")
    suspend fun markRead(chatId: Long, readSeq: Long)

    @Query("UPDATE chats SET outboxReadSeq = :seq WHERE chatId = :chatId AND outboxReadSeq < :seq")
    suspend fun updateOutboxRead(chatId: Long, seq: Long)

    @Query("UPDATE chats SET muted = :muted, muteUntil = :muteUntil, folded = :folded WHERE chatId = :chatId")
    suspend fun updateSettings(chatId: Long, muted: Boolean, muteUntil: Long, folded: Boolean)

    @Query("UPDATE chats SET topSeq = :topSeq, lastPreview = :preview, activityMs = :activityMs WHERE chatId = :chatId")
    suspend fun updateTop(chatId: Long, topSeq: Long, preview: String, activityMs: Long)

    @Query("UPDATE chats SET membersVer = :ver, memberCount = :count WHERE chatId = :chatId")
    suspend fun updateMembersMeta(chatId: Long, ver: Int, count: Int)

    @Query("UPDATE chats SET officialQuotaLimit = :limit, officialQuotaUsed = :used, officialQuotaRemaining = :remaining, officialQuotaDayKey = :dayKey WHERE chatId = :chatId")
    suspend fun updateQuota(chatId: Long, limit: Int, used: Int, remaining: Int, dayKey: String)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY seq DESC LIMIT :limit")
    fun observeLatest(chatId: Long, limit: Int): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND seq < :beforeSeq ORDER BY seq DESC LIMIT :limit")
    suspend fun before(chatId: Long, beforeSeq: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND seq > :afterSeq ORDER BY seq ASC LIMIT :limit")
    suspend fun after(chatId: Long, afterSeq: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND seq IN (:seqs)")
    suspend fun bySeqs(chatId: Long, seqs: List<Long>): List<MessageEntity>

    @Query("SELECT MAX(seq) FROM messages WHERE chatId = :chatId AND seq > 0")
    suspend fun maxSeq(chatId: Long): Long?

    @Query("SELECT MIN(seq) FROM messages WHERE chatId = :chatId AND seq > 0")
    suspend fun minSeq(chatId: Long): Long?

    @Query("SELECT COUNT(*) FROM messages WHERE chatId = :chatId AND seq > 0")
    suspend fun count(chatId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(row: MessageEntity): Long

    @Query("DELETE FROM messages WHERE chatId = :chatId AND seq = :seq")
    suspend fun delete(chatId: Long, seq: Long)

    @Query("UPDATE messages SET state = :state WHERE chatId = :chatId AND seq = :seq")
    suspend fun updateState(chatId: Long, seq: Long, state: Int)

    @Query("UPDATE messages SET body = :body, editVer = :ver WHERE chatId = :chatId AND seq = :seq AND editVer < :ver")
    suspend fun applyEdit(chatId: Long, seq: Long, body: String, ver: Int)
}

@Dao
interface ChatMemberDao {
    @Query("SELECT * FROM chat_members WHERE chatId = :chatId AND left = 0")
    fun observeByChat(chatId: Long): Flow<List<ChatMemberEntity>>

    @Query("SELECT * FROM chat_members WHERE chatId = :chatId")
    suspend fun getByChat(chatId: Long): List<ChatMemberEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<ChatMemberEntity>)

    @Query("DELETE FROM chat_members WHERE chatId = :chatId AND userId = :userId")
    suspend fun delete(chatId: Long, userId: Long)
}

@Dao
interface MomentDao {
    @Query("SELECT * FROM moments ORDER BY createdAt DESC LIMIT 200")
    fun observeAll(): Flow<List<MomentEntity>>

    @Query("SELECT * FROM moments WHERE id = :id LIMIT 1")
    suspend fun get(id: Long): MomentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(rows: List<MomentEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: MomentEntity)

    @Query("DELETE FROM moments WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE moments SET liked = :liked, likeCount = :likeCount WHERE id = :id")
    suspend fun updateLike(id: Long, liked: Boolean, likeCount: Int)

    @Query("UPDATE moments SET commentCount = :count WHERE id = :id")
    suspend fun updateCommentCount(id: Long, count: Int)

    @Query("SELECT * FROM moment_comments WHERE momentId = :momentId ORDER BY createdAt ASC")
    fun observeComments(momentId: Long): Flow<List<MomentCommentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertComment(row: MomentCommentEntity)
}

@Dao
interface OutboxDao {
    @Insert
    suspend fun insert(row: OutboxEntity): Long

    @Update
    suspend fun update(row: OutboxEntity)

    @Query("SELECT * FROM outbox WHERE id = :id LIMIT 1")
    suspend fun get(id: Long): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE state = 'pending' AND nextRetryAtMs <= :now ORDER BY id ASC LIMIT 1")
    suspend fun nextDue(now: Long): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE state IN ('pending', 'sending') ORDER BY id ASC")
    suspend fun allPending(): List<OutboxEntity>

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE outbox SET state = 'pending' WHERE state = 'sending'")
    suspend fun resetSending()
}

@Dao
interface EventDao {
    @Insert
    suspend fun insert(row: EventEntity): Long

    @Query("SELECT * FROM events ORDER BY createdAt DESC LIMIT 100")
    fun observeAll(): Flow<List<EventEntity>>

    @Query("SELECT COUNT(*) FROM events WHERE read = 0")
    fun observeUnreadCount(): Flow<Int>

    @Query("UPDATE events SET read = 1")
    suspend fun markAllRead()
}

@Dao
interface KvDao {
    @Query("SELECT value FROM kv_meta WHERE `key` = :key LIMIT 1")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: KvMetaEntity)

    suspend fun set(key: String, value: String) = put(KvMetaEntity(key, value))
}

@Dao
interface MediaDao {
    @Query("SELECT * FROM media WHERE cacheKey = :cacheKey LIMIT 1")
    suspend fun get(cacheKey: String): MediaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: MediaEntity)

    @Query("DELETE FROM media WHERE cacheKey = :cacheKey")
    suspend fun delete(cacheKey: String)
}

// ---------------- Database ----------------

@Database(
    entities = [
        UserEntity::class,
        ChatEntity::class,
        MessageEntity::class,
        ChatMemberEntity::class,
        MomentEntity::class,
        MomentCommentEntity::class,
        OutboxEntity::class,
        EventEntity::class,
        KvMetaEntity::class,
        MediaEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class OcDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun chatMemberDao(): ChatMemberDao
    abstract fun momentDao(): MomentDao
    abstract fun outboxDao(): OutboxDao
    abstract fun eventDao(): EventDao
    abstract fun kvDao(): KvDao
    abstract fun mediaDao(): MediaDao

    companion object {
        const val NAME_PREFIX = "ocnext_"
    }
}
package com.oldchat.material.data

import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.media.MediaRepository
import com.oldchat.material.data.outbox.OutboxSender
import com.oldchat.material.data.repo.DialogRepository
import com.oldchat.material.data.repo.FriendRepository
import com.oldchat.material.data.repo.MessageRepository
import com.oldchat.material.data.repo.MomentRepository
import com.oldchat.material.data.repo.UserRepository
import com.oldchat.material.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 一个登录账号对应一个 UserSession：
 * Room 库名 ocnext_<uid>.db（与旧版旧库名物理隔离），发件箱 / 同步引擎 / 媒体缓存各自独立。
 */
class UserSession(
    val userId: Long,
    val database: OcDatabase,
    val userRepo: UserRepository,
    val dialogRepo: DialogRepository,
    val messageRepo: MessageRepository,
    val friendRepo: FriendRepository,
    val momentRepo: MomentRepository,
    val mediaRepo: MediaRepository,
    val outboxSender: OutboxSender,
    val syncEngine: SyncEngine,
    private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean(false)

    fun start() {
        if (!started.compareAndSet(false, true)) return
        outboxSender.start()
        scope.launch {
            runCatching { friendRepo.ensureLoaded() }
            val error = runCatching { syncEngine.initialSync() }.getOrNull()
            if (error == null) {
                syncEngine.start()
            }
        }
    }

    fun pause() = syncEngine.pause()
    fun resume() = syncEngine.resume()

    fun stop() {
        syncEngine.stop()
        scope.cancel()
    }
}
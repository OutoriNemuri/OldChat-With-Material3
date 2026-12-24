package com.oldchat.material

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.room.Room
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.AnnouncementDto
import com.oldchat.material.core.model.LoginResult
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.UpdateDto
import com.oldchat.material.core.CLIENT_VERSION
import com.oldchat.material.core.net.BootstrapClient
import com.oldchat.material.core.net.EndpointConfig
import com.oldchat.material.core.net.OkHttpEngine
import com.oldchat.material.core.net.V3Transport
import com.oldchat.material.core.notify.NotificationHelper
import com.oldchat.material.core.rpc.Backoff
import com.oldchat.material.core.rpc.OcError
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.core.session.SessionStore
import com.oldchat.material.data.SettingsStore
import com.oldchat.material.data.UserSession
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 手写依赖注入容器（ADR-003：不引入 Hilt）。
 * 职责：全局单例（会话存储 / RPC / 设置 / bootstrap）与按账号创建的 UserSession。
 */
class AppContainer(private val app: Application) {

    val json = AppJson
    val http = OkHttpEngine()
    val endpoints = EndpointConfig(app)
    val sessionStore = SessionStore(app)
    val backoff = Backoff()
    val transport = V3Transport(http, endpoints)
    val rpc = RpcClient(transport, { sessionStore.token }, backoff = backoff)
    val bootstrap = BootstrapClient(http, endpoints)
    val settings = SettingsStore(app)
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _userSession = MutableStateFlow<UserSession?>(null)
    val userSession: StateFlow<UserSession?> = _userSession

    private val _syncState = MutableStateFlow(SyncEngine.SyncState.Idle)
    val syncState: StateFlow<SyncEngine.SyncState> = _syncState

    private val _deprecatedFeature = MutableStateFlow<String?>(null)
    val deprecatedFeature: StateFlow<String?> = _deprecatedFeature

    private val _announcement = MutableStateFlow<AnnouncementDto?>(null)
    val announcement: StateFlow<AnnouncementDto?> = _announcement

    private val _update = MutableStateFlow<UpdateDto?>(null)
    val update: StateFlow<UpdateDto?> = _update

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast

    @Volatile var foreground: Boolean = true
    @Volatile var activeChatId: Long = 0L

    private var activityCount = 0

    init {
        rpc.onUnauthorized = { appScope.launch { logout(silent = true) } }
        sessionStore.state.value?.let { snap -> startSession(snap.userId) }
        appScope.launch { refreshBootstrap() }
    }

    // ---------------- 登录 / 登出 ----------------

    suspend fun login(username: String, password: String): OcError? {
        val params = buildJsonObject {
            put("username", username.trim())
            put("password", password)
            put("model", Build.MODEL.ifBlank { "Android" })
            put("os_version", "Android ${Build.VERSION.RELEASE}")
            put("client_version", CLIENT_VERSION)
        }
        return when (val res = rpc.call("auth.login", params, LoginResult.serializer())) {
            is RpcOutcome.Ok -> {
                val value = res.value
                if (value.effectiveToken.isBlank() || value.user.userId <= 0L) {
                    OcError.Transport("登录响应异常")
                } else {
                    sessionStore.saveLogin(value)
                    startSession(value.user.userId)
                    null
                }
            }
            is RpcOutcome.Err -> res.error
        }
    }

    private fun startSession(userId: Long) {
        if (userId <= 0L) return
        if (_userSession.value?.userId == userId) return
        _userSession.value?.stop()
        val db = Room.databaseBuilder(app, OcDatabase::class.java, "${OcDatabase.NAME_PREFIX}$userId.db").build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val userRepo = UserRepository(db.userDao(), rpc, sessionStore)
        val dialogRepo = DialogRepository(db.chatDao(), db.chatMemberDao(), db.kvDao(), rpc, userRepo)
        val messageRepo = MessageRepository(db, rpc, userRepo, dialogRepo)
        val friendRepo = FriendRepository(db.kvDao(), rpc, userRepo)
        val momentRepo = MomentRepository(db.momentDao(), rpc, userRepo, sessionStore)
        val mediaRepo = MediaRepository(app, db.mediaDao(), rpc, http, scope)
        val outbox = OutboxSender(db, rpc, sessionStore, scope) {
            appScope.launch { logout(silent = true) }
        }
        val sync = SyncEngine(
            session = sessionStore,
            rpc = rpc,
            db = db,
            dialogRepo = dialogRepo,
            messageRepo = messageRepo,
            userRepo = userRepo,
            transport = transport,
            scope = appScope,
            onUnauthorized = { appScope.launch { logout(silent = true) } },
            onNewMessage = { dto -> handleIncoming(dto) },
            onState = { _syncState.value = it },
        )
        val session = UserSession(
            userId = userId,
            database = db,
            userRepo = userRepo,
            dialogRepo = dialogRepo,
            messageRepo = messageRepo,
            friendRepo = friendRepo,
            momentRepo = momentRepo,
            mediaRepo = mediaRepo,
            outboxSender = outbox,
            syncEngine = sync,
            scope = scope,
        )
        _userSession.value = session
        session.start()
    }

    suspend fun logout(silent: Boolean = false) {
        val session = _userSession.value ?: return
        _userSession.value = null
        session.stop()
        if (!silent) runCatching { rpc.callRaw("auth.logout", timeoutMs = 5_000L) }
        sessionStore.clear()
        activeChatId = 0L
        _syncState.value = SyncEngine.SyncState.Idle
    }

    // ---------------- 前台/后台 ----------------

    fun onActivityStarted() {
        activityCount += 1
        foreground = true
        _userSession.value?.resume()
    }

    fun onActivityStopped() {
        activityCount = (activityCount - 1).coerceAtLeast(0)
        if (activityCount == 0) {
            foreground = false
            _userSession.value?.pause()
        }
    }

    private fun handleIncoming(dto: MessageDto) {
        val session = _userSession.value ?: return
        if (dto.senderId == sessionStore.userId) return
        if (!foreground) return
        if (dto.chatId == activeChatId) return
        appScope.launch {
            val chat = runCatching { session.database.chatDao().get(dto.chatId) }.getOrNull() ?: return@launch
            val now = System.currentTimeMillis()
            if (chat.muted && (chat.muteUntil == 0L || chat.muteUntil > now)) return@launch
            val title = chat.title.ifBlank { "新消息" }
            NotificationHelper.notifyMessage(app, dto.chatId, title, MessageRepository.previewOf(dto))
        }
    }

    // ---------------- 全局 UI 事件 ----------------

    fun showDeprecated(featureKey: String) {
        _deprecatedFeature.value = featureKey
    }

    fun dismissDeprecated() {
        _deprecatedFeature.value = null
    }

    fun dismissAnnouncement() {
        _announcement.value?.id?.let { settings.markAnnouncementSeen(it) }
        _announcement.value = null
    }

    fun dismissUpdate() {
        _update.value?.versionCode?.let { settings.markUpdateSeen(it) }
        _update.value = null
    }

    fun showToast(message: String?) {
        _toast.value = message
    }

    fun consumeToast() {
        _toast.value = null
    }

    /** 手动检查更新：有新版本则弹窗并返回；否则返回 null */
    suspend fun checkUpdate(): UpdateDto? {
        val info = bootstrap.fetch()
        val u = info?.update
        return if (u != null && u.versionCode > BuildConfig.VERSION_CODE) {
            _update.value = u
            u
        } else null
    }

    private suspend fun refreshBootstrap() {
        val oldBase = endpoints.baseUrl
        val info = bootstrap.fetch() ?: return
        if (oldBase != endpoints.baseUrl) transport.resetSession()
        val announcement = info.announcement
        if (announcement != null && announcement.id.isNotBlank() && announcement.id != settings.state.value.seenAnnouncementId) {
            _announcement.value = announcement
        }
        val update = info.update
        if (update != null && update.versionCode > BuildConfig.VERSION_CODE && update.versionCode != settings.state.value.seenUpdateCode) {
            _update.value = update
        }
    }

    companion object {
        fun from(context: Context): AppContainer =
            (context.applicationContext as OldChatApplication).container
    }
}

class OldChatApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationHelper.createChannel(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) = container.onActivityStarted()
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) = container.onActivityStopped()
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }
}
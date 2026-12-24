package com.oldchat.material.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.oldchat.material.AppContainer
import com.oldchat.material.OldChatApplication
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.LoginResult
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.rpc.RpcClient
import com.oldchat.material.core.rpc.RpcTransport
import com.oldchat.material.core.net.RawResponse
import com.oldchat.material.data.SettingsStore
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.data.db.MomentCommentEntity
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.data.db.OcDatabase
import com.oldchat.material.data.db.UserEntity
import com.oldchat.material.data.media.MediaRepository
import com.oldchat.material.data.outbox.OutboxSender
import com.oldchat.material.data.repo.DialogRepository
import com.oldchat.material.data.repo.FriendRepository
import com.oldchat.material.data.repo.MessageRepository
import com.oldchat.material.data.repo.MomentRepository
import com.oldchat.material.data.repo.UserRepository
import com.oldchat.material.sync.SyncEngine
import com.oldchat.material.ui.nav.OcNextRoot
import com.oldchat.material.ui.theme.OcTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 真实界面渲染测试：Robolectric(NATIVE 图形) + Roborazzi 把 Compose 界面直接光栅化到 docs/screens。
 * 使用内存 Room 数据库 + 演示数据，仅用于截图，不访问网络（RPC 指向本机不可达端口）。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi")
class ScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val me = PublicUser(
        userId = 1L,
        username = "beiyu",
        uidCode = "8823 4417",
        nickname = "北屿",
        isOnline = true,
    )
    private val lin = PublicUser(
        userId = 2L,
        username = "linshen",
        uidCode = "1024 8801",
        nickname = "林深见鹿",
        isOnline = true,
    )
    private val ache = PublicUser(
        userId = 4L,
        username = "ache",
        uidCode = "2077 0315",
        nickname = "阿澈",
        isOnline = false,
    )

    private fun userEntity(u: PublicUser) = UserEntity(
        userId = u.userId,
        username = u.username,
        uidCode = u.uidCode,
        nickname = u.nickname,
        avatarMediaId = null,
        avatarUrl = "",
        coverUrl = "",
        bio = u.bio,
        title = u.title,
        titleColor = "",
        badge = "",
        reputationScore = 0,
        profileVer = 1,
        updatedAtMs = System.currentTimeMillis(),
    )

    private fun chatEntity(
        chatId: Long,
        type: Int,
        title: String,
        preview: String,
        unread: Int,
        mentions: Int,
        activityMs: Long,
        peerUserId: Long = 0L,
        pinned: Boolean = false,
        memberCount: Int = 0,
    ) = ChatEntity(
        chatId = chatId,
        type = type,
        topSeq = 100L,
        readSeq = 100L - unread,
        outboxReadSeq = 100L,
        unread = unread,
        mentions = mentions,
        activityMs = activityMs,
        lastPreview = preview,
        title = title,
        avatarMediaId = null,
        avatarUrl = "",
        peerUserId = peerUserId,
        pinned = pinned,
        muted = false,
        muteUntil = 0,
        folded = false,
        role = 1,
        groupNick = "",
        announcement = "",
        announcementMode = "",
        announcementUpdatedAt = 0,
        membersVer = 1,
        memberCount = memberCount,
        globalMute = false,
        joinApproval = false,
        isOfficial = false,
    )

    private fun message(chatId: Long, seq: Long, senderId: Long, body: String, createdAt: Long) = MessageEntity(
        chatId = chatId,
        seq = seq,
        senderId = senderId,
        randomId = seq * 17,
        type = 1,
        body = body,
        mediaId = null,
        replySeq = null,
        editVer = 0,
        deleted = false,
        extJson = null,
        createdAt = createdAt,
    )

    private fun buildSession(app: Application, container: AppContainer): UserSession {
        container.sessionStore.saveLogin(
            LoginResult(token = "screenshot-demo-token", deviceId = 1L, user = me, pts = 120),
        )
        val db = Room.inMemoryDatabaseBuilder(app, OcDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val offlineTransport = object : RpcTransport {
            override suspend fun execute(jsonPayload: String, timeoutMs: Long): RawResponse = throw IOException("offline")
        }
        val rpc = RpcClient(
            transport = offlineTransport,
            tokenProvider = { container.sessionStore.token },
        )
        val userRepo = UserRepository(db.userDao(), rpc, container.sessionStore)
        val dialogRepo = DialogRepository(db.chatDao(), db.chatMemberDao(), db.kvDao(), rpc, userRepo)
        val messageRepo = MessageRepository(db, rpc, userRepo, dialogRepo)
        val friendRepo = FriendRepository(db.kvDao(), rpc, userRepo)
        val momentRepo = MomentRepository(db.momentDao(), rpc, userRepo, container.sessionStore)
        val mediaRepo = MediaRepository(app, db.mediaDao(), rpc, container.http, scope)
        val outbox = OutboxSender(db, rpc, container.sessionStore, scope)
        val sync = SyncEngine(
            session = container.sessionStore,
            rpc = rpc,
            transport = container.transport,
            db = db,
            dialogRepo = dialogRepo,
            messageRepo = messageRepo,
            userRepo = userRepo,
            scope = scope,
            onUnauthorized = {},
        )
        val session = UserSession(
            userId = me.userId,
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

        val now = System.currentTimeMillis()
        val dayMs = 24 * 3600_000L
        runBlocking {
            db.userDao().upsertAll(listOf(userEntity(me), userEntity(lin), userEntity(ache)))
            db.chatDao().upsertAll(
                listOf(
                    chatEntity(
                        chatId = 102L, type = 1, title = "", peerUserId = 2L,
                        preview = "今晚的分享会你来吗？", unread = 3, mentions = 0,
                        activityMs = now - 8 * 60_000L,
                    ),
                    chatEntity(
                        chatId = 103L, type = 2, title = "产品小组", memberCount = 8,
                        preview = "设计稿已更新，看下…", unread = 12, mentions = 2,
                        activityMs = now - 26 * 60_000L, pinned = true,
                    ),
                    chatEntity(
                        chatId = 104L, type = 1, title = "", peerUserId = 4L,
                        preview = "好，那就定在周六下午", unread = 0, mentions = 0,
                        activityMs = now - 70 * 60_000L,
                    ),
                    chatEntity(
                        chatId = 105L, type = 2, title = "Material 日报", memberCount = 12,
                        preview = "M3 Expressive 的十个设计细节", unread = 0, mentions = 0,
                        activityMs = now - 26 * 3600_000L,
                    ),
                ),
            )
            db.messageDao().upsertAll(
                listOf(
                    message(102L, 1, 2L, "新主题装上了？看着真舒服", now - 14 * 60_000L),
                    message(102L, 2, 1L, "装了 M3E，圆角和配色都很 Material", now - 12 * 60_000L),
                    message(102L, 3, 2L, "圆角是不是比之前更大了", now - 10 * 60_000L),
                    message(102L, 4, 1L, "28dp，跟 M3 规范对齐了", now - 8 * 60_000L),
                ),
            )
            db.momentDao().upsertAll(
                listOf(
                    MomentEntity(
                        id = 9001L,
                        authorId = 2L,
                        authorJson = AppJson.encodeToString(lin),
                        body = "把新主题装进了旧聊 Next，夜蓝配色真的很耐看。",
                        mediaIdsJson = "[]",
                        location = "",
                        visibility = 0,
                        likeCount = 24,
                        commentCount = 1,
                        liked = false,
                        createdAt = now - 32 * 60_000L,
                    ),
                ),
            )
            db.momentDao().upsertComment(
                MomentCommentEntity(
                    momentId = 9001L,
                    id = 1L,
                    authorId = 4L,
                    authorJson = AppJson.encodeToString(ache),
                    replyToUserId = 0L,
                    body = "圆角大了之后，手感确实不一样。",
                    createdAt = now - 20 * 60_000L,
                ),
            )
        }
        return session
    }

    private fun shot(name: String) {
        val out = File("../docs/screens/$name").canonicalFile
        out.parentFile?.mkdirs()
        composeRule.onRoot().captureRoboImage(out.absolutePath)
    }

    private fun waitForText(text: String, timeoutMs: Long = 15_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun renderMainScreens() {
        println("SHOT-STEP 1: application")
        val app = ApplicationProvider.getApplicationContext<OldChatApplication>()
        println("SHOT-STEP 2: container")
        val container = app.container
        println("SHOT-STEP 3: build session")
        val session = buildSession(app, container)
        println("SHOT-STEP 4: setContent")

        composeRule.setContent {
            OcTheme(SettingsStore(app).state.value.copy(themeMode = 2, dynamicColor = false)) {
                OcNextRoot(
                    session = session,
                    container = container,
                    initialChatId = null,
                    onInitialChatConsumed = {},
                )
            }
        }

        println("SHOT-STEP 5: wait dialogs")
        waitForText("林深见鹿")
        println("SHOT-STEP 6: capture dialogs")
        composeRule.waitForIdle()
        shot("01-dialogs.png")
        println("SHOT-STEP 7: dialogs saved")

        composeRule.onNodeWithText("发现").performClick()
        waitForText("把新主题装进了旧聊 Next")
        composeRule.waitForIdle()
        shot("02-moments.png")

        composeRule.onNodeWithText("我的").performClick()
        waitForText("北屿")
        composeRule.waitForIdle()
        shot("03-me.png")

        composeRule.onNodeWithText("消息").performClick()
        waitForText("林深见鹿")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("林深见鹿").performClick()
        waitForText("28dp，跟 M3 规范对齐了")
        composeRule.waitForIdle()
        shot("04-chat.png")
    }
}
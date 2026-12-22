@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.oldchat.material.features.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oldchat.material.AppContainer
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.sync.SyncEngine
import com.oldchat.material.ui.component.OcAvatar
import com.oldchat.material.ui.component.OcEmptyState
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun DialogListScreen(
    session: UserSession,
    container: AppContainer,
    onOpenChat: (Long) -> Unit,
    onNewChat: () -> Unit,
) {
    val vm: DialogListViewModel = viewModel(factory = DialogListViewModel.factory(session))
    val chats by vm.chats.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val syncState by container.syncState.collectAsStateWithLifecycle()
    val toast by container.toast.collectAsState()

    LaunchedEffect(toast) {
        // 全局 toast 由根组件展示；这里只消费会话列表的局部错误
    }
    LaunchedEffect(error) {
        error?.let {
            container.showToast(it)
            vm.consumeError()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = {
                    Column {
                        Text("旧聊 Next", fontWeight = FontWeight.Bold)
                        Text(
                            text = syncLabel(syncState),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (refreshing) {
                        LoadingIndicator(modifier = Modifier.size(24.dp))
                    } else {
                        IconButton(onClick = { vm.refresh(force = false) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新会话")
                        }
                    }
                },
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onNewChat, shape = MaterialTheme.shapes.large) {
                Icon(Icons.Rounded.AddComment, contentDescription = "发起新会话")
            }
        },
    ) { inner ->
        if (chats.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                OcEmptyState(
                    icon = Icons.Rounded.Forum,
                    title = "还没有会话",
                    subtitle = "去「联系人」里找到好友，或让好友先给你发条消息吧",
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(inner),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chats, key = { it.chatId }) { chat ->
                    DialogRow(chat = chat, users = users, session = session, onClick = { onOpenChat(chat.chatId) })
                }
            }
        }
    }
}

private fun syncLabel(state: SyncEngine.SyncState): String = when (state) {
    SyncEngine.SyncState.Polling -> "实时同步已开启"
    SyncEngine.SyncState.Syncing -> "正在同步…"
    SyncEngine.SyncState.CatchingUp -> "正在追赶消息…"
    SyncEngine.SyncState.Backoff -> "网络波动，自动重试中"
    SyncEngine.SyncState.Paused -> "应用在后台，同步已暂停"
    SyncEngine.SyncState.Unauthorized -> "登录已失效"
    SyncEngine.SyncState.Stopped, SyncEngine.SyncState.Idle -> "未连接"
}

@Composable
private fun DialogRow(chat: ChatEntity, users: Map<Long, PublicUser>, session: UserSession, onClick: () -> Unit) {
    val peer = if (chat.type == 1 && chat.peerUserId > 0) users[chat.peerUserId] else null
    val title = chat.title.ifBlank { peer?.displayName ?: if (chat.type == 2) "群聊" else "会话 ${chat.chatId}" }
    val preview = chat.lastPreview.ifBlank { "暂无消息" }
    val hasUnread = chat.unread > 0
    val badgeColor = if (chat.mentions > 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    val onBadge = if (chat.mentions > 0) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.onPrimary

    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (hasUnread) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OcAvatar(
                mediaRepo = session.mediaRepo,
                mediaId = chat.avatarMediaId ?: peer?.avatarMediaId,
                avatarUrl = chat.avatarUrl.ifBlank { peer?.avatarUrl.orEmpty() },
                chatId = if (chat.type == 2) chat.chatId else 0L,
                name = title,
                size = 52.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (chat.pinned) {
                        Icon(
                            Icons.Rounded.PushPin,
                            contentDescription = "已置顶",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.type == 2) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Rounded.Groups,
                            contentDescription = "群聊",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatDialogTime(chat.activityMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (chat.muted) {
                        Icon(
                            Icons.Rounded.NotificationsOff,
                            contentDescription = "已免打扰",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (chat.mentions > 0) {
                        Box(
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.tertiaryContainer)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        ) {
                            Text("@", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                    }
                    if (hasUnread) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(badgeColor)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (chat.unread > 99) "99+" else chat.unread.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = onBadge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDialogTime(ts: Long): String {
    if (ts <= 0) return ""
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = ts }
    val sameDay = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val yesterday = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, -1)
    }
    val isYesterday = yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    return when {
        sameDay -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
        isYesterday -> "昨天"
        now.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> SimpleDateFormat("M-d", Locale.getDefault()).format(Date(ts))
        else -> SimpleDateFormat("yyyy-M-d", Locale.getDefault()).format(Date(ts))
    }
}
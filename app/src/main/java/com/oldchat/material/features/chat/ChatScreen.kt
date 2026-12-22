@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.oldchat.material.features.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Reply
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oldchat.material.AppContainer
import com.oldchat.material.core.model.MessageDto
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.ChatMemberEntity
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.ui.component.OcAvatar
import com.oldchat.material.ui.component.OcMediaImage
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatScreen(session: UserSession, container: AppContainer, chatId: Long, onBack: () -> Unit) {
    val vm: ChatViewModel = viewModel(key = "chat_$chatId", factory = ChatViewModel.factory(session, chatId))
    val chat by vm.chat.collectAsStateWithLifecycle()
    val messages by vm.messagesDesc.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val members by vm.members.collectAsStateWithLifecycle()
    val loadingOlder by vm.loadingOlder.collectAsStateWithLifecycle()
    val hasMoreOlder by vm.hasMoreOlder.collectAsStateWithLifecycle()
    val uploading by vm.uploading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val sessionSnap by container.sessionStore.state.collectAsStateWithLifecycle()
    val meId = sessionSnap?.user?.userId ?: 0L

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var editingTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var actionTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var previewMedia by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var attachMenu by remember { mutableStateOf(false) }
    var overflowMenu by remember { mutableStateOf(false) }

    DisposableEffect(chatId) {
        container.activeChatId = chatId
        onDispose { if (container.activeChatId == chatId) container.activeChatId = 0L }
    }
    LaunchedEffect(error) {
        error?.let {
            container.showToast(it)
            vm.consumeError()
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) vm.sendImage(context, uri, replyTarget?.seq)
        replyTarget = null
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) vm.sendFile(context, uri, replyTarget?.seq)
        replyTarget = null
    }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && listState.firstVisibleItemIndex <= 1) {
            listState.animateScrollToItem(0)
        }
    }

    val c = chat
    val peer: PublicUser? = if (c != null && c.type == 1) users[c.peerUserId] else null
    val title = c?.let { chatTitle(it, peer) } ?: "会话"
    val subtitle = when {
        c == null -> ""
        c.type == 2 -> "群聊 · ${c.memberCount.coerceAtLeast(members.size)} 人"
        peer?.isOnline == true -> "在线"
        else -> "私聊"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, contentDescription = "返回") }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OcAvatar(
                            mediaRepo = session.mediaRepo,
                            mediaId = c?.avatarMediaId ?: peer?.avatarMediaId,
                            avatarUrl = c?.avatarUrl?.ifBlank { peer?.avatarUrl.orEmpty() }.orEmpty(),
                            chatId = if (c?.type == 2) chatId else 0L,
                            name = title,
                            size = 38.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (subtitle.isNotBlank()) {
                                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { container.showDeprecated("e2e_call") }) {
                        Icon(Icons.Rounded.Call, contentDescription = "语音通话")
                    }
                    Box {
                        IconButton(onClick = { overflowMenu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "更多")
                        }
                        DropdownMenu(expanded = overflowMenu, onDismissRequest = { overflowMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (c?.muted == true) "取消免打扰" else "消息免打扰") },
                                leadingIcon = { Icon(Icons.Rounded.NotificationsOff, contentDescription = null) },
                                onClick = {
                                    overflowMenu = false
                                    vm.setMuted(c?.muted != true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("刷新消息") },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                onClick = {
                                    overflowMenu = false
                                    vm.refreshHistory()
                                },
                            )
                            if (c?.type == 2) {
                                DropdownMenuItem(
                                    text = { Text("群管理") },
                                    leadingIcon = { Icon(Icons.Rounded.Groups, contentDescription = null) },
                                    onClick = {
                                        overflowMenu = false
                                        container.showDeprecated("group_manage")
                                    },
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        bottomBar = {
            ComposerBar(
                input = input,
                onInputChange = { input = it },
                replyTarget = replyTarget,
                editingTarget = editingTarget,
                replyPreview = replyTarget?.let { textOf(it) } ?: "",
                uploading = uploading,
                attachMenu = attachMenu,
                onAttachMenuChange = { attachMenu = it },
                onPickImage = { attachMenu = false; imagePicker.launch("image/*") },
                onPickFile = { attachMenu = false; filePicker.launch("*/*") },
                onCancelReply = { replyTarget = null },
                onCancelEdit = { editingTarget = null; input = "" },
                onSend = {
                    val text = input
                    val editing = editingTarget
                    when {
                        editing != null -> {
                            vm.editMessage(editing.seq, text)
                            editingTarget = null
                            input = ""
                        }
                        text.isNotBlank() -> {
                            vm.sendText(text, replyTarget?.seq)
                            input = ""
                            replyTarget = null
                        }
                    }
                },
            )
        },
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner)) {
            if (messages.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
                    Text("还没有消息，发一条打个招呼吧", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(messages, key = { it.chatId.toString() + ":" + it.seq }) { msg ->
                    MessageBubbleRow(
                        msg = msg,
                        meId = meId,
                        chat = c,
                        users = users,
                        members = members,
                        session = session,
                        context = context,
                        onLongPress = { actionTarget = msg },
                        onImageClick = { mediaId -> previewMedia = mediaId to chatId },
                        onRetry = { vm.retryFailed(msg.seq) },
                        onCancelFailed = { vm.cancelFailed(msg.seq) },
                        onDeprecated = { key -> container.showDeprecated(key) },
                    )
                }
                item(key = "older_loader") {
                    Box(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        when {
                            loadingOlder -> LoadingIndicator(modifier = Modifier.size(22.dp))
                            hasMoreOlder && messages.isNotEmpty() -> TextButton(onClick = { vm.loadOlder() }) { Text("加载更早的消息") }
                            messages.isNotEmpty() -> Text("已经到最早的消息了", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    // 长按操作面板
    actionTarget?.let { target ->
        MessageActionDialog(
            target = target,
            isMine = target.senderId == meId,
            onDismiss = { actionTarget = null },
            onCopy = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("message", textOf(target)))
                container.showToast("已复制")
                actionTarget = null
            },
            onReply = {
                replyTarget = target
                editingTarget = null
                actionTarget = null
            },
            onEdit = {
                editingTarget = target
                replyTarget = null
                input = textOf(target)
                actionTarget = null
            },
            onDelete = {
                vm.deleteMessage(target.seq)
                actionTarget = null
            },
            onReport = {
                actionTarget = null
                container.showDeprecated("report_abuse")
            },
        )
    }

    // 图片全屏预览（orig）
    previewMedia?.let { (mediaId, cid) ->
        Dialog(
            onDismissRequest = { previewMedia = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .combinedClickable(onClick = {}, onLongClick = {}),
                contentAlignment = Alignment.Center,
            ) {
                OcMediaImage(
                    mediaRepo = session.mediaRepo,
                    mediaId = mediaId,
                    chatId = cid,
                    kind = "orig",
                    contentDescription = "图片预览",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 720.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
                IconButton(
                    onClick = { previewMedia = null },
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).background(Color.Black.copy(alpha = 0.4f), CircleShape),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
                }
            }
        }
    }
}

private fun chatTitle(chat: ChatEntity, peer: PublicUser?): String =
    chat.title.ifBlank { peer?.displayName ?: if (chat.type == 2) "群聊" else "会话" }

fun textOf(msg: MessageEntity): String {
    if (msg.type != 1) return messageSummary(msg)
    val el = runCatching { com.oldchat.material.core.AppJson.parseToJsonElement(msg.body) }.getOrNull()
    val obj = el as? JsonObject
    val text = (obj?.get("text") as? JsonPrimitive)?.contentOrNull
    return text ?: msg.body
}

private fun messageSummary(msg: MessageEntity): String = when (msg.type) {
    2 -> "[图片]"
    3 -> "[语音]"
    4 -> "[文件] ${msg.body}"
    5 -> "[红包]"
    6 -> msg.body
    7 -> "[名片]"
    8 -> "[小程序]"
    9 -> "[视频]"
    else -> "[消息]"
}

@Composable
private fun MessageBubbleRow(
    msg: MessageEntity,
    meId: Long,
    chat: ChatEntity?,
    users: Map<Long, PublicUser>,
    members: List<ChatMemberEntity>,
    session: UserSession,
    context: Context,
    onLongPress: () -> Unit,
    onImageClick: (Long) -> Unit,
    onRetry: () -> Unit,
    onCancelFailed: () -> Unit,
    onDeprecated: (String) -> Unit,
) {
    if (msg.type == 6) {
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(
                    text = msg.body,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        return
    }
    val mine = msg.senderId == meId
    val sender: PublicUser? = users[msg.senderId]
    val member = members.firstOrNull { it.userId == msg.senderId }
    val senderName = member?.groupNick?.takeIf { it.isNotBlank() } ?: sender?.displayName ?: "用户 ${msg.senderId}"
    val bubbleShape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = if (mine) 20.dp else 6.dp,
        bottomEnd = if (mine) 6.dp else 20.dp,
    )
    val scope = rememberCoroutineScope()
    val time = remember(msg.createdAt) { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.createdAt)) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            OcAvatar(
                mediaRepo = session.mediaRepo,
                mediaId = sender?.avatarMediaId,
                avatarUrl = sender?.avatarUrl.orEmpty(),
                name = senderName,
                size = 34.dp,
            )
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 288.dp),
        ) {
            if (!mine && chat?.type == 2) {
                Text(
                    senderName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
                )
            }
            Surface(
                shape = bubbleShape,
                color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress),
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    // 引用回复
                    if (msg.replySeq != null && msg.replySeq > 0) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = if (mine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.padding(bottom = 6.dp),
                        ) {
                            Text(
                                "回复 #${msg.replySeq}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (mine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    when {
                        msg.deleted -> {
                            Text("该消息已撤回", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
                        }
                        msg.type == 1 -> {
                            Text(textOf(msg), style = MaterialTheme.typography.bodyLarge)
                        }
                        msg.type == 2 -> {
                            val mediaId = msg.mediaId
                            if (mediaId != null) {
                                OcMediaImage(
                                    mediaRepo = session.mediaRepo,
                                    mediaId = mediaId,
                                    chatId = msg.chatId,
                                    kind = "thumb",
                                    contentDescription = "图片消息",
                                    modifier = Modifier
                                        .width(216.dp)
                                        .height(216.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .combinedClickable(onClick = { onImageClick(mediaId) }, onLongClick = onLongPress),
                                )
                            } else {
                                Text("[图片]", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        msg.type == 3 -> VoiceBubble(msg, session, mine)
                        msg.type == 4 -> {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.InsertDriveFile, contentDescription = null, modifier = Modifier.size(30.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f, fill = false)) {
                                    Text(msg.body.ifBlank { "未命名文件" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("点击下载并打开", style = MaterialTheme.typography.labelSmall, color = if (mine) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        msg.type == 5 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Redeem, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("红包 · 已停止支持", style = MaterialTheme.typography.bodyMedium)
                        }
                        msg.type == 7 -> {
                            val name = runCatching { (com.oldchat.material.core.AppJson.parseToJsonElement(msg.body) as? JsonObject)?.get("title")?.let { (it as? JsonPrimitive)?.contentOrNull } }.getOrNull()
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Person, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("名片：${name ?: "用户"}", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        msg.type == 8 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Extension, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("小程序 · 已停止支持", style = MaterialTheme.typography.bodyMedium)
                        }
                        msg.type == 9 -> {
                            val mediaId = msg.mediaId
                            Box(contentAlignment = Alignment.Center) {
                                if (mediaId != null) {
                                    OcMediaImage(
                                        mediaRepo = session.mediaRepo,
                                        mediaId = mediaId,
                                        chatId = msg.chatId,
                                        kind = "thumb",
                                        contentDescription = "视频消息",
                                        modifier = Modifier.width(216.dp).height(160.dp).clip(MaterialTheme.shapes.medium),
                                    )
                                }
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "播放视频", tint = Color.White, modifier = Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape))
                            }
                        }
                        else -> Text("[暂不支持的消息类型 ${msg.type}]", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp, start = 4.dp, end = 4.dp)) {
                if (msg.state == 1) {
                    LoadingIndicator(modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("发送中", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (msg.state == 2) {
                    Text(
                        "发送失败 · 点击重试",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.combinedClickable(onClick = onRetry, onLongClick = onCancelFailed),
                    )
                } else {
                    if (msg.editVer > 1) {
                        Text("已编辑 · ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (mine && chat != null && msg.seq > 0 && msg.seq <= chat.outboxReadSeq) {
                        Text(" · 已读", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        if (mine) Spacer(Modifier.width(2.dp))
    }
}

@Composable
private fun VoiceBubble(msg: MessageEntity, session: UserSession, mine: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    val duration = remember(msg.body) {
        runCatching { (com.oldchat.material.core.AppJson.parseToJsonElement(msg.body) as? JsonObject)?.get("duration")?.let { (it as JsonPrimitive).contentOrNull } }.getOrNull() ?: ""
    }
    DisposableEffect(Unit) {
        onDispose { runCatching { player?.release() } }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.combinedClickable(onClick = {
            val mediaId = msg.mediaId ?: return@combinedClickable
            scope.launch {
                val file = session.mediaRepo.load(mediaId, msg.chatId, "orig")
                if (file == null) {
                    com.oldchat.material.AppContainer.from(context).showToast("语音加载失败")
                    return@launch
                }
                runCatching {
                    player?.release()
                    val mp = MediaPlayer().apply {
                        setDataSource(file.absolutePath)
                        prepare()
                        setOnCompletionListener { playing = false }
                        start()
                    }
                    player = mp
                    playing = true
                }.onFailure {
                    com.oldchat.material.AppContainer.from(context).showToast("无法播放语音")
                }
            }
        }, onLongClick = {}),
    ) {
        Icon(
            if (playing) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
            contentDescription = if (playing) "停止" else "播放语音",
            modifier = Modifier.size(22.dp),
            tint = if (mine) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(6.dp))
        Text(if (duration.isBlank()) "语音消息" else "${duration}″", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ComposerBar(
    input: String,
    onInputChange: (String) -> Unit,
    replyTarget: MessageEntity?,
    editingTarget: MessageEntity?,
    replyPreview: String,
    uploading: Boolean,
    attachMenu: Boolean,
    onAttachMenuChange: (Boolean) -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onCancelReply: () -> Unit,
    onCancelEdit: () -> Unit,
    onSend: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            if (replyTarget != null) {
                ContextBanner(
                    label = "回复消息",
                    text = replyPreview,
                    onClose = onCancelReply,
                )
            }
            if (editingTarget != null) {
                ContextBanner(
                    label = "编辑消息",
                    text = textOf(editingTarget),
                    onClose = onCancelEdit,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box {
                    IconButton(onClick = { onAttachMenuChange(true) }, enabled = editingTarget == null) {
                        Icon(Icons.Rounded.Add, contentDescription = "添加附件")
                    }
                    DropdownMenu(expanded = attachMenu, onDismissRequest = { onAttachMenuChange(false) }) {
                        DropdownMenuItem(
                            text = { Text("图片") },
                            leadingIcon = { Icon(Icons.Rounded.Image, contentDescription = null) },
                            onClick = onPickImage,
                        )
                        DropdownMenuItem(
                            text = { Text("文件") },
                            leadingIcon = { Icon(Icons.Rounded.InsertDriveFile, contentDescription = null) },
                            onClick = onPickFile,
                        )
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(if (editingTarget != null) "编辑消息…" else "发送消息") },
                    maxLines = 5,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                    ),
                )
                Spacer(Modifier.width(6.dp))
                FilledIconButton(
                    onClick = onSend,
                    enabled = input.isNotBlank() && !uploading,
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    if (uploading) {
                        LoadingIndicator(modifier = Modifier.size(22.dp))
                    } else {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "发送")
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextBanner(label: String, text: String, onClose: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Reply, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(text.ifBlank { " " }, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "取消", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun MessageActionDialog(
    target: MessageEntity,
    isMine: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onReply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("消息操作", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (target.type == 1 && !target.deleted) {
                    ActionRow(Icons.Rounded.ContentCopy, "复制", onCopy)
                }
                if (target.state == 0 && !target.deleted) {
                    ActionRow(Icons.Rounded.Reply, "回复", onReply)
                }
                if (isMine && target.type == 1 && !target.deleted && target.seq > 0) {
                    ActionRow(Icons.Rounded.Edit, "编辑", onEdit)
                }
                if (isMine && target.seq > 0 && !target.deleted) {
                    ActionRow(Icons.Rounded.Delete, "撤回 / 删除", onDelete)
                }
                if (!isMine) {
                    ActionRow(Icons.Rounded.Edit, "举报（已停止支持）", onReport)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
    }
}

private fun openLocalFile(context: Context, file: File, mime: String? = null) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val type = mime ?: when (file.extension.lowercase(Locale.ROOT)) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "pdf" -> "application/pdf"
            "txt" -> "text/plain"
            else -> "*/*"
        }
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, "打开文件"))
    }.onFailure {
        com.oldchat.material.AppContainer.from(context).showToast("没有可以打开此文件的应用")
    }
}

@Suppress("unused")
private fun unusedDtoHelper(dto: MessageDto) = dto.copy()
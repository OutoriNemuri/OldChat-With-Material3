@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.oldchat.material.features.moments

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.oldchat.material.AppContainer
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.author
import com.oldchat.material.data.mediaIds
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.ui.component.OcAvatar
import com.oldchat.material.ui.component.OcEmptyState
import com.oldchat.material.ui.component.OcMediaImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MomentsScreen(session: UserSession, container: AppContainer, meId: Long, onOpenUser: (Long) -> Unit) {
    val vm: MomentsViewModel = viewModel(factory = MomentsViewModel.factory(session))
    val moments by vm.moments.collectAsStateWithLifecycle()
    val users by vm.users.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val loadingMore by vm.loadingMore.collectAsStateWithLifecycle()
    val hasMore by vm.hasMore.collectAsStateWithLifecycle()
    val publishing by vm.publishing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var showPublish by remember { mutableStateOf(false) }
    var publishText by rememberSaveable { mutableStateOf("") }
    var publishVisibility by rememberSaveable { mutableStateOf(0) }
    var publishUris by remember { mutableStateOf(listOf<Uri>()) }
    var commentTarget by remember { mutableStateOf<MomentEntity?>(null) }
    var commentText by remember { mutableStateOf("") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) publishUris = (publishUris + uris).take(9)
    }

    LaunchedEffect(error) {
        error?.let {
            container.showToast(it)
            vm.consumeError()
        }
    }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        androidx.compose.runtime.derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= moments.size - 2 && hasMore && moments.isNotEmpty()
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) vm.loadMore()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            LargeTopAppBar(
                title = { Text("发现", fontWeight = FontWeight.Bold) },
                actions = {
                    if (refreshing) {
                        LoadingIndicator(modifier = Modifier.size(24.dp))
                    } else {
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新动态")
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
            FloatingActionButton(
                onClick = { showPublish = true },
                shape = MaterialTheme.shapes.large,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(Icons.Rounded.Edit, contentDescription = "发布动态")
            }
        },
    ) { inner ->
        if (moments.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.Center) {
                OcEmptyState(
                    icon = Icons.Rounded.Image,
                    title = "还没有动态",
                    subtitle = "点右下角的按钮，分享你的第一条动态",
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(inner),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(moments, key = { it.id }) { moment ->
                    MomentCard(
                        moment = moment,
                        meId = meId,
                        session = session,
                        users = users,
                        onToggleLike = { vm.toggleLike(moment.id) },
                        onComment = { commentTarget = moment; commentText = "" },
                        onDelete = { vm.delete(moment.id) },
                        onOpenUser = onOpenUser,
                    )
                }
                item(key = "load_more") {
                    Box(modifier = Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        if (loadingMore) {
                            LoadingIndicator(modifier = Modifier.size(22.dp))
                        } else if (!hasMore) {
                            Text("没有更多动态了", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showPublish) {
        AlertDialog(
            onDismissRequest = { if (!publishing) showPublish = false },
            title = { Text("发布动态", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = publishText,
                        onValueChange = { publishText = it },
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        placeholder = { Text("这一刻的想法…") },
                        shape = MaterialTheme.shapes.medium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0 to "公开", 1 to "仅好友", 2 to "仅自己").forEach { (v, label) ->
                            FilterChip(selected = publishVisibility == v, onClick = { publishVisibility = v }, label = { Text(label) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { imagePicker.launch("image/*") }, enabled = publishUris.size < 9) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加图片")
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (publishUris.isEmpty()) "未选择图片" else "已选 ${publishUris.size}/9 张",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        if (publishUris.isNotEmpty()) {
                            TextButton(onClick = { publishUris = emptyList() }) { Text("清空") }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.publishWithImages(context, publishText, publishUris, publishVisibility) {
                            showPublish = false
                            publishText = ""
                            publishUris = emptyList()
                            publishVisibility = 0
                        }
                    },
                    enabled = !publishing && (publishText.isNotBlank() || publishUris.isNotEmpty()),
                ) {
                    if (publishing) LoadingIndicator(modifier = Modifier.size(18.dp)) else Text("发布")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPublish = false }, enabled = !publishing) { Text("取消") }
            },
        )
    }

    commentTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { commentTarget = null },
            title = { Text("发表评论", fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = commentText,
                    onValueChange = { commentText = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("写下你的评论…") },
                    shape = MaterialTheme.shapes.medium,
                    maxLines = 4,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.comment(target.id, commentText)
                        commentTarget = null
                    },
                    enabled = commentText.isNotBlank(),
                ) { Text("发送") }
            },
            dismissButton = { TextButton(onClick = { commentTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun MomentCard(
    moment: MomentEntity,
    meId: Long,
    session: UserSession,
    users: Map<Long, com.oldchat.material.core.model.PublicUser>,
    onToggleLike: () -> Unit,
    onComment: () -> Unit,
    onDelete: () -> Unit,
    onOpenUser: (Long) -> Unit,
) {
    val author = moment.author().let { users[it.userId] ?: it }
    val media = remember(moment.id, moment.mediaIdsJson) { moment.mediaIds() }
    val commentsFlow = remember(moment.id) { session.momentRepo.observeComments(moment.id) }
    val comments by commentsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OcAvatar(
                    mediaRepo = session.mediaRepo,
                    mediaId = author.avatarMediaId,
                    avatarUrl = author.avatarUrl,
                    name = author.displayName,
                    size = 44.dp,
                    modifier = Modifier.clip(CircleShape).combinedClickable(onClick = { onOpenUser(author.userId) }, onLongClick = {}),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(author.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(relativeTime(moment.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (moment.authorId == meId) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "删除动态", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (moment.body.isNotBlank()) {
                Text(moment.body, style = MaterialTheme.typography.bodyLarge)
            }
            if (media.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    media.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                            row.forEach { id ->
                                OcMediaImage(
                                    mediaRepo = session.mediaRepo,
                                    mediaId = id,
                                    chatId = 0L,
                                    kind = "thumb",
                                    contentDescription = "动态图片",
                                    modifier = Modifier.weight(1f).aspectRatio(1f).clip(MaterialTheme.shapes.small),
                                )
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (moment.location.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Place, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                    Text(moment.location, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    onClick = onToggleLike,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                    Icon(
                        if (moment.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (moment.liked) "取消点赞" else "点赞",
                        tint = if (moment.liked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(moment.likeCount.toString())
                }
                FilledTonalButton(
                    onClick = onComment,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                    Icon(Icons.Rounded.ChatBubbleOutline, contentDescription = "评论", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(moment.commentCount.toString())
                }
            }
            if (comments.isNotEmpty()) {
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        comments.forEach { c ->
                            val cAuthor = users[c.authorId] ?: c.author()
                            Text(
                                buildString {
                                    append(cAuthor.displayName)
                                    if (c.replyToUserId > 0) {
                                        val target = users[c.replyToUserId] ?: cAuthor
                                        append(" 回复 ${target.displayName}")
                                    }
                                    append("：${c.body}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun relativeTime(ts: Long): String {
    if (ts <= 0) return ""
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3600_000 -> "${diff / 60_000} 分钟前"
        diff < 24 * 3600_000 -> "${diff / 3600_000} 小时前"
        diff < 48 * 3600_000 -> "昨天"
        else -> SimpleDateFormat("M月d日", Locale.getDefault()).format(Date(ts))
    }
}

@Suppress("unused")
private fun unusedColor() = Color.Transparent
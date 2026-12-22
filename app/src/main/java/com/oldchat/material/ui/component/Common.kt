@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.oldchat.material.ui.component

import android.graphics.BitmapFactory
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oldchat.material.R
import com.oldchat.material.core.model.AnnouncementDto
import com.oldchat.material.core.model.UpdateDto
import com.oldchat.material.data.media.MediaRepository
import com.oldchat.material.data.media.avatarMediaRef
import java.io.File

/** 下线功能清单（07-DEPRECATED-FEATURES）：删内容、留入口、统一弹窗 */
data class DeprecatedFeature(val key: String, @StringRes val titleRes: Int, val icon: ImageVector)

val DeprecatedFeatures: List<DeprecatedFeature> = listOf(
    DeprecatedFeature("register", R.string.deprecated_feature_register, Icons.Rounded.PersonAdd),
    DeprecatedFeature("password_reset", R.string.deprecated_feature_password_reset, Icons.Rounded.Lock),
    DeprecatedFeature("profile_edit", R.string.deprecated_feature_profile_edit, Icons.Rounded.Edit),
    DeprecatedFeature("server_settings", R.string.deprecated_feature_server_settings, Icons.Rounded.Dns),
    DeprecatedFeature("checkin", R.string.deprecated_feature_checkin, Icons.Rounded.EventAvailable),
    DeprecatedFeature("scratch_card", R.string.deprecated_feature_scratch_card, Icons.Rounded.Casino),
    DeprecatedFeature("sticker_store", R.string.deprecated_feature_sticker_store, Icons.Rounded.EmojiEmotions),
    DeprecatedFeature("music_square", R.string.deprecated_feature_music_square, Icons.Rounded.LibraryMusic),
    DeprecatedFeature("news", R.string.deprecated_feature_news, Icons.Rounded.Newspaper),
    DeprecatedFeature("oldview", R.string.deprecated_feature_oldview, Icons.Rounded.Web),
    DeprecatedFeature("report_progress", R.string.deprecated_feature_report_progress, Icons.Rounded.Flag),
    DeprecatedFeature("public_court", R.string.deprecated_feature_public_court, Icons.Rounded.Gavel),
    DeprecatedFeature("cip_center", R.string.deprecated_feature_cip_center, Icons.Rounded.Extension),
    DeprecatedFeature("e2e_call", R.string.deprecated_feature_e2e_call, Icons.Rounded.Call),
    DeprecatedFeature("red_packet", R.string.deprecated_feature_red_packet, Icons.Rounded.Redeem),
    DeprecatedFeature("message_search", R.string.deprecated_feature_message_search, Icons.Rounded.Search),
    DeprecatedFeature("friend_delete", R.string.deprecated_feature_friend_delete, Icons.Rounded.PersonRemove),
    DeprecatedFeature("group_manage", R.string.deprecated_feature_group_manage, Icons.Rounded.Groups),
    DeprecatedFeature("report_abuse", R.string.deprecated_feature_report_abuse, Icons.Rounded.Report),
    DeprecatedFeature("blacklist", R.string.deprecated_feature_blacklist, Icons.Rounded.Block),
    DeprecatedFeature("music_player", R.string.deprecated_feature_music_player, Icons.Rounded.PlayArrow),
    DeprecatedFeature("app_update_old", R.string.deprecated_feature_app_update_old, Icons.Rounded.SystemUpdate),
)

@StringRes
fun deprecatedTitleRes(key: String): Int =
    DeprecatedFeatures.firstOrNull { it.key == key }?.titleRes ?: R.string.deprecated_title

@Composable
fun DeprecatedFeatureDialog(@StringRes featureNameRes: Int?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Block, contentDescription = null) },
        title = { Text(stringResource(R.string.deprecated_title), fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (featureNameRes != null) {
                    Text(stringResource(featureNameRes), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(stringResource(R.string.deprecated_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            FilledTonalButton(onClick = onDismiss) { Text(stringResource(R.string.deprecated_ok)) }
        },
    )
}

@Composable
fun AnnouncementDialog(announcement: AnnouncementDto, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Newspaper, contentDescription = null) },
        title = { Text(announcement.title.ifBlank { "公告" }, fontWeight = FontWeight.SemiBold) },
        text = { Text(announcement.body, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(onClick = onDismiss) { Text(if (announcement.force) "我知道了" else "好的") }
        },
        dismissButton = if (!announcement.force) {
            { TextButton(onClick = onDismiss) { Text("关闭") } }
        } else null,
    )
}

@Composable
fun UpdateDialog(update: UpdateDto, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null) },
        title = { Text("发现新版本 ${update.versionName}", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(update.changelog.ifBlank { "建议更新到最新版本。" }, style = MaterialTheme.typography.bodyMedium)
                if (update.apkSize > 0) {
                    Text("安装包大小：${"%.1f".format(update.apkSize / 1024.0 / 1024.0)} MB", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { FilledTonalButton(onClick = onDismiss) { Text("知道了") } },
    )
}

// ---------------- 媒体组件 ----------------

@Composable
private fun rememberBitmap(file: File?): ImageBitmap? {
    return remember(file) {
        if (file == null) null else runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
    }
}

@Composable
fun OcMediaImage(
    mediaRepo: MediaRepository,
    mediaId: Long?,
    chatId: Long = 0L,
    kind: String = "thumb",
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderText: String? = null,
) {
    val file by produceState<File?>(initialValue = mediaId?.let { mediaRepo.localFile(it, kind) }, mediaId, chatId, kind) {
        if (mediaId != null && mediaId > 0 && value == null) {
            value = mediaRepo.load(mediaId, chatId, kind)
        }
    }
    val bitmap = rememberBitmap(file)
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (!placeholderText.isNullOrBlank()) {
            Text(placeholderText.take(1), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun OcAvatar(
    mediaRepo: MediaRepository,
    mediaId: Long?,
    avatarUrl: String,
    chatId: Long = 0L,
    name: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val ref = remember(avatarUrl, mediaId, chatId) { avatarMediaRef(avatarUrl, mediaId, chatId) }
    val file by produceState<File?>(initialValue = ref?.let { mediaRepo.localFile(it.mediaId, it.kind.wire) }, ref) {
        if (ref != null && value == null) value = mediaRepo.load(ref.mediaId, ref.chatId, ref.kind.wire)
    }
    val bitmap = rememberBitmap(file)
    val palette = listOf(
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer,
    )
    val pair = palette[(name.hashCode() and Int.MAX_VALUE) % palette.size]
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(pair.first),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = name.trim().take(1).ifBlank { "?" },
                color = pair.second,
                style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
fun OcEmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier = Modifier
                .size(88.dp)
                .clip(MaterialTheme.shapes.extraLarge)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(40.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun TypingDots(modifier: Modifier = Modifier) {
    Row(modifier) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF34A853), modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun Row(modifier: Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) { content() }
}
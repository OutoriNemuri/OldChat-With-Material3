package com.oldchat.material.data.media

/** 媒体引用：ocmedia://pub/<id>/(orig|thumb) 或 ocmedia://<chat_id>/<id>/(orig|thumb) */
data class MediaRef(val chatId: Long, val mediaId: Long, val kind: Kind) {
    enum class Kind(val wire: String) {
        ORIG("orig"), THUMB("thumb");

        companion object {
            fun fromWire(value: String): Kind? = entries.firstOrNull { it.wire == value }
        }
    }
}

private val OCMEDIA_REGEX = Regex("^ocmedia://(pub|\\d+)/(\\d+)/(orig|thumb)$")

/** 严格按官方正则解析；kind 只接受 orig / thumb，其他视为非法 */
fun parseMediaRef(uri: String): MediaRef? {
    val m = OCMEDIA_REGEX.matchEntire(uri.trim()) ?: return null
    val chatPart = m.groupValues[1]
    val chatId = if (chatPart == "pub") 0L else chatPart.toLongOrNull() ?: return null
    val mediaId = m.groupValues[2].toLongOrNull() ?: return null
    val kind = MediaRef.Kind.fromWire(m.groupValues[3]) ?: return null
    if (mediaId <= 0) return null
    return MediaRef(chatId, mediaId, kind)
}

fun mediaRefFromUrl(url: String, fallbackKind: MediaRef.Kind = MediaRef.Kind.THUMB): MediaRef? =
    parseMediaRef(url) ?: url.takeIf { it.isNotBlank() }?.let { u ->
        val m = Regex("/(\\d+)/(orig|thumb)(\\?.*)?$").find(u) ?: return@let null
        val kind = MediaRef.Kind.fromWire(m.groupValues[2]) ?: fallbackKind
        MediaRef(0L, m.groupValues[1].toLongOrNull() ?: return@let null, kind)
    }

/** 头像：优先 avatar_url（ocmedia://pub/<id>/orig），否则回退 avatar_media_id（pub 作用域） */
fun avatarMediaRef(avatarUrl: String, avatarMediaId: Long?, fallbackChatId: Long = 0L): MediaRef? {
    parseMediaRef(avatarUrl)?.let { return it.copy(kind = MediaRef.Kind.THUMB) }
    val id = avatarMediaId ?: return null
    if (id <= 0) return null
    return MediaRef(fallbackChatId, id, MediaRef.Kind.THUMB)
}
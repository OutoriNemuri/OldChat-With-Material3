package com.oldchat.material.features.chat

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.oldchat.material.core.MAX_BODY_BYTES
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.ChatEntity
import com.oldchat.material.data.db.ChatMemberEntity
import com.oldchat.material.data.db.MessageEntity
import com.oldchat.material.data.media.MediaPicker
import com.oldchat.material.data.media.MediaRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ChatViewModel(private val session: UserSession, val chatId: Long) : ViewModel() {

    val chat: StateFlow<ChatEntity?> = session.dialogRepo.observeChat(chatId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 最新 80 条，按 seq 倒序（UI 层用 reverseLayout 展示） */
    val messagesDesc: StateFlow<List<MessageEntity>> = session.messageRepo.observeMessages(chatId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val users: StateFlow<Map<Long, PublicUser>> = session.userRepo.observeAll()
        .map { list -> list.associateBy { it.userId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val members: StateFlow<List<ChatMemberEntity>> = session.dialogRepo.observeMembers(chatId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _loadingOlder = MutableStateFlow(false)
    val loadingOlder: StateFlow<Boolean> = _loadingOlder

    private val _hasMoreOlder = MutableStateFlow(true)
    val hasMoreOlder: StateFlow<Boolean> = _hasMoreOlder

    private val _uploading = MutableStateFlow(false)
    val uploading: StateFlow<Boolean> = _uploading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        viewModelScope.launch {
            runCatching { session.dialogRepo.fetchInfo(chatId) }
            runCatching { session.dialogRepo.refreshMembers(chatId) }
            runCatching { session.messageRepo.pullNew(chatId) }
        }
        // 进入会话即清零角标（服务端 read_seq 抬到 top_seq）
        viewModelScope.launch {
            chat.filterNotNull().collect { c ->
                if (c.topSeq > c.readSeq) {
                    runCatching { session.messageRepo.markRead(chatId) }
                }
            }
        }
        // 预取图片缩略图
        viewModelScope.launch {
            messagesDesc.collect { rows ->
                val refs = rows.filter { it.type == 2 && it.mediaId != null && it.mediaId > 0 }
                    .take(12)
                    .map { MediaRef(chatId, it.mediaId!!, MediaRef.Kind.THUMB) }
                if (refs.isNotEmpty()) runCatching { session.mediaRepo.prefetch(refs) }
            }
        }
    }

    // v3 约定：text(1) 的 body 是纯文本，不再是旧开放网关的 {"text":...} JSON
    private fun textBody(text: String): String = text

    private fun checkText(text: String): Boolean {
        if (text.isBlank()) {
            _error.value = "消息内容不能为空"
            return false
        }
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BODY_BYTES) {
            _error.value = "文字消息不能超过 16KB"
            return false
        }
        return true
    }

    fun sendText(text: String, replySeq: Long? = null) {
        val clean = text.trimEnd()
        if (!checkText(clean)) return
        viewModelScope.launch {
            runCatching {
                session.outboxSender.enqueueSend(chatId, 1, textBody(clean), replySeq = replySeq)
            }.onFailure { _error.value = "发送失败：${it.message}" }
        }
    }

    fun sendImage(context: Context, uri: Uri, replySeq: Long? = null) {
        viewModelScope.launch {
            _uploading.value = true
            val picked = MediaPicker.prepareImage(context, uri).getOrElse {
                _error.value = it.message ?: "图片处理失败"
                _uploading.value = false
                return@launch
            }
            when (val res = session.mediaRepo.upload(picked.file, picked.mime, picked.name, picked.width, picked.height)) {
                is RpcOutcome.Ok -> {
                    val mediaId = res.value
                    if (mediaId > 0) {
                        session.outboxSender.enqueueSend(chatId, 2, "", mediaId = mediaId, replySeq = replySeq)
                    } else {
                        _error.value = "上传失败：服务端未返回 media_id"
                    }
                }
                is RpcOutcome.Err -> _error.value = "上传失败：${res.error.userMessage()}"
            }
            _uploading.value = false
        }
    }

    fun sendFile(context: Context, uri: Uri, replySeq: Long? = null) {
        viewModelScope.launch {
            _uploading.value = true
            val picked = MediaPicker.prepareFile(context, uri).getOrElse {
                _error.value = it.message ?: "文件读取失败"
                _uploading.value = false
                return@launch
            }
            when (val res = session.mediaRepo.upload(picked.file, picked.mime, picked.name)) {
                is RpcOutcome.Ok -> {
                    val mediaId = res.value
                    if (mediaId > 0) {
                        session.outboxSender.enqueueSend(chatId, 4, picked.name, mediaId = mediaId, replySeq = replySeq)
                    } else {
                        _error.value = "上传失败：服务端未返回 media_id"
                    }
                }
                is RpcOutcome.Err -> _error.value = "上传失败：${res.error.userMessage()}"
            }
            _uploading.value = false
        }
    }

    fun loadOlder() {
        if (_loadingOlder.value) return
        _loadingOlder.value = true
        viewModelScope.launch {
            when (val res = session.messageRepo.loadOlder(chatId)) {
                is RpcOutcome.Ok -> _hasMoreOlder.value = res.value
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
            _loadingOlder.value = false
        }
    }

    fun editMessage(seq: Long, newText: String) {
        val clean = newText.trimEnd()
        if (!checkText(clean)) return
        viewModelScope.launch {
            when (val res = session.messageRepo.editMessage(chatId, seq, textBody(clean))) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun deleteMessage(seq: Long) {
        viewModelScope.launch {
            when (val res = session.messageRepo.deleteMessage(chatId, seq)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun retryFailed(seq: Long) {
        viewModelScope.launch { runCatching { session.outboxSender.retry(-seq) } }
    }

    fun cancelFailed(seq: Long) {
        viewModelScope.launch { runCatching { session.outboxSender.cancel(-seq) } }
    }

    fun setMuted(muted: Boolean) {
        viewModelScope.launch {
            val c = chat.value ?: return@launch
            when (val res = session.dialogRepo.setSettings(chatId, muted, 0, c.folded)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun refreshHistory() {
        viewModelScope.launch {
            when (session.messageRepo.pullNew(chatId)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = "刷新失败"
            }
        }
    }

    fun consumeError() {
        _error.value = null
    }

    companion object {
        fun factory(session: UserSession, chatId: Long): ViewModelProvider.Factory = viewModelFactory {
            initializer { ChatViewModel(session, chatId) }
        }
    }
}
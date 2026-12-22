package com.oldchat.material.features.moments

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.MomentEntity
import com.oldchat.material.data.media.MediaPicker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MomentsViewModel(private val session: UserSession) : ViewModel() {
    val moments: StateFlow<List<MomentEntity>> = session.momentRepo.observeMoments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val users: StateFlow<Map<Long, PublicUser>> = session.userRepo.observeAll()
        .map { list -> list.associateBy { it.userId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore

    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore

    private val _publishing = MutableStateFlow(false)
    val publishing: StateFlow<Boolean> = _publishing

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _refreshing.value = true
            when (val res = session.momentRepo.refreshFeed(limit = 20)) {
                is RpcOutcome.Ok -> _hasMore.value = res.value
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
            _refreshing.value = false
        }
    }

    fun loadMore() {
        if (_loadingMore.value || !_hasMore.value) return
        val beforeId = moments.value.lastOrNull()?.id ?: 0L
        viewModelScope.launch {
            _loadingMore.value = true
            when (val res = session.momentRepo.refreshFeed(beforeId = beforeId, limit = 20)) {
                is RpcOutcome.Ok -> _hasMore.value = res.value
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
            _loadingMore.value = false
        }
    }

    fun toggleLike(momentId: Long) {
        viewModelScope.launch {
            when (val res = session.momentRepo.like(momentId)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun comment(momentId: Long, body: String, replyToUserId: Long = 0L) {
        val text = body.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            when (val res = session.momentRepo.comment(momentId, text, replyToUserId)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun publishWithImages(
        context: Context,
        body: String,
        uris: List<Uri>,
        visibility: Int,
        onDone: () -> Unit,
    ) {
        if (body.isBlank() && uris.isEmpty()) {
            _error.value = "说点什么或选张图片吧"
            return
        }
        viewModelScope.launch {
            _publishing.value = true
            val mediaIds = mutableListOf<Long>()
            var uploadError: String? = null
            for (uri in uris.take(9)) {
                val picked = MediaPicker.prepareImage(context, uri).getOrNull() ?: continue
                when (val up = session.mediaRepo.upload(picked.file, picked.mime, picked.name, picked.width, picked.height)) {
                    is RpcOutcome.Ok -> if (up.value > 0) mediaIds += up.value
                    is RpcOutcome.Err -> uploadError = up.error.userMessage()
                }
            }
            if (uploadError != null && mediaIds.isEmpty() && uris.isNotEmpty()) {
                _error.value = "图片上传失败：$uploadError"
                _publishing.value = false
                return@launch
            }
            when (val res = session.momentRepo.create(body.trim(), mediaIds, "", visibility)) {
                is RpcOutcome.Ok -> onDone()
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
            _publishing.value = false
        }
    }

    fun delete(momentId: Long) {
        viewModelScope.launch {
            when (val res = session.momentRepo.delete(momentId)) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
        }
    }

    fun consumeError() {
        _error.value = null
    }

    companion object {
        fun factory(session: UserSession): ViewModelProvider.Factory = viewModelFactory {
            initializer { MomentsViewModel(session) }
        }
    }
}
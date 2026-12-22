package com.oldchat.material.features.dialogs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.UserSession
import com.oldchat.material.data.db.ChatEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DialogListViewModel(private val session: UserSession) : ViewModel() {
    val chats: StateFlow<List<ChatEntity>> = session.dialogRepo.observeChats()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val users: StateFlow<Map<Long, PublicUser>> = session.userRepo.observeAll()
        .map { list -> list.associateBy { it.userId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var lastRefreshAt = 0L

    init {
        refresh(force = true)
    }

    /** dialogs.get 手动刷新 30 秒节流（官方要求） */
    fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAt < 30_000L) return
        lastRefreshAt = now
        viewModelScope.launch {
            _refreshing.value = true
            _error.value = null
            when (val res = session.dialogRepo.syncDialogs()) {
                is RpcOutcome.Ok -> Unit
                is RpcOutcome.Err -> _error.value = res.error.userMessage()
            }
            runCatching { session.friendRepo.refreshRequests() }
            _refreshing.value = false
        }
    }

    fun consumeError() {
        _error.value = null
    }

    companion object {
        fun factory(session: UserSession): ViewModelProvider.Factory = viewModelFactory {
            initializer { DialogListViewModel(session) }
        }
    }
}
package com.oldchat.material.features.contacts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.oldchat.material.core.model.FriendRequestItem
import com.oldchat.material.core.model.PublicUser
import com.oldchat.material.core.rpc.RpcOutcome
import com.oldchat.material.data.UserSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ContactsViewModel(private val session: UserSession) : ViewModel() {
    val friends = session.friendRepo.friends
    val requests: StateFlow<List<FriendRequestItem>> = session.friendRepo.requests

    val users = session.userRepo.observeAll()
        .map { list -> list.associateBy { it.userId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val _searchResult = MutableStateFlow<PublicUser?>(null)
    val searchResult: StateFlow<PublicUser?> = _searchResult

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            runCatching { session.friendRepo.refreshFriends() }
            runCatching { session.friendRepo.refreshRequests() }
        }
    }

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            _searching.value = true
            _searchResult.value = null
            when (val res = session.userRepo.findUser(q)) {
                is RpcOutcome.Ok -> _searchResult.value = res.value
                is RpcOutcome.Err -> _message.value = res.error.userMessage()
            }
            _searching.value = false
        }
    }

    fun clearSearch() {
        _searchResult.value = null
    }

    fun sendRequest(user: PublicUser) {
        viewModelScope.launch {
            _busy.value = true
            when (val res = session.friendRepo.sendRequest(user.userId)) {
                is RpcOutcome.Ok -> _message.value = "好友申请已发送给 ${user.displayName}"
                is RpcOutcome.Err -> _message.value = res.error.userMessage()
            }
            _busy.value = false
        }
    }

    fun respond(request: FriendRequestItem, accept: Boolean) {
        viewModelScope.launch {
            when (val res = session.friendRepo.respond(request.id, accept)) {
                is RpcOutcome.Ok -> _message.value = if (accept) "已同意好友申请" else "已拒绝"
                is RpcOutcome.Err -> _message.value = res.error.userMessage()
            }
        }
    }

    fun openChat(peerUserId: Long, onOpened: (Long) -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            when (val res = session.dialogRepo.openDirect(peerUserId)) {
                is RpcOutcome.Ok -> onOpened(res.value.chatId)
                is RpcOutcome.Err -> _message.value = res.error.userMessage()
            }
            _busy.value = false
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    companion object {
        fun factory(session: UserSession): ViewModelProvider.Factory = viewModelFactory {
            initializer { ContactsViewModel(session) }
        }
    }
}
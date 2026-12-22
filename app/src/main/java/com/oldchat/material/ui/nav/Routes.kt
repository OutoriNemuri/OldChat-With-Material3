package com.oldchat.material.ui.nav

import kotlinx.serialization.Serializable

@Serializable
data object DialogsRoute

@Serializable
data object ContactsRoute

@Serializable
data object MomentsRoute

@Serializable
data object MeRoute

@Serializable
data class ChatRoute(val chatId: Long)
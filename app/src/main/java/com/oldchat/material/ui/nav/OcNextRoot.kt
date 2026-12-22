@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.oldchat.material.ui.nav

import android.widget.Toast
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.oldchat.material.AppContainer
import com.oldchat.material.data.UserSession
import com.oldchat.material.features.chat.ChatScreen
import com.oldchat.material.features.contacts.ContactsScreen
import com.oldchat.material.features.dialogs.DialogListScreen
import com.oldchat.material.features.me.MeScreen
import com.oldchat.material.features.moments.MomentsScreen

private enum class TopTab(val label: String, val icon: ImageVector) {
    Dialogs("消息", Icons.Rounded.ChatBubble),
    Contacts("联系人", Icons.Rounded.People),
    Discover("发现", Icons.Rounded.Explore),
    Me("我的", Icons.Rounded.Person),
}

@Composable
fun OcNextRoot(
    session: UserSession,
    container: AppContainer,
    initialChatId: Long?,
    onInitialChatConsumed: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val context = LocalContext.current
    val meSnap by container.sessionStore.state.collectAsStateWithLifecycle()
    val toast by container.toast.collectAsStateWithLifecycle()

    LaunchedEffect(toast) {
        toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            container.consumeToast()
        }
    }
    LaunchedEffect(initialChatId) {
        if (initialChatId != null && initialChatId > 0L) {
            navController.navigate(ChatRoute(initialChatId))
            onInitialChatConsumed()
        }
    }

    val selectedTab = when {
        destination?.hasRoute(DialogsRoute::class) == true -> TopTab.Dialogs
        destination?.hasRoute(ContactsRoute::class) == true -> TopTab.Contacts
        destination?.hasRoute(MomentsRoute::class) == true -> TopTab.Discover
        destination?.hasRoute(MeRoute::class) == true -> TopTab.Me
        else -> null
    }

    fun navigateTab(tab: TopTab) {
        val route: Any = when (tab) {
            TopTab.Dialogs -> DialogsRoute
            TopTab.Contacts -> ContactsRoute
            TopTab.Discover -> MomentsRoute
            TopTab.Me -> MeRoute
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (selectedTab != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    tonalElevation = 0.dp,
                ) {
                    ShortNavigationBar(
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        TopTab.entries.forEach { tab ->
                            ShortNavigationBarItem(
                                selected = selectedTab == tab,
                                onClick = { navigateTab(tab) },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { inner ->
        NavHost(
            navController = navController,
            startDestination = DialogsRoute,
            modifier = Modifier.padding(inner),
        ) {
            composable<DialogsRoute> {
                DialogListScreen(
                    session = session,
                    container = container,
                    onOpenChat = { chatId -> navController.navigate(ChatRoute(chatId)) },
                    onNewChat = { navigateTab(TopTab.Contacts) },
                )
            }
            composable<ContactsRoute> {
                ContactsScreen(
                    session = session,
                    container = container,
                    onOpenChat = { chatId -> navController.navigate(ChatRoute(chatId)) },
                )
            }
            composable<MomentsRoute> {
                MomentsScreen(
                    session = session,
                    container = container,
                    meId = meSnap?.userId ?: 0L,
                    onOpenUser = { /* 资料查看走官方资料卡片暂未开放，保留占位 */ },
                )
            }
            composable<MeRoute> {
                MeScreen(
                    session = session,
                    container = container,
                    onOpenMoments = { navigateTab(TopTab.Discover) },
                )
            }
            composable<ChatRoute> { entry ->
                val route = entry.toRoute<ChatRoute>()
                ChatScreen(
                    session = session,
                    container = container,
                    chatId = route.chatId,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
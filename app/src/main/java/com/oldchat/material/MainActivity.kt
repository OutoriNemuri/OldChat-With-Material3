package com.oldchat.material

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.oldchat.material.features.auth.LoginScreen
import com.oldchat.material.ui.component.AnnouncementDialog
import com.oldchat.material.ui.component.DeprecatedFeatureDialog
import com.oldchat.material.ui.component.UpdateDialog
import com.oldchat.material.ui.component.deprecatedTitleRes
import com.oldchat.material.ui.nav.OcNextRoot
import com.oldchat.material.ui.theme.OcTheme

class MainActivity : ComponentActivity() {

    private val pendingChatId = mutableStateOf<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        intent?.getLongExtra("chat_id", 0L)?.takeIf { it > 0L }?.let { pendingChatId.value = it }
        val container = AppContainer.from(this)

        setContent {
            val settings by container.settings.state.collectAsStateWithLifecycle()
            OcTheme(settings) {
                val session by container.userSession.collectAsStateWithLifecycle()
                val deprecatedKey by container.deprecatedFeature.collectAsStateWithLifecycle()
                val announcement by container.announcement.collectAsStateWithLifecycle()
                val update by container.update.collectAsStateWithLifecycle()
                val chatIdToOpen = pendingChatId.value

                NotificationPermissionRequest()

                if (session == null) {
                    LoginScreen(container)
                } else {
                    OcNextRoot(
                        session = session!!,
                        container = container,
                        initialChatId = chatIdToOpen,
                        onInitialChatConsumed = { pendingChatId.value = null },
                    )
                }

                deprecatedKey?.let { key ->
                    DeprecatedFeatureDialog(
                        featureNameRes = deprecatedTitleRes(key),
                        onDismiss = { container.dismissDeprecated() },
                    )
                }
                announcement?.let { info ->
                    AnnouncementDialog(announcement = info, onDismiss = { container.dismissAnnouncement() })
                }
                update?.let { info ->
                    UpdateDialog(update = info, onDismiss = { container.dismissUpdate() })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getLongExtra("chat_id", 0L).takeIf { it > 0L }?.let { pendingChatId.value = it }
    }
}

/** Android 13+ 通知运行时权限：进入应用时礼貌请求一次（拒绝不影响使用） */
@Composable
private fun NotificationPermissionRequest() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝也继续 */ }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
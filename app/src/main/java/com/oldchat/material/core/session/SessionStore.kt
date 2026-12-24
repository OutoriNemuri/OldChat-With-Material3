package com.oldchat.material.core.session

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.oldchat.material.core.AppJson
import com.oldchat.material.core.model.LoginResult
import com.oldchat.material.core.model.PublicUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString

/**
 * 登录态持久化：只保存长期 token / 用户快照 / pts（不保存密码）。
 * token 使用 AndroidKeyStore -backed EncryptedSharedPreferences 存储；
 * 带 migrated 标记，迁移/初始化只执行一次（审计 N1 的教训）。
 */
class SessionStore(context: Context) {

    data class Snapshot(val userId: Long, val user: PublicUser)

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        Log.w(TAG, "EncryptedSharedPreferences 不可用，降级为私有 prefs: ${e.javaClass.simpleName}")
        context.getSharedPreferences(FILE_NAME + "_fallback", Context.MODE_PRIVATE)
    }

    private val _state = MutableStateFlow(loadSnapshot())
    val state: StateFlow<Snapshot?> = _state

    init {
        if (!prefs.getBoolean(KEY_MIGRATED, false)) {
            prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
        }
    }

    private fun loadSnapshot(): Snapshot? {
        val token = prefs.getString(KEY_TOKEN, null)
        val uid = prefs.getLong(KEY_USER_ID, 0L)
        val json = prefs.getString(KEY_USER, null)
        if (token.isNullOrBlank() || uid <= 0L || json.isNullOrBlank()) return null
        val user = runCatching { AppJson.decodeFromString<PublicUser>(json) }.getOrNull() ?: return null
        return Snapshot(uid, user)
    }

    val token: String get() = prefs.getString(KEY_TOKEN, null).orEmpty()
    val userId: Long get() = prefs.getLong(KEY_USER_ID, 0L)
    val pts: Long get() = prefs.getLong(KEY_PTS, 0L)
    val deviceId: Long get() = prefs.getLong(KEY_DEVICE_ID, 0L)

    fun saveLogin(res: LoginResult) {
        prefs.edit()
            .putString(KEY_TOKEN, res.effectiveToken)
            .putLong(KEY_USER_ID, res.user.userId)
            .putString(KEY_USER, AppJson.encodeToString(res.user))
            .putLong(KEY_PTS, res.pts)
            .putLong(KEY_DEVICE_ID, res.deviceId)
            .putBoolean(KEY_MIGRATED, true)
            .apply()
        _state.value = Snapshot(res.user.userId, res.user)
    }

    fun updateUser(user: PublicUser) {
        if (user.userId <= 0L) return
        prefs.edit()
            .putLong(KEY_USER_ID, user.userId)
            .putString(KEY_USER, AppJson.encodeToString(user))
            .apply()
        _state.value = Snapshot(user.userId, user)
    }

    fun updatePts(pts: Long) {
        if (pts > 0) prefs.edit().putLong(KEY_PTS, pts).apply()
    }

    fun clear() {
        prefs.edit().clear().putBoolean(KEY_MIGRATED, true).apply()
        _state.value = null
    }

    companion object {
        private const val TAG = "OcSession"
        private const val FILE_NAME = "ocnext_session"
        private const val KEY_TOKEN = "token"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_USER = "user_json"
        private const val KEY_PTS = "pts"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_MIGRATED = "migrated"
    }
}
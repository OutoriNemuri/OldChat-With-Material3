package com.oldchat.material.core.store

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * SEC-02：敏感数据（登录凭证、E2E 共享密钥）的本地存储。
 *
 * 原来是普通 SharedPreferences 明文落盘，root / 备份 / 取证工具可直接读出
 * access_token、saved_password 以及每对端的 32 字节会话密钥。
 * 现在统一走 AndroidX Security 的 AES256-GCM 加密存储（主密钥进 Keystore）。
 *
 * 迁移：首次打开时若同名明文库存在，**先**把它整体读进内存，
 * 再删除明文文件、创建加密库、写回，最后清空内存。任何异常（Keystore 不可用、
 * 换机后密钥失效）都回退到普通明文库，保证可用性不倒退。
 *
 * 新增依赖：`androidx.security:security-crypto:1.1.0-alpha06`（见 libs.versions.toml）。
 */
object SecurePrefs {

    @Volatile
    private var cached: MutableMap<String, SharedPreferences> = mutableMapOf()

    fun get(context: Context, name: String): SharedPreferences {
        cached[name]?.let { return it }
        synchronized(this) {
            cached[name]?.let { return it }
            val prefs = runCatching { openEncrypted(context.applicationContext, name) }
                .getOrElse {
                    context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
                }
            cached[name] = prefs
            return prefs
        }
    }

    private fun openEncrypted(context: Context, name: String): SharedPreferences {
        val plainFile = context.getSharedPreferencesFile(name)
        var legacy: Map<String, *>? = null
        if (plainFile.exists()) {
            val plain = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            legacy = HashMap(plain.all)
            plain.edit().clear().commit()
            plainFile.delete()
        }

        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        val prefs = EncryptedSharedPreferences.create(
            context,
            name,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        legacy?.let { all ->
            if (all.isNotEmpty()) {
                prefs.edit().apply {
                    all.forEach { (k, v) ->
                        when (v) {
                            is String -> putString(k, v)
                            is Int -> putInt(k, v)
                            is Long -> putLong(k, v)
                            is Float -> putFloat(k, v)
                            is Boolean -> putBoolean(k, v)
                            is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                        }
                    }
                }.commit()
            }
        }
        return prefs
    }

    /** 普通 SharedPreferences 在 `shared_prefs/` 下的文件路径（用于判断明文库是否存在）。 */
    private fun Context.getSharedPreferencesFile(name: String) =
        java.io.File(applicationInfo.dataDir, "shared_prefs/$name.xml")
}

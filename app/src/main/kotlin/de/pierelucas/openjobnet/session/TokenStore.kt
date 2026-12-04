package de.pierelucas.openjobnet.session

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class Session(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMillis: Long,
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        expiresAtMillis > 0 && now >= expiresAtMillis - 60_000L
}

class TokenStore(context: Context) {
    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun load(): Session? {
        val access = prefs.getString(KEY_ACCESS, null) ?: return null
        val refresh = prefs.getString(KEY_REFRESH, null) ?: return null
        return Session(access, refresh, prefs.getLong(KEY_EXPIRES, 0L))
    }

    fun save(access: String, refresh: String, expiresInSeconds: Long) {
        // 0 means the server sent no lifetime. Do not treat that as already expired.
        val expires = if (expiresInSeconds <= 0) 0L else System.currentTimeMillis() + expiresInSeconds * 1000
        prefs.edit {
            putString(KEY_ACCESS, access)
            putString(KEY_REFRESH, refresh)
            putLong(KEY_EXPIRES, expires)
        }
    }

    fun updateFromRefresh(access: String, refresh: String, expiresInSeconds: Long) = save(access, refresh, expiresInSeconds)

    fun clear() {
        prefs.edit {
            remove(KEY_ACCESS)
            remove(KEY_REFRESH)
            remove(KEY_EXPIRES)
        }
    }

    companion object {
        private const val FILE_NAME = "openjobnet_session"
        private const val KEY_ACCESS = "access"
        private const val KEY_REFRESH = "refresh"
        private const val KEY_EXPIRES = "expires_at"
    }
}

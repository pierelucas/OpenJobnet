package de.pierelucas.openjobnet.session

import android.content.Context
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Encrypted storage for credentials the app uses to send mail or call an LLM. */
class SecretStore(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        FILE_NAME,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var smtpPassword: String
        get() = prefs.getString(KEY_SMTP, "") ?: ""
        set(value) = prefs.edit { putString(KEY_SMTP, value) }

    var llmApiKey: String
        get() = prefs.getString(KEY_LLM, "") ?: ""
        set(value) = prefs.edit { putString(KEY_LLM, value) }

    companion object {
        private const val FILE_NAME = "openjobnet_secrets"
        private const val KEY_SMTP = "smtp_password"
        private const val KEY_LLM = "llm_api_key"
    }
}

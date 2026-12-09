package de.pierelucas.openjobnet.session

import android.content.Context
import androidx.core.content.edit

/** Encrypted storage for credentials the app uses to send mail or call an LLM. */
class SecretStore(context: Context) {
    private val prefs = openEncryptedPrefs(context, FILE_NAME)

    var smtpPassword: String
        get() = prefs.getString(KEY_SMTP, "") ?: ""
        set(value) = prefs.edit { putString(KEY_SMTP, value) }

    fun llmApiKey(baseUrl: String): String =
        prefs.getString(llmKeyPreference(baseUrl), "") ?: ""

    fun saveLlmApiKey(baseUrl: String, key: String) {
        prefs.edit {
            putString(llmKeyPreference(baseUrl), key)
            remove(LEGACY_LLM_KEY)
        }
    }

    private fun llmKeyPreference(baseUrl: String) = "llm_api_key:${baseUrl.trim().trimEnd('/')}"

    companion object {
        private const val FILE_NAME = "openjobnet_secrets"
        private const val KEY_SMTP = "smtp_password"
        private const val LEGACY_LLM_KEY = "llm_api_key"
    }
}

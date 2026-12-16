package de.pierelucas.openjobnet.session

import android.content.Context
import androidx.core.content.edit

/** Encrypted storage for credentials the app uses to send mail or call an LLM. */
class SecretStore(context: Context) {
    private val prefs = openEncryptedPrefs(context, FILE_NAME)

    fun postalCredentials() = de.pierelucas.openjobnet.postal.Credentials(
        prefs.getString("lxp_user", "").orEmpty(), prefs.getString("lxp_key", "").orEmpty(),
        prefs.getBoolean("lxp_test", true),
    )

    fun printDefaults() = de.pierelucas.openjobnet.postal.PrintOptions(
        prefs.getBoolean("lxp_color", false), prefs.getBoolean("lxp_duplex", false), prefs.getBoolean("lxp_c4", false),
    )

    fun savePostal(user: String, key: String, test: Boolean, options: de.pierelucas.openjobnet.postal.PrintOptions) {
        prefs.edit {
            if (user != postalCredentials().user || key.isNotBlank() || user.isBlank()) putString("lxp_key", key)
            putString("lxp_user", user)
            putBoolean("lxp_test", test)
            putBoolean("lxp_color", options.color)
            putBoolean("lxp_duplex", options.duplex)
            putBoolean("lxp_c4", options.c4)
        }
    }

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

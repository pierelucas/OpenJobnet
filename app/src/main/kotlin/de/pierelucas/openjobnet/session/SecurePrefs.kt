package de.pierelucas.openjobnet.session

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Opens an encrypted preference file. If the Keystore key no longer matches the file
 * (restore or device transfer onto a new phone, Keystore reset), EncryptedSharedPreferences
 * throws on open and the app crashed in Application.onCreate on every start.
 * The unreadable file is then dropped and recreated: the user signs in again and
 * re-enters SMTP password and LLM key, instead of being locked out by a crash loop.
 */
internal fun openEncryptedPrefs(context: Context, name: String): SharedPreferences {
    fun create(): SharedPreferences = EncryptedSharedPreferences.create(
        context,
        name,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    return try {
        create()
    } catch (error: Exception) {
        // Only the exception type, never values: the file holds tokens and passwords.
        Log.w("OpenJobnet", "Encrypted prefs '$name' unreadable (${error.javaClass.simpleName}), resetting")
        context.deleteSharedPreferences(name)
        create()
    }
}

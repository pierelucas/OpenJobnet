package de.pierelucas.openjobnet

import android.app.Application
import de.pierelucas.openjobnet.session.SecretStore
import de.pierelucas.openjobnet.session.SettingsStore
import de.pierelucas.openjobnet.session.TokenStore

class OpenJobnetApplication : Application() {
    lateinit var tokenStore: TokenStore
        private set

    lateinit var settings: SettingsStore
        private set

    lateinit var secrets: SecretStore
        private set

    override fun onCreate() {
        super.onCreate()
        tokenStore = TokenStore(this)
        settings = SettingsStore(this)
        secrets = SecretStore(this)
    }
}

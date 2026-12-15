package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.edgeToEdge

/** First screen. A phone that already has a premium key goes straight to Home, otherwise to Welcome. */
class LauncherActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        setContent {
            ItachiTheme(dark) {
                val cs = MaterialTheme.colorScheme
                Box(Modifier.fillMaxSize().background(cs.background), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = cs.primary)
                }
            }
        }

        if (!Api.hasPremiumToken()) {
            go(false)   // the owner's phone is sent to Home by go(): the Admin tab lives there
            return
        }
        // false = server says the key is revoked/expired; null = could not tell (trust the saved key)
        run(Api.Job<Boolean?> { Api.checkPremium() }, object : Api.Callback<Boolean?> {
            override fun onSuccess(ok: Boolean?) { go(ok == null || ok) }
            override fun onError(e: Api.ApiException) { go(true) }
        })
    }

    private fun go(premium: Boolean) {
        Access.premium = premium
        RemoteConfig.refreshAsync(this, force = true) {
            if (isFinishing || isDestroyed) return@refreshAsync
            val shellUrl = RemoteConfig.webShellUrl()
            if (RemoteConfig.webShellEnabled() && shellUrl.startsWith("http")) {
                startActivity(Intent(this, WebShellActivity::class.java).putExtra("url", shellUrl))
                finish()
                return@refreshAsync
            }
            val home = premium || Api.hasAdminSession()   // an unlocked admin never goes back to the welcome screen
            startActivity(Intent(this, if (home) HomeActivity::class.java else WelcomeActivity::class.java))
            finish()
        }
    }
}

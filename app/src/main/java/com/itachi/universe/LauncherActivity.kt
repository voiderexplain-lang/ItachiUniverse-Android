package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.edgeToEdge

/** Instant cache-first launcher: opens Home/Welcome immediately without waiting for Render wake-up. */
class LauncherActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        setContent {
            ItachiTheme(dark) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
            }
        }

        // Load cached RemoteConfig synchronously, refresh silently in background
        RemoteConfig.refreshAsync(applicationContext, force = false, onDone = null)

        val hasPremium = Api.hasPremiumToken()
        val isAdmin = Api.hasAdminSession()
        Access.premium = hasPremium

        val shellUrl = RemoteConfig.webShellUrl()
        if (RemoteConfig.webShellEnabled() && shellUrl.startsWith("http")) {
            startActivity(Intent(this, WebShellActivity::class.java).putExtra("url", shellUrl))
            finish()
            return
        }

        val goHome = hasPremium || isAdmin
        startActivity(Intent(this, if (goHome) HomeActivity::class.java else WelcomeActivity::class.java))
        finish()
    }
}

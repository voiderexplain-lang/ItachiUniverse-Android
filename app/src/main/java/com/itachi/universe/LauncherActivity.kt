package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.edgeToEdge

/** First screen with custom animated liquid-glass orbital loader. */
class LauncherActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        setContent { ItachiTheme(dark) { SplashLoader() } }

        if (!Api.hasPremiumToken()) {
            go(false)
            return
        }
        run(Api.Job<Boolean?> { Api.checkPremium() }, object : Api.Callback<Boolean?> {
            override fun onSuccess(ok: Boolean?) { go(ok == null || ok) }
            override fun onError(e: Api.ApiException) { go(true) }
        })
    }

    @Composable
    private fun SplashLoader() {
        val cs = MaterialTheme.colorScheme
        val inf = rememberInfiniteTransition(label = "splash")
        val rot by inf.animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "rot",
        )
        val pulse by inf.animateFloat(
            initialValue = 0.92f, targetValue = 1.06f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse",
        )
        Box(Modifier.fillMaxSize().background(cs.background), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        rotate(rot) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(Color.Transparent, cs.primary, Color(0xFFFF6B8B), Color.Transparent)),
                                startAngle = 0f,
                                sweepAngle = 270f,
                                useCenter = false,
                                style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    Box(
                        Modifier.size(62.dp).scale(pulse).clip(CircleShape)
                            .background(cs.primaryContainer.copy(alpha = 0.85f))
                            .border(1.5.dp, Color.White.copy(alpha = 0.5f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("IU", color = cs.primary, fontSize = 22.sp, fontWeight = FontWeight.Black, fontFamily = DisplayFont)
                    }
                }
                Text("Itachi Universe", color = cs.onSurface, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, letterSpacing = (-0.5).sp)
                Text("Preparing your hub...", color = cs.onSurfaceVariant, fontSize = 13.sp)
            }
        }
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
            val home = premium || Api.hasAdminSession()
            startActivity(Intent(this, if (home) HomeActivity::class.java else WelcomeActivity::class.java))
            finish()
        }
    }
}

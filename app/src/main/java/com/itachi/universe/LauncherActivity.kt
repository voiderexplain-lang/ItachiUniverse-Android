package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.edgeToEdge

/** First screen with a sleek fluid-wave & shimmering crimson bar loading animation. */
class LauncherActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        setContent { ItachiTheme(dark) { FluidSplash() } }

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
    private fun FluidSplash() {
        val cs = MaterialTheme.colorScheme
        val inf = rememberInfiniteTransition(label = "fluid")
        val phase by inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1150, easing = LinearEasing)),
            label = "phase",
        )
        val shimmer by inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "shimmer",
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(cs.background, cs.primaryContainer.copy(alpha = 0.25f), cs.background)
                )
            ),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                // Sleek 5-bar fluid wave equaliser emblem
                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.height(48.dp),
                ) {
                    val offsets = listOf(0f, 0.75f, 1.5f, 2.25f, 3.0f)
                    offsets.forEach { off ->
                        val wave = (kotlin.math.sin((phase + off).toDouble()).toFloat() + 1f) / 2f
                        val h = 14.dp + (30.dp * wave)
                        Box(
                            Modifier
                                .width(6.dp)
                                .height(h)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    Brush.verticalGradient(
                                        listOf(cs.primary, Color(0xFFFF5C7C))
                                    )
                                )
                        )
                    }
                }
                Text(
                    "Itachi Universe",
                    color = cs.onSurface,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = DisplayFont,
                    letterSpacing = (-0.8).sp,
                )
                // Smooth minimal progress rail
                Box(
                    Modifier
                        .width(120.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(cs.outlineVariant.copy(alpha = 0.35f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(0.38f + 0.45f * shimmer)
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(50))
                            .background(cs.primary)
                            .alpha(0.75f + 0.25f * shimmer),
                    )
                }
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

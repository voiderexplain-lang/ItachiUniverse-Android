package com.itachi.universe

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.itachi.universe.ui.*

/** A PDF on its own screen with the floating glass header above PdfPanel. */
class PdfActivity : BaseActivity() {
    override fun secure(): Boolean = true
    override fun maxContentDp(): Int = 900

    private var panel: PdfPanel? = null

    private val saver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        panel?.saveTo(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val id = intent.getIntExtra("id", -1)
        val title = intent.getStringExtra("title") ?: "PDF"
        val subtitle = intent.getStringExtra("subtitle") ?: ""
        val directUrl = intent.getStringExtra("direct_url") ?: ""
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)

        val pdfPanel = PdfPanel(this, id, title, true).also {
            it.setSubtitle(subtitle)
            if (directUrl.isNotEmpty()) it.setDirectUrl(directUrl)
            it.setOnDownload { saver.launch(it.fileName()) }
            panel = it
        }

        setContent {
            ItachiTheme(dark) {
                val cs = MaterialTheme.colorScheme
                val backdrop = rememberBackdrop()
                Box(Modifier.fillMaxSize().background(cs.background)) {
                    Box(Modifier.fillMaxSize().backdropSource(backdrop).background(cs.background)) {
                        AndroidView(
                            factory = { pdfPanel },
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.systemBars)
                                .padding(top = 68.dp),
                        )
                    }
                    GlassHeader(
                        subtitle, title, { finish() }, backdrop, glassOn,
                        Modifier.align(Alignment.TopStart)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(start = 14.dp, top = 8.dp, end = 14.dp),
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        panel?.release()
        panel = null
        super.onDestroy()
    }
}

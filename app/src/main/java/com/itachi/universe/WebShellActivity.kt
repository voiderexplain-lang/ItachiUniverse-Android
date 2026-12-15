package com.itachi.universe

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.itachi.universe.ui.edgeToEdge

/**
 * Hybrid Live Web Shell Activity.
 * Loads ItachiUniverse-Web (Cloudflare Pages) inside a fast native WebView so UI, tabs,
 * Study Hub, Downloader UI, and Admin screens update live in seconds without rebuilding the APK,
 * while exposing native ExoPlayer, PrivateDownloads, Offline Vault, and FLAG_SECURE via window.ItachiNative.
 */
class WebShellActivity : BaseActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView
    private var shellUrl: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        applyScreenshotPolicy()

        shellUrl = intent.getStringExtra("url")?.trim().orEmpty()
        if (shellUrl.isEmpty()) shellUrl = RemoteConfig.webShellUrl().trim()
        if (!shellUrl.startsWith("http")) {
            startActivity(Intent(this, HomeActivity::class.java))
            finish()
            return
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(if (dark) 0xFF0C0A0C.toInt() else 0xFFF6F3F6.toInt())

        webView = WebView(this)
        webView.setBackgroundColor(if (dark) 0xFF0C0A0C.toInt() else 0xFFF6F3F6.toInt())
        val ws = webView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.databaseEnabled = true
        ws.mediaPlaybackRequiresUserGesture = false
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        ws.cacheMode = WebSettings.LOAD_DEFAULT
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true
        ws.userAgentString = ws.userAgentString + " ItachiUniverseNative/1"

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(NativeBridge(), "ItachiNative")

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.VISIBLE
        }

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f))
            setBackgroundColor(if (dark) 0xFF0C0A0C.toInt() else 0xFFF6F3F6.toInt())
            visibility = View.GONE
        }
        errorText = UI.tv(this, "Could not load live app UI. Check your internet connection.", 14f, false, UI.text(this))
        errorText.gravity = Gravity.CENTER
        errorOverlay.addView(errorText)
        errorOverlay.addView(UI.space(this, 16))

        val retryBtn = UI.tv(this, "Retry", 14f, true, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 11f), UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 11f))
            background = UI.box(0xFFE53950.toInt(), UI.dp(this@WebShellActivity, 20f).toFloat(), 0, 0)
            setOnClickListener {
                errorOverlay.visibility = View.GONE
                webView.reload()
            }
        }
        errorOverlay.addView(retryBtn, LinearLayout.LayoutParams(-2, -2))
        errorOverlay.addView(UI.space(this, 10))

        val offlineBtn = UI.tv(this, "Open Offline Downloads", 13.5f, true, UI.text(this)).apply {
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 20f), UI.dp(this@WebShellActivity, 10f), UI.dp(this@WebShellActivity, 20f), UI.dp(this@WebShellActivity, 10f))
            background = UI.box(if (dark) 0xFF1F1A1F.toInt() else 0xFFEFE9EF.toInt(), UI.dp(this@WebShellActivity, 18f).toFloat(), 0, 0)
            setOnClickListener { startActivity(Intent(this@WebShellActivity, DownloadsActivity::class.java)) }
        }
        errorOverlay.addView(offlineBtn, LinearLayout.LayoutParams(-2, -2))
        errorOverlay.addView(UI.space(this, 10))

        val nativeBtn = UI.tv(this, "Switch to Classic Native App", 13f, true, UI.dim(this)).apply {
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 16f), UI.dp(this@WebShellActivity, 8f), UI.dp(this@WebShellActivity, 16f), UI.dp(this@WebShellActivity, 8f))
            setOnClickListener {
                startActivity(Intent(this@WebShellActivity, HomeActivity::class.java))
                finish()
            }
        }
        errorOverlay.addView(nativeBtn, LinearLayout.LayoutParams(-2, -2))

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progressBar.visibility = View.VISIBLE
                errorOverlay.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
                injectNativeSession()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    progressBar.visibility = View.GONE
                    errorText.text = "Offline or server unreachable (${error?.description ?: "Network error"})."
                    errorOverlay.visibility = View.VISIBLE
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (u.startsWith("tg://") || u.startsWith("https://t.me/") || u.startsWith("mailto:") || u.startsWith("tel:")) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                    } catch (_: Exception) {
                    }
                    return true
                }
                return false
            }
        }

        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        root.addView(progressBar, FrameLayout.LayoutParams(-1, UI.dp(this, 3f), Gravity.TOP))
        root.addView(errorOverlay, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        webView.loadUrl(shellUrl)
    }

    private fun injectNativeSession() {
        val apiBase = jsEsc(Api.baseUrl() ?: "")
        val prem = jsEsc(Api.rawPremiumToken() ?: "")
        val adm = jsEsc(Api.rawAdminToken() ?: "")
        val js = """
            (function(){
              try {
                if ("$apiBase") localStorage.setItem("itachi_api_base", "$apiBase");
                if ("$prem" && !localStorage.getItem("itachi_token")) localStorage.setItem("itachi_token", "$prem");
                if ("$adm" && !localStorage.getItem("itachi_admin_token")) localStorage.setItem("itachi_admin_token", "$adm");
              } catch(e){}
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun jsEsc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")

    override fun onDestroy() {
        try {
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    inner class NativeBridge {
        @JavascriptInterface
        fun isNative(): Boolean = true

        @JavascriptInterface
        fun versionCode(): Int = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode.toInt() else @Suppress("DEPRECATION") pInfo.versionCode
        } catch (_: Exception) {
            0
        }

        @JavascriptInterface
        fun syncTokens(premiumToken: String?, adminToken: String?) {
            Api.syncTokensFromWeb(premiumToken, adminToken)
        }

        @JavascriptInterface
        fun playLecture(lectureId: Int, title: String?, subtitle: String?, hasPdf: Boolean) {
            runOnUiThread {
                val i = Intent(this@WebShellActivity, PlayerActivity::class.java)
                i.putExtra("id", lectureId)
                i.putExtra("title", title ?: "Lecture")
                i.putExtra("subtitle", subtitle ?: "")
                i.putExtra("pdf", hasPdf)
                i.putExtra("player_mode", "stream")
                startActivity(i)
            }
        }

        @JavascriptInterface
        fun playVideo(
            url: String?,
            title: String?,
            subtitle: String?,
            audioUrl: String?,
            fallbackUrl: String?,
            qualitiesJson: String?,
        ) {
            val u = url?.trim().orEmpty()
            if (u.isEmpty()) return
            runOnUiThread {
                val i = Intent(this@WebShellActivity, PlayerActivity::class.java)
                i.putExtra("id", -1)
                i.putExtra("direct_url", u)
                i.putExtra("title", if (title.isNullOrBlank()) "Stream Video" else title)
                i.putExtra("subtitle", subtitle ?: "")
                if (!audioUrl.isNullOrBlank()) i.putExtra("stream_audio_url", audioUrl)
                if (!fallbackUrl.isNullOrBlank() && fallbackUrl != u) i.putExtra("stream_fallback_url", fallbackUrl)
                if (!qualitiesJson.isNullOrBlank()) i.putExtra("stream_qualities_json", qualitiesJson)
                startActivity(i)
            }
        }

        @JavascriptInterface
        fun downloadMedia(
            title: String?,
            site: String?,
            quality: String?,
            ext: String?,
            directUrl: String?,
            streamUrl: String?,
            downloadUrl: String?,
            expiresAtSec: Long,
            mediaType: String?,
        ): String {
            val id = PrivateDownloads.startDownload(
                ctx = applicationContext,
                title = title ?: "File",
                site = site ?: "Web",
                quality = quality ?: "HD",
                ext = ext ?: "mp4",
                directUrl = directUrl ?: "",
                streamUrl = streamUrl ?: "",
                downloadUrl = downloadUrl ?: "",
                expiresAtSec = expiresAtSec,
                mediaType = mediaType ?: "video",
            )
            runOnUiThread {
                Toast.makeText(this@WebShellActivity, "Download started in background", Toast.LENGTH_SHORT).show()
            }
            return id
        }

        @JavascriptInterface
        fun openDownloads() {
            runOnUiThread {
                startActivity(Intent(this@WebShellActivity, DownloadsActivity::class.java))
            }
        }

        @JavascriptInterface
        fun openNativeHome() {
            runOnUiThread {
                startActivity(Intent(this@WebShellActivity, HomeActivity::class.java))
                finish()
            }
        }

        @JavascriptInterface
        fun toast(msg: String?) {
            if (msg.isNullOrBlank()) return
            runOnUiThread { Toast.makeText(this@WebShellActivity, msg, Toast.LENGTH_SHORT).show() }
        }
    }
}

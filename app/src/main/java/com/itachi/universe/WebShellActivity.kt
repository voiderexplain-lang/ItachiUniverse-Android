package com.itachi.universe

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.itachi.universe.ui.edgeToEdge

class WebShellActivity : BaseActivity() {

    private lateinit var rootFrame: FrameLayout
    private lateinit var mainContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var splashOverlay: LinearLayout
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorText: TextView

    private var splashPulse: ObjectAnimator? = null
    private var splashHidden = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var shellUrl: String = ""
    private var lastBackAt: Long = 0L

    companion object {
        private const val FILE_CHOOSER_REQ = 1011
    }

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

        val bgColor = if (dark) 0xFF0B0B0C.toInt() else 0xFFF3ECEC.toInt()

        rootFrame = FrameLayout(this).apply { setBackgroundColor(bgColor) }
        mainContainer = FrameLayout(this).apply { setBackgroundColor(bgColor) }
        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            visibility = View.GONE
        }

        webView = WebView(this).apply {
            setBackgroundColor(bgColor)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isNestedScrollingEnabled = true
        }

        val ws = webView.settings
        ws.javaScriptEnabled = true
        ws.domStorageEnabled = true
        ws.databaseEnabled = true
        ws.allowFileAccess = true
        ws.mediaPlaybackRequiresUserGesture = false
        ws.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        ws.cacheMode = WebSettings.LOAD_DEFAULT
        ws.useWideViewPort = true
        ws.loadWithOverviewMode = true
        ws.builtInZoomControls = false
        ws.setSupportZoom(false)
        ws.displayZoomControls = false
        ws.textZoom = 100
        ws.javaScriptCanOpenWindowsAutomatically = true
        ws.setSupportMultipleWindows(false)
        val rawUa = ws.userAgentString ?: ""
        ws.userAgentString = rawUa.replace("; wv", "")

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.addJavascriptInterface(NativeBridge(), "ItachiNative")

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
            visibility = View.VISIBLE
        }

        splashOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(bgColor)
        }
        val splashIcon = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val iconSize = UI.dp(this, 76f)
        splashOverlay.addView(splashIcon, LinearLayout.LayoutParams(iconSize, iconSize))
        splashOverlay.addView(UI.space(this, 14))
        splashOverlay.addView(UI.tv(this, "Itachi Universe", 18f, true, UI.text(this)).apply { gravity = Gravity.CENTER })
        splashOverlay.addView(UI.space(this, 4))
        splashOverlay.addView(UI.tv(this, "Loading workspace...", 12.5f, false, UI.dim(this)).apply { gravity = Gravity.CENTER })
        splashPulse = ObjectAnimator.ofFloat(splashIcon, "alpha", 0.55f, 1.0f).apply {
            duration = 700L
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }

        errorOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f), UI.dp(this@WebShellActivity, 24f))
            setBackgroundColor(bgColor)
            visibility = View.GONE
        }
        errorText = UI.tv(this, "Could not load live app UI. Check your internet connection.", 14f, false, UI.text(this))
        errorText.gravity = Gravity.CENTER
        errorOverlay.addView(errorText)
        errorOverlay.addView(UI.space(this, 16))

        val retryBtn = UI.tv(this, "Retry", 14f, true, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 26f), UI.dp(this@WebShellActivity, 11f), UI.dp(this@WebShellActivity, 26f), UI.dp(this@WebShellActivity, 11f))
            background = UI.box(0xFFE53950.toInt(), UI.dp(this@WebShellActivity, 20f).toFloat(), 0, 0)
            setOnClickListener {
                errorOverlay.visibility = View.GONE
                val u = webView.url
                if (!u.isNullOrBlank() && u.startsWith("http")) webView.reload() else webView.loadUrl(shellUrl)
            }
        }
        errorOverlay.addView(retryBtn, LinearLayout.LayoutParams(-2, -2))
        errorOverlay.addView(UI.space(this, 10))

        val offlineBtn = UI.tv(this, "Open Offline Downloads", 13.5f, true, UI.text(this)).apply {
            gravity = Gravity.CENTER
            setPadding(UI.dp(this@WebShellActivity, 20f), UI.dp(this@WebShellActivity, 10f), UI.dp(this@WebShellActivity, 20f), UI.dp(this@WebShellActivity, 10f))
            background = UI.box(if (dark) 0xFF1D1B1C.toInt() else 0xFFE6D9DA.toInt(), UI.dp(this@WebShellActivity, 18f).toFloat(), 0, 0)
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

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                if (newProgress >= 100) progressBar.visibility = View.GONE
                if (newProgress >= 80) hideSplash()
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(view, FrameLayout.LayoutParams(-1, -1))
                fullscreenContainer.visibility = View.VISIBLE
                mainContainer.visibility = View.GONE
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setImmersiveMode(true)
            }

            override fun onHideCustomView() {
                exitCustomView()
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?,
            ): Boolean {
                this@WebShellActivity.filePathCallback?.onReceiveValue(null)
                this@WebShellActivity.filePathCallback = filePathCallback
                return try {
                    val intent = fileChooserParams?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, FILE_CHOOSER_REQ)
                    true
                } catch (_: Exception) {
                    this@WebShellActivity.filePathCallback = null
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (url.isNullOrBlank() || !url.startsWith("http")) {
                Toast.makeText(this, "Unsupported download link", Toast.LENGTH_SHORT).show()
                return@setDownloadListener
            }
            try {
                val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                val req = DownloadManager.Request(Uri.parse(url))
                if (!mimetype.isNullOrBlank()) req.setMimeType(mimetype)
                if (!userAgent.isNullOrBlank()) req.addRequestHeader("User-Agent", userAgent)
                val cookie = CookieManager.getInstance().getCookie(url)
                if (!cookie.isNullOrBlank()) req.addRequestHeader("Cookie", cookie)
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                val dm = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(req)
                Toast.makeText(this, "Downloading: $fileName", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
                }
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progressBar.visibility = View.VISIBLE
                errorOverlay.visibility = View.GONE
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                injectNativePolish()
                injectNativeSession()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progressBar.visibility = View.GONE
                injectNativePolish()
                injectNativeSession()
                hideSplash()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    progressBar.visibility = View.GONE
                    hideSplash()
                    errorText.text = "Offline or server unreachable (${error?.description ?: "Network error"})."
                    errorOverlay.visibility = View.VISIBLE
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("blob:") || u.startsWith("data:") || u.startsWith("about:")) {
                    if (u.startsWith("https://t.me/") || u.startsWith("https://wa.me/")) {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                            return true
                        } catch (_: Exception) {
                        }
                    }
                    return false
                }
                return try {
                    val intent = if (u.startsWith("intent:")) Intent.parseUri(u, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(u))
                    startActivity(intent)
                    true
                } catch (_: Exception) {
                    true
                }
            }
        }

        mainContainer.addView(webView, FrameLayout.LayoutParams(-1, -1))
        mainContainer.addView(splashOverlay, FrameLayout.LayoutParams(-1, -1))
        mainContainer.addView(progressBar, FrameLayout.LayoutParams(-1, UI.dp(this, 3f), Gravity.TOP))
        mainContainer.addView(errorOverlay, FrameLayout.LayoutParams(-1, -1))

        rootFrame.addView(mainContainer, FrameLayout.LayoutParams(-1, -1))
        rootFrame.addView(fullscreenContainer, FrameLayout.LayoutParams(-1, -1))

        ViewCompat.setOnApplyWindowInsetsListener(mainContainer) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        setContentView(rootFrame)

        // Smart SPA Back handling + Double-back to exit (never closes app unexpectedly)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitCustomView()
                    return
                }
                webView.evaluateJavascript("(function(){ return window.ItachiHandleBack ? window.ItachiHandleBack() : false; })()") { res ->
                    if (res == "true") return@evaluateJavascript
                    if (webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        val now = System.currentTimeMillis()
                        if (now - lastBackAt < 2000L) {
                            finish()
                        } else {
                            lastBackAt = now
                            Toast.makeText(this@WebShellActivity, "Press back again to exit", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        })

        webView.loadUrl(shellUrl)
        webView.postDelayed({ hideSplash() }, 10000L)
    }

    private fun exitCustomView() {
        val v = customView ?: return
        fullscreenContainer.removeView(v)
        fullscreenContainer.visibility = View.GONE
        mainContainer.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setImmersiveMode(false)
        try {
            customViewCallback?.onCustomViewHidden()
        } catch (_: Exception) {
        }
        customView = null
        customViewCallback = null
    }

    private fun setImmersiveMode(enable: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (enable) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun hideSplash() {
        if (splashHidden) return
        splashHidden = true
        splashPulse?.cancel()
        splashOverlay.animate().alpha(0f).setDuration(220L).withEndAction {
            splashOverlay.visibility = View.GONE
        }.start()
    }

    private fun injectNativePolish() {
        val js = """
            (function(){
              if (window.__itachiPolish) return;
              window.__itachiPolish = true;
              var s = document.createElement('style');
              s.innerHTML = '*{-webkit-tap-highlight-color:transparent!important}html,body{touch-action:manipulation}::-webkit-scrollbar{display:none}body{-webkit-user-select:none;user-select:none;-webkit-touch-callout:none}input,textarea,[contenteditable=true]{-webkit-user-select:text;user-select:text}';
              (document.head || document.documentElement).appendChild(s);
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun injectNativeSession() {
        val apiBase = jsEsc(Api.baseUrl() ?: "")
        val prem = jsEsc(Api.rawPremiumToken() ?: "")
        val adm = jsEsc(Api.rawAdminToken() ?: "")
        val realDid = jsEsc(DeviceId.get(this) ?: "")
        val js = """
            (function(){
              try {
                if ("$apiBase") localStorage.setItem("itachi_api_base", "$apiBase");
                if ("$realDid") localStorage.setItem("itachi_web_device_id", "$realDid");
                if ("$prem" && !localStorage.getItem("itachi_token")) localStorage.setItem("itachi_token", "$prem");
                if ("$adm" && !localStorage.getItem("itachi_admin_token")) localStorage.setItem("itachi_admin_token", "$adm");
                if (window.ItachiOnNativeSync) window.ItachiOnNativeSync("$realDid");
              } catch(e){}
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun jsEsc(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "")

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == FILE_CHOOSER_REQ) {
            val cb = filePathCallback
            filePathCallback = null
            if (cb != null) {
                val res = if (resultCode == Activity.RESULT_OK) WebChromeClient.FileChooserParams.parseResult(resultCode, data) else null
                cb.onReceiveValue(res)
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        splashPulse?.cancel()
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
        fun deviceId(): String = DeviceId.get(this@WebShellActivity) ?: ""

        @JavascriptInterface
        fun versionCode(): Int = try {
            val pInfo = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode.toInt() else @Suppress("DEPRECATION") pInfo.versionCode
        } catch (_: Exception) {
            0
        }

        @JavascriptInterface
        fun syncTokens(premiumToken: String?, adminToken: String?) {
            Api.syncTokensFromWeb(premiumToken, adminToken)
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
        fun openAdminScreen(screen: String?) {
            val cls: Class<*> = when (screen?.lowercase()) {
                "content" -> AdminContentActivity::class.java
                "control" -> AdminAppControlActivity::class.java
                "cookies" -> AdminCookiesActivity::class.java
                "about" -> AdminAboutActivity::class.java
                "study" -> AdminStudyActivity::class.java
                "console" -> AdminConsoleActivity::class.java
                "login" -> AdminLoginActivity::class.java
                else -> AdminPanelActivity::class.java
            }
            runOnUiThread {
                startActivity(Intent(this@WebShellActivity, cls))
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

package com.itachi.universe

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.itachi.universe.ui.ItachiTheme
import org.json.JSONObject

class LectureWebPlayerActivity : BaseActivity() {

    private var webViewRef: WebView? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenContainer: FrameLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RemoteConfig.blockPlayerScreenshots()) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE,
            )
        }

        val initId = intent.getIntExtra("id", 0)
        val initTitle = intent.getStringExtra("title") ?: "Lecture"
        val subtitle = intent.getStringExtra("subtitle") ?: ""
        val initPdf = intent.getBooleanExtra("pdf", false)
        val ids = intent.getIntArrayExtra("ids") ?: intArrayOf(initId)
        val titles = intent.getStringArrayExtra("titles") ?: arrayOf(initTitle)
        val frees = intent.getBooleanArrayExtra("frees") ?: booleanArrayOf(true)
        val pdfs = intent.getBooleanArrayExtra("pdfs") ?: booleanArrayOf(initPdf)

        val playlist = ids.indices.map { idx ->
            PlaylistEntry(
                id = ids[idx],
                title = titles.getOrNull(idx) ?: "Lecture ${idx + 1}",
                free = frees.getOrNull(idx) ?: true,
                hasPdf = pdfs.getOrNull(idx) ?: false,
            )
        }

        val dark = UI.dark(this)
        setContent {
            ItachiTheme(dark) {
                WatchScreen(
                    initialId = initId,
                    initialTitle = initTitle,
                    subtitle = subtitle,
                    initialHasPdf = initPdf,
                    playlist = playlist,
                    onBack = { finish() },
                    onOpenPdf = { lecId, lecTitle ->
                        val i = Intent(this, PdfActivity::class.java)
                        i.putExtra("id", lecId)
                        i.putExtra("title", lecTitle)
                        startActivity(i)
                    },
                    onFallbackNative = { lecId, lecTitle, hasPdf ->
                        val i = Intent(this, PlayerActivity::class.java)
                        i.putExtra("id", lecId)
                        i.putExtra("title", lecTitle)
                        i.putExtra("subtitle", subtitle)
                        i.putExtra("pdf", hasPdf)
                        i.putExtra("ids", ids)
                        i.putExtra("titles", titles)
                        i.putExtra("frees", frees)
                        i.putExtra("pdfs", pdfs)
                        startActivity(i)
                        finish()
                    },
                )
            }
        }
    }

    data class PlaylistEntry(
        val id: Int,
        val title: String,
        val free: Boolean,
        val hasPdf: Boolean,
    )

    data class StreamOption(
        val label: String,
        val url: String,
        val kind: String,
        val hasAudio: Boolean,
    )

    @Composable
    private fun WatchScreen(
        initialId: Int,
        initialTitle: String,
        subtitle: String,
        initialHasPdf: Boolean,
        playlist: List<PlaylistEntry>,
        onBack: () -> Unit,
        onOpenPdf: (Int, String) -> Unit,
        onFallbackNative: (Int, String, Boolean) -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        var currentId by remember { mutableIntStateOf(initialId) }
        var currentTitle by remember { mutableStateOf(initialTitle) }
        var currentHasPdf by remember { mutableStateOf(initialHasPdf) }

        var loading by remember { mutableStateOf(true) }
        var errorMsg by remember { mutableStateOf("") }
        var streams by remember { mutableStateOf<List<StreamOption>>(emptyList()) }
        var selectedIdx by remember { mutableIntStateOf(0) }
        var audioUrl by remember { mutableStateOf("") }
        var speed by remember { mutableFloatStateOf(1f) }

        fun loadLecture(lecId: Int, lecTitle: String, hasPdf: Boolean) {
            currentId = lecId
            currentTitle = lecTitle
            currentHasPdf = hasPdf
            loading = true
            errorMsg = ""
            streams = emptyList()
            selectedIdx = 0
            audioUrl = ""

            Api.async(
                Api.Job { Api.playStreams(lecId, false) },
                object : Api.Callback<Models.StreamBundle> {
                    override fun onSuccess(bundle: Models.StreamBundle) {
                        val opts = mutableListOf<StreamOption>()
                        for (st in bundle.streams) {
                            if (!st.url.isNullOrBlank()) {
                                val lbl = st.label?.takeIf { it.isNotBlank() }
                                    ?: if (st.height > 0) "${st.height}p" else "Auto"
                                opts.add(
                                    StreamOption(
                                        label = lbl,
                                        url = st.url,
                                        kind = st.kind ?: "video",
                                        hasAudio = !st.kind.equals("video", ignoreCase = true),
                                    )
                                )
                            }
                        }
                        if (opts.isEmpty() && !bundle.url.isNullOrBlank()) {
                            val isHls = bundle.kind == "hls" || bundle.url.contains(".m3u8", true)
                            opts.add(
                                StreamOption(
                                    label = "Auto",
                                    url = bundle.url,
                                    kind = if (isHls) "hls" else "video",
                                    hasAudio = true,
                                )
                            )
                        }

                        // Only use WebView player when lecture has HLS or stream URL; otherwise fall back to native player
                        val hasHlsOrStream = opts.any {
                            it.kind.equals("hls", true) ||
                                it.url.contains(".m3u8", true) ||
                                it.url.startsWith("http", true)
                        }
                        if (opts.isEmpty() || !hasHlsOrStream) {
                            onFallbackNative(lecId, lecTitle, hasPdf)
                            return
                        }

                        val hlsFirst = opts.indexOfFirst {
                            it.kind.equals("hls", true) || it.url.contains(".m3u8", true)
                        }
                        val combinedFirst = opts.indexOfFirst { it.hasAudio }
                        selectedIdx = when {
                            hlsFirst >= 0 -> hlsFirst
                            combinedFirst >= 0 -> combinedFirst
                            else -> 0
                        }
                        audioUrl = bundle.audioUrl ?: ""
                        streams = opts
                        loading = false
                    }

                    override fun onError(e: Api.ApiException) {
                        loading = false
                        errorMsg = e.message ?: "Could not load video."
                    }
                },
            )
        }

        LaunchedEffect(initialId) {
            loadLecture(initialId, initialTitle, initialHasPdf)
        }

        val activeStream = streams.getOrNull(selectedIdx) ?: streams.firstOrNull()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.background)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier.size(38.dp).clickable { onBack() },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("←", color = cs.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        currentTitle,
                        color = cs.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (currentHasPdf) {
                    FilledTonalButton(
                        onClick = { onOpenPdf(currentId, currentTitle) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text("PDF", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 16:9 WebView Video Player with Default Browser Controls
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(androidx.compose.ui.graphics.Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (activeStream != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                setBackgroundColor(AndroidColor.BLACK)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowContentAccess = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.mediaPlaybackRequiresUserGesture = false
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                webViewClient = WebViewClient()
                                webChromeClient = object : WebChromeClient() {
                                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                        if (view == null) return
                                        if (customView != null) {
                                            callback?.onCustomViewHidden()
                                            return
                                        }
                                        customView = view
                                        customCallback = callback
                                        val decor = window.decorView as ViewGroup
                                        val box = FrameLayout(this@LectureWebPlayerActivity).apply {
                                            setBackgroundColor(AndroidColor.BLACK)
                                            addView(view, FrameLayout.LayoutParams(-1, -1))
                                        }
                                        fullscreenContainer = box
                                        decor.addView(box, FrameLayout.LayoutParams(-1, -1))
                                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                    }

                                    override fun onHideCustomView() {
                                        val decor = window.decorView as ViewGroup
                                        fullscreenContainer?.let { decor.removeView(it) }
                                        fullscreenContainer = null
                                        customView = null
                                        customCallback?.onCustomViewHidden()
                                        customCallback = null
                                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                    }
                                }
                            }
                        },
                        update = { wv ->
                            val sepAudio = if (!activeStream.hasAudio) audioUrl else ""
                            val payload = JSONObject().apply {
                                put("url", activeStream.url)
                                put("kind", activeStream.kind)
                                put("audio", sepAudio)
                                put("speed", speed.toDouble())
                            }.toString()
                            val prev = wv.tag as? String
                            if (prev != payload) {
                                wv.tag = payload
                                wv.loadDataWithBaseURL(
                                    "https://itachiuniverse.vercel.app/",
                                    buildPlayerHtml(activeStream.url, activeStream.kind, sepAudio, speed),
                                    "text/html",
                                    "utf-8",
                                    null,
                                )
                            }
                        },
                    )
                }

                if (loading) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = cs.primary)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Loading secure video...",
                            color = androidx.compose.ui.graphics.Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else if (errorMsg.isNotBlank()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(errorMsg, color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { loadLecture(currentId, currentTitle, currentHasPdf) }) {
                            Text("Retry")
                        }
                    }
                }
            }

            // Below Player: Quality/Speed + Lecture Playlist
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (streams.size > 1) {
                    item {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Quality:", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            streams.forEachIndexed { idx, st ->
                                FilterChip(
                                    selected = selectedIdx == idx,
                                    onClick = { selectedIdx = idx },
                                    label = { Text(st.label, fontSize = 12.sp) },
                                )
                            }
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Speed:", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        listOf(1f, 1.25f, 1.5f, 1.75f, 2f).forEach { sp ->
                            FilterChip(
                                selected = speed == sp,
                                onClick = {
                                    speed = sp
                                    webViewRef?.evaluateJavascript(
                                        "if(window.__setSpeed) window.__setSpeed($sp);",
                                        null,
                                    )
                                },
                                label = { Text("${sp}x", fontSize = 12.sp) },
                            )
                        }
                    }
                }

                item {
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Lecture Playlist (${playlist.size})",
                        color = cs.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }

                itemsIndexed(playlist, key = { _, item -> item.id }) { idx, item ->
                    val isCurrent = item.id == currentId
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isCurrent) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                if (!isCurrent) {
                                    loadLecture(item.id, item.title, item.hasPdf)
                                }
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isCurrent) cs.primary else cs.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (isCurrent) "▶" else "${idx + 1}",
                                    color = if (isCurrent) cs.onPrimary else cs.onSurface,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    color = cs.onSurface,
                                    fontSize = 14.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isCurrent) {
                                    Text(
                                        "Now Playing",
                                        color = cs.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            if (item.hasPdf) {
                                TextButton(onClick = { onOpenPdf(item.id, item.title) }) {
                                    Text("PDF", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("JavascriptInterface")
    private fun buildPlayerHtml(url: String, kind: String, audioUrl: String, speed: Float): String {
        val safeUrl = JSONObject.quote(url)
        val safeAudio = JSONObject.quote(audioUrl)
        val isHls = kind.equals("hls", true) || url.contains(".m3u8", true) || url.contains("kind=hls", true)
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
              <style>
                html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;}
                video{width:100%;height:100%;display:block;object-fit:contain;background:#000;}
                #err{position:fixed;inset:0;display:none;align-items:center;justify-content:center;color:#fff;font-family:sans-serif;font-size:13px;text-align:center;padding:16px;background:rgba(0,0,0,0.75);}
              </style>
            </head>
            <body>
              <video id="v" controls playsinline autoplay preload="auto" controlsList="nodownload"></video>
              <div id="err"></div>
              ${if (audioUrl.isNotBlank()) "<audio id=\"a\" preload=\"auto\"></audio>" else ""}
              <script>
                (function(){
                  var v = document.getElementById('v');
                  var a = document.getElementById('a');
                  var err = document.getElementById('err');
                  var u = $safeUrl;
                  var au = $safeAudio;
                  var spd = $speed;
                  window.__setSpeed = function(s){
                    spd = s;
                    v.playbackRate = s;
                    if (a) a.playbackRate = s;
                  };
                  function playDirect(){
                    v.src = u;
                    v.load();
                    v.addEventListener('loadedmetadata', function(){
                      v.playbackRate = spd;
                      v.play().catch(function(){});
                    }, {once:true});
                  }
                  v.addEventListener('error', function(){
                    err.style.display = 'flex';
                    err.textContent = 'Video failed to load. Try another quality below.';
                  });
                  if ($isHls) {
                    var sc = document.createElement('script');
                    sc.src = 'https://cdn.jsdelivr.net/npm/hls.js@1.5.17/dist/hls.min.js';
                    sc.onload = function(){
                      if (window.Hls && Hls.isSupported()) {
                        var h = new Hls({maxBufferLength:25,maxMaxBufferLength:50});
                        h.loadSource(u);
                        h.attachMedia(v);
                        h.on(Hls.Events.MANIFEST_PARSED, function(){ v.playbackRate = spd; v.play().catch(function(){}); });
                        h.on(Hls.Events.ERROR, function(_, d){ if(d && d.fatal) playDirect(); });
                      } else {
                        playDirect();
                      }
                    };
                    sc.onerror = playDirect;
                    document.head.appendChild(sc);
                  } else {
                    playDirect();
                  }
                  if (a && au) {
                    a.src = au;
                    v.addEventListener('play', function(){ a.currentTime = v.currentTime; a.playbackRate = v.playbackRate; a.play().catch(function(){}); });
                    v.addEventListener('pause', function(){ a.pause(); });
                    v.addEventListener('seeked', function(){ a.currentTime = v.currentTime; });
                    v.addEventListener('ratechange', function(){ a.playbackRate = v.playbackRate; });
                    v.addEventListener('volumechange', function(){ a.volume = v.volume; a.muted = v.muted; });
                  }
                })();
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    override fun onPause() {
        super.onPause()
        webViewRef?.evaluateJavascript("var v=document.getElementById('v');if(v)v.pause();", null)
    }

    override fun onDestroy() {
        webViewRef?.destroy()
        webViewRef = null
        super.onDestroy()
    }
}

package com.itachi.universe

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.MIcon
import com.itachi.universe.ui.outlined
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private data class DlQuality(
    val formatId: String,
    val label: String,
    val ext: String,
    val size: String,
    val kind: String,
    val directUrl: String,
    val streamUrl: String = "",
    val downloadUrl: String = "",
    val expiresAt: Long = 0L,
) {
    fun playableUrl(): String = directUrl.ifEmpty { streamUrl }
    fun fallbackProxyUrl(): String = if (streamUrl.isNotEmpty() && streamUrl != directUrl) streamUrl else "" 
}

private val thumbCache = LruCache<String, ImageBitmap>(40)

@Composable
private fun RemoteThumbnail(
    url: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var bmp by remember(url) { mutableStateOf(if (url.isNotEmpty()) thumbCache.get(url) else null) }

    LaunchedEffect(url) {
        if (url.isEmpty() || bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 10000
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
                    )
                }
                try {
                    if (conn.responseCode in 200..299) {
                        val decoded = BitmapFactory.decodeStream(conn.inputStream)
                        decoded?.asImageBitmap()
                    } else null
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                null
            }
        }
        if (loaded != null) {
            thumbCache.put(url, loaded)
            bmp = loaded
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .background(
                Brush.linearGradient(
                    listOf(cs.surfaceContainerHighest, cs.primaryContainer.copy(alpha = 0.45f)),
                ),
            ),
    ) {
        val img = bmp
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = "Preview thumbnail",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            MIcon(R.drawable.m_play, cs.onSurfaceVariant.copy(alpha = 0.6f), 28.dp)
        }
    }
}

private fun parseQualities(arr: JsonArray?): List<DlQuality> {
    if (arr == null) return emptyList()
    val out = ArrayList<DlQuality>()
    for (el in arr) {
        if (!el.isJsonObject) continue
        val o = el.asJsonObject
        val exp = try {
            if (o.has("expires_at") && !o.get("expires_at").isJsonNull) o.get("expires_at").asLong else 0L
        } catch (_: Exception) { 0L }
        out.add(
            DlQuality(
                formatId = Models.str(o, "format_id"),
                label = Models.str(o, "label").ifEmpty { "Best" },
                ext = Models.str(o, "ext").ifEmpty { "mp4" },
                size = Models.str(o, "size"),
                kind = Models.str(o, "kind"),
                directUrl = Models.str(o, "direct_url"),
                streamUrl = Models.str(o, "stream_url"),
                downloadUrl = Models.str(o, "download_url"),
                expiresAt = exp,
            ),
        )
    }
    return out
}

private fun formatBytes(b: Long): String {
    if (b <= 0L) return ""
    val mb = b / (1024.0 * 1024.0)
    return if (mb >= 1024.0) String.format("%.2f GB", mb / 1024.0)
    else if (mb >= 1.0) String.format("%.1f MB", mb)
    else "${maxOf(1L, b / 1024L)} KB"
}

private fun formatExpiry(remSec: Long): String {
    if (remSec <= 0L) return "Expired"
    val m = remSec / 60L
    val s = remSec % 60L
    return if (m >= 60L) "${m / 60L}h ${m % 60L}m" else "${m}m ${s}s"
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "$label copied!", Toast.LENGTH_SHORT).show()
}

private fun inferHeightFromLabel(label: String): Int {
    val m = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE).find(label)
    return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
}

private fun buildQualitiesJson(qualities: List<DlQuality>, audioUrl: String): String {
    val arr = JsonArray()
    for (q in qualities) {
        val u = q.playableUrl()
        if (u.isEmpty()) continue
        val o = JsonObject()
        o.addProperty("key", q.formatId)
        val resolvedKind = if (q.kind == "video" && audioUrl.isEmpty()) "combined" else q.kind.ifEmpty { "combined" }
        o.addProperty("kind", resolvedKind)
        o.addProperty("label", q.label.ifEmpty { "Auto" })
        o.addProperty("height", inferHeightFromLabel(q.label))
        o.addProperty("ext", q.ext.ifEmpty { "mp4" })
        o.addProperty("size", q.size)
        o.addProperty("url", u)
        arr.add(o)
    }
    return if (arr.size() > 0) arr.toString() else ""
}

private fun openInAppPlayer(
    ctx: Context,
    streamUrl: String,
    title: String,
    subtitle: String,
    qualities: List<DlQuality> = emptyList(),
    audioUrl: String = "",
    preBuiltQualitiesJson: String = "",
    fallbackUrl: String = "",
    savedPlaylist: List<SavedStreams.Item> = emptyList(),
    savedStartIdx: Int = 0,
) {
    val i = Intent(ctx, PlayerActivity::class.java)
    i.putExtra("id", -1)
    i.putExtra("direct_url", streamUrl)
    i.putExtra("title", title.ifEmpty { "Stream Video" })
    i.putExtra("subtitle", subtitle)
    if (audioUrl.isNotEmpty()) {
        i.putExtra("stream_audio_url", audioUrl)
    }
    if (fallbackUrl.isNotEmpty() && fallbackUrl != streamUrl) {
        i.putExtra("stream_fallback_url", fallbackUrl)
    }
    val qJson = preBuiltQualitiesJson.ifEmpty { buildQualitiesJson(qualities, audioUrl) }
    if (qJson.isNotEmpty()) {
        i.putExtra("stream_qualities_json", qJson)
    }
    if (savedPlaylist.size > 1) {
        val urls = savedPlaylist.map { it.directUrl.ifEmpty { it.streamUrl } }.toTypedArray()
        val fbs = savedPlaylist.map { it2 ->
            val o = it2.directUrl.ifEmpty { it2.streamUrl }
            if (it2.streamUrl.isNotEmpty() && it2.streamUrl != o) it2.streamUrl else ""
        }.toTypedArray()
        val auds = savedPlaylist.map { it.audioUrl }.toTypedArray()
        val quals = savedPlaylist.map { it.qualitiesJson }.toTypedArray()
        val subs = savedPlaylist.map { "${it.site} • ${it.qualityLabel}" }.toTypedArray()
        val ttls = savedPlaylist.map { it.title.ifEmpty { "Saved Video" } }.toTypedArray()
        i.putExtra("saved_playlist_urls", urls)
        i.putExtra("saved_playlist_fallbacks", fbs)
        i.putExtra("saved_playlist_audios", auds)
        i.putExtra("saved_playlist_qualities", quals)
        i.putExtra("saved_playlist_subtitles", subs)
        i.putExtra("titles", ttls)
        i.putExtra("saved_playlist_index", savedStartIdx.coerceIn(0, savedPlaylist.lastIndex))
    }
    ctx.startActivity(i)
}

private fun inferMediaType(rawType: String, ext: String): String {
    val t = rawType.trim().lowercase()
    if (t in setOf("video", "audio", "image", "document", "archive", "file")) return t
    val e = ext.trim().lowercase()
    return when {
        e in setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts", "m3u8", "3gp") -> "video"
        e in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus") -> "audio"
        e in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "avif") -> "image"
        e in setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv", "epub") -> "document"
        e in setOf("zip", "rar", "7z", "tar", "gz", "apk", "xapk", "exe", "iso") -> "archive"
        else -> "file"
    }
}

private fun mediaTypeBadge(mediaType: String, ext: String): String {
    val e = ext.trim().uppercase()
    return when (mediaType) {
        "video" -> if (e.isNotEmpty() && e != "M3U8") "VIDEO • $e" else "VIDEO"
        "audio" -> if (e.isNotEmpty()) "AUDIO • $e" else "AUDIO"
        "image" -> if (e.isNotEmpty()) "IMAGE • $e" else "IMAGE"
        "document" -> if (e.isNotEmpty()) "$e DOCUMENT" else "DOCUMENT"
        "archive" -> if (e == "APK" || e == "XAPK") "ANDROID APP ($e)" else if (e.isNotEmpty()) "$e ARCHIVE" else "ARCHIVE"
        else -> if (e.isNotEmpty()) "$e FILE" else "FILE"
    }
}

private fun extractAllUrlsFromText(text: String): List<String> {
    val rx = Regex("https?://[^\\s<>\"'\\]\\)）}]+", RegexOption.IGNORE_CASE)
    val out = LinkedHashSet<String>()
    for (m in rx.findAll(text)) {
        val clean = m.value.trimEnd('.', ',', ';', ':', '!', '?', '，', '。', '；', '：', '！', '？')
        if (clean.length >= 10) out.add(clean)
    }
    return out.toList()
}

private fun readDisplayName(ctx: Context, uri: Uri): String {
    return try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "links.txt"
    } catch (_: Exception) {
        "links.txt"
    }
}

/** Blocking extraction helper used by Check Link, Batch .txt Download/Save, and Saved Refresh. */
private fun extractMediaBlocking(rawUrl: String): JsonObject {
    val ytId = MediaLinks.youtubeId(rawUrl)
    if (ytId != null) {
        val local = YouTubeExtractor.extract(ytId)
        if (local != null && local.streams != null && local.streams.isNotEmpty()) {
            val exp = (System.currentTimeMillis() / 1000L) + 3600L
            val obj = JsonObject()
            obj.addProperty("title", local.title.ifEmpty { "YouTube Video" })
            obj.addProperty("site", "YouTube")
            obj.addProperty("media_type", "video")
            obj.addProperty("file_ext", "mp4")
            obj.addProperty("thumbnail", "https://i.ytimg.com/vi/$ytId/hqdefault.jpg")
            if (!local.audioUrl.isNullOrEmpty()) obj.addProperty("audio_url", local.audioUrl)
            val arr = JsonArray()
            for (s in local.streams) {
                val item = JsonObject()
                item.addProperty("format_id", s.key)
                item.addProperty("label", s.label.ifEmpty { "HD" })
                item.addProperty("ext", s.ext.ifEmpty { "mp4" })
                item.addProperty("size", s.size)
                item.addProperty("kind", s.kind)
                item.addProperty("direct_url", s.url)
                item.addProperty("stream_url", s.url)
                item.addProperty("download_url", s.url)
                item.addProperty("expires_at", exp)
                arr.add(item)
            }
            obj.add("qualities", arr)
            return obj
        }
    }
    return Api.dlExtract(rawUrl)
}

@Composable
fun DownloaderPage(activity: BaseActivity) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    // Top 4 header tabs: 0 = Download, 1 = Supported, 2 = Saved, 3 = Status
    var subTab by remember { mutableIntStateOf(0) }

    // Download tab state
    var urlInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var busyLabel by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Analyzed link result (preview card: thumbnail + title + quality selector + Play/Download/Original URL/Save)
    var extractedSourceUrl by remember { mutableStateOf("") }
    var extractedTitle by remember { mutableStateOf("") }
    var extractedSite by remember { mutableStateOf("") }
    var extractedThumbnail by remember { mutableStateOf("") }
    var extractedMediaType by remember { mutableStateOf("video") }
    var extractedExt by remember { mutableStateOf("mp4") }
    var extractedStreams by remember { mutableStateOf<List<DlQuality>>(emptyList()) }
    var extractedAudioUrl by remember { mutableStateOf("") }
    var selectedQualityIdx by remember { mutableIntStateOf(0) }

    // .txt batch import state
    var txtFileName by remember { mutableStateOf("") }
    var txtUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var txtSelected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var batchBusy by remember { mutableStateOf(false) }
    var batchProgress by remember { mutableStateOf("") }

    // Saved Stream URLs playlist
    var savedList by remember { mutableStateOf(SavedStreams.snapshot(ctx)) }
    var refreshingSavedId by remember { mutableStateOf<String?>(null) }

    // Private in-app downloads
    var tasks by remember { mutableStateOf(PrivateDownloads.snapshot(ctx)) }
    var nowSec by remember { mutableLongStateOf(System.currentTimeMillis() / 1000L) }
    var exportingId by remember { mutableStateOf<String?>(null) }

    // Supported sites filter
    var siteQuery by remember { mutableStateOf("") }
    var siteCategory by remember { mutableStateOf("All") }

    // Transcript & SRT Extractor state (subTab == 4)
    var srtUrlInput by remember { mutableStateOf("") }
    var srtBusy by remember { mutableStateOf(false) }
    var srtError by remember { mutableStateOf<String?>(null) }
    var srtResult by remember { mutableStateOf<SubtitleResult?>(null) }
    var srtViewMode by remember { mutableIntStateOf(0) } // 0 = Transcript, 1 = Timestamps, 2 = SRT

    fun extractSubtitles(rawUrl: String, lang: String = "auto") {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) {
            srtError = "Paste a YouTube or video URL first."
            return
        }
        srtUrlInput = clean
        srtBusy = true
        srtError = null
        activity.runJob(
            Api.Job<SubtitleResult> { SubtitleExtractor.extractBlocking(clean, lang) },
            object : Api.Callback<SubtitleResult> {
                override fun onSuccess(res: SubtitleResult) {
                    srtBusy = false
                    srtResult = res
                }
                override fun onError(e: Api.ApiException) {
                    srtBusy = false
                    srtError = e.message ?: "No subtitles or transcript found for this video."
                }
            },
        )
    }

    val txtPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res: Pair<String, List<String>> = withContext(Dispatchers.IO) {
                try {
                    val name = readDisplayName(ctx, uri)
                    val content = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
                    val links = extractAllUrlsFromText(content)
                    Pair(name, links)
                } catch (_: Exception) {
                    Pair("links.txt", emptyList<String>())
                }
            }
            if (res.second.isEmpty()) {
                Toast.makeText(ctx, "No valid http/https links found in file.", Toast.LENGTH_SHORT).show()
            } else {
                txtFileName = res.first
                txtUrls = res.second
                txtSelected = res.second.toSet()
                Toast.makeText(ctx, "${res.second.size} links loaded from ${res.first}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    DisposableEffect(Unit) {
        val dlListener: () -> Unit = { tasks = PrivateDownloads.snapshot(ctx) }
        val savedListener: () -> Unit = { savedList = SavedStreams.snapshot(ctx) }
        PrivateDownloads.addListener(dlListener)
        SavedStreams.addListener(savedListener)
        tasks = PrivateDownloads.snapshot(ctx)
        savedList = SavedStreams.snapshot(ctx)
        onDispose {
            PrivateDownloads.removeListener(dlListener)
            SavedStreams.removeListener(savedListener)
        }
    }

    LaunchedEffect(subTab) {
        while (true) {
            nowSec = System.currentTimeMillis() / 1000L
            delay(1000)
        }
    }

    fun analyzeUrl(rawUrl: String) {
        busy = true
        busyLabel = "Checking link & fetching preview..."
        errorMsg = null
        extractedStreams = emptyList()
        selectedQualityIdx = 0

        activity.runJob(
            Api.Job<JsonObject> { extractMediaBlocking(rawUrl) },
            object : Api.Callback<JsonObject> {
                override fun onSuccess(d: JsonObject) {
                    busy = false
                    val title = Models.str(d, "title").ifEmpty { "File" }
                    val site = Models.str(d, "site").ifEmpty { "Web" }
                    val thumb = Models.str(d, "thumbnail")
                    val list = parseQualities(
                        if (d.has("qualities") && d.get("qualities").isJsonArray) d.getAsJsonArray("qualities") else null,
                    ).filter { it.playableUrl().isNotEmpty() }
                    if (list.isEmpty()) {
                        errorMsg = "No downloadable file or playable stream found for this link."
                    } else {
                        val ext = Models.str(d, "file_ext").ifEmpty { list[0].ext }
                        val mType = inferMediaType(Models.str(d, "media_type"), ext)
                        extractedSourceUrl = rawUrl
                        extractedTitle = title
                        extractedSite = site
                        extractedThumbnail = thumb
                        extractedExt = ext
                        extractedMediaType = mType
                        extractedAudioUrl = Models.str(d, "audio_url")
                        extractedStreams = list
                        selectedQualityIdx = 0
                    }
                }
                override fun onError(e: Api.ApiException) {
                    busy = false
                    errorMsg = e.message ?: "Could not analyze link."
                }
            },
        )
    }

    fun startPrivateDownload(q: DlQuality, title: String, site: String, mediaType: String, openStatus: Boolean) {
        val exp = if (q.expiresAt > 0L) q.expiresAt else (System.currentTimeMillis() / 1000L) + 3600L
        PrivateDownloads.startDownload(
            ctx = ctx,
            title = title,
            site = site,
            quality = q.label,
            ext = q.ext,
            directUrl = q.directUrl,
            streamUrl = q.streamUrl,
            downloadUrl = q.downloadUrl,
            expiresAtSec = exp,
            mediaType = mediaType,
        )
        if (openStatus) subTab = 3
        Toast.makeText(ctx, "Downloading privately inside app...", Toast.LENGTH_SHORT).show()
    }

    fun validatedUrlOrToast(): String? {
        val raw = urlInput.trim()
        val match = Regex("https?://[^\\s<>\"'\\]\\)）}]+", RegexOption.IGNORE_CASE).find(raw)
        val clean = match?.value?.trimEnd('.', ',', ';', ':', '!', '?', '，', '。', '；', '：', '！', '？') ?: raw
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(ctx, "Please paste a valid http/https link first.", Toast.LENGTH_SHORT).show()
            return null
        }
        if (clean != raw) urlInput = clean
        return clean
    }

    fun selectedQuality(): DlQuality? {
        if (extractedStreams.isEmpty()) return null
        return extractedStreams[selectedQualityIdx.coerceIn(0, extractedStreams.lastIndex)]
    }

    fun playExtractedSelected() {
        val chosen = selectedQuality() ?: return
        val ordered = listOf(chosen) + extractedStreams.filter { it !== chosen }
        openInAppPlayer(
            ctx = ctx,
            streamUrl = chosen.playableUrl(),
            title = extractedTitle,
            subtitle = "${extractedSite} • ${chosen.label}",
            qualities = ordered,
            audioUrl = extractedAudioUrl,
            fallbackUrl = chosen.fallbackProxyUrl(),
        )
    }

    fun saveExtractedToPlaylist() {
        val chosen = selectedQuality() ?: return
        val ordered = listOf(chosen) + extractedStreams.filter { it !== chosen }
        SavedStreams.saveOrUpdate(
            ctx,
            SavedStreams.Item(
                sourceUrl = extractedSourceUrl.ifEmpty { urlInput.trim() },
                title = extractedTitle.ifEmpty { "Saved Video" },
                site = extractedSite.ifEmpty { "Web" },
                thumbnail = extractedThumbnail,
                mediaType = extractedMediaType,
                ext = chosen.ext.ifEmpty { extractedExt },
                qualityLabel = chosen.label.ifEmpty { "HD" },
                directUrl = chosen.directUrl.ifEmpty { chosen.streamUrl },
                streamUrl = chosen.streamUrl.ifEmpty { chosen.directUrl },
                downloadUrl = chosen.downloadUrl,
                audioUrl = extractedAudioUrl,
                qualitiesJson = buildQualitiesJson(ordered, extractedAudioUrl),
            ),
        )
        Toast.makeText(ctx, "Saved to Saved tab! Watch anytime without downloading.", Toast.LENGTH_SHORT).show()
    }

    fun runBatchSelected(downloadMode: Boolean) {
        val chosenUrls = txtUrls.filter { it in txtSelected }
        if (chosenUrls.isEmpty()) {
            Toast.makeText(ctx, "Select at least 1 link first.", Toast.LENGTH_SHORT).show()
            return
        }
        batchBusy = true
        scope.launch {
            var okCount = 0
            var failCount = 0
            for ((idx, link) in chosenUrls.withIndex()) {
                batchProgress = "${if (downloadMode) "Queueing" else "Saving"} ${idx + 1}/${chosenUrls.size}..."
                val result = withContext(Dispatchers.IO) {
                    try {
                        extractMediaBlocking(link)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (result != null) {
                    val qs = parseQualities(
                        if (result.has("qualities") && result.get("qualities").isJsonArray) result.getAsJsonArray("qualities") else null,
                    ).filter { it.playableUrl().isNotEmpty() }
                    if (qs.isNotEmpty()) {
                        val first = qs[0]
                        val title = Models.str(result, "title").ifEmpty { "Link ${idx + 1}" }
                        val site = Models.str(result, "site").ifEmpty { "Web" }
                        val thumb = Models.str(result, "thumbnail")
                        val ext = Models.str(result, "file_ext").ifEmpty { first.ext }
                        val mType = inferMediaType(Models.str(result, "media_type"), ext)
                        val audio = Models.str(result, "audio_url")
                        if (downloadMode) {
                            val exp = if (first.expiresAt > 0L) first.expiresAt else (System.currentTimeMillis() / 1000L) + 3600L
                            PrivateDownloads.startDownload(
                                ctx = ctx,
                                title = title,
                                site = site,
                                quality = first.label,
                                ext = first.ext,
                                directUrl = first.directUrl,
                                streamUrl = first.streamUrl,
                                downloadUrl = first.downloadUrl,
                                expiresAtSec = exp,
                                mediaType = mType,
                            )
                        } else {
                            SavedStreams.saveOrUpdate(
                                ctx,
                                SavedStreams.Item(
                                    sourceUrl = link,
                                    title = title,
                                    site = site,
                                    thumbnail = thumb,
                                    mediaType = mType,
                                    ext = first.ext,
                                    qualityLabel = first.label,
                                    directUrl = first.directUrl.ifEmpty { first.streamUrl },
                                    streamUrl = first.streamUrl.ifEmpty { first.directUrl },
                                    downloadUrl = first.downloadUrl,
                                    audioUrl = audio,
                                    qualitiesJson = buildQualitiesJson(qs, audio),
                                ),
                            )
                        }
                        okCount++
                    } else {
                        failCount++
                    }
                } else {
                    failCount++
                }
            }
            batchBusy = false
            batchProgress = ""
            Toast.makeText(
                ctx,
                "${if (downloadMode) "Started" else "Saved"} $okCount links" + if (failCount > 0) " ($failCount failed)" else "",
                Toast.LENGTH_LONG,
            ).show()
            if (okCount > 0) subTab = if (downloadMode) 3 else 2
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Header + 4-Segment Top Bar (Download | Supported | Saved | Status)
        val _rcDl = RemoteConfig.revision
        val allowTxt = RemoteConfig.enableTxtImport()
        val allowSaved = RemoteConfig.enableSavedTab()
        val allowCopyUrl = RemoteConfig.enableCopyStreamUrl()
        val allowGallery = RemoteConfig.enableGalleryExport()
        if (!allowSaved && subTab == 2) subTab = 0
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            Text(
                RemoteConfig.text("downloader_title", "Downloader"),
                color = cs.onSurface,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFont,
                letterSpacing = (-0.8).sp,
            )
            Spacer(Modifier.height(10.dp))
            val activeCount = tasks.count { it.status == "downloading" || it.status == "paused" }
            val savedDlCount = tasks.count { it.status == "completed" }
            val tabPairs = buildList {
                add(0 to "Download")
                add(4 to "SRT")
                add(1 to "Supported")
                if (allowSaved) add(2 to (if (savedList.isNotEmpty()) "Saved (${savedList.size})" else "Saved"))
                add(
                    3 to when {
                        activeCount > 0 -> "Status ($activeCount)"
                        savedDlCount > 0 -> "Status ($savedDlCount)"
                        else -> "Status"
                    },
                )
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    tabPairs.forEach { (idx, label) ->
                        val selected = subTab == idx
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) cs.primary else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { subTab = idx },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp),
                            ) {
                                Text(
                                    label,
                                    color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        when (subTab) {
            0 -> {
                // ---------------- 1. DOWNLOAD TAB ----------------
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = cs.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "Paste Link or Import .txt File",
                                    color = cs.onSurface,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    RemoteConfig.text("downloader_subtitle", "YouTube, TikTok, RedNote, Douyin, Kuaishou, TeraBox, Telegram & 1000+ sites"),
                                    color = cs.onSurfaceVariant,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = urlInput,
                                    onValueChange = {
                                        urlInput = it
                                        if (extractedStreams.isNotEmpty()) extractedStreams = emptyList()
                                    },
                                    placeholder = { Text(RemoteConfig.text("downloader_hint", "Paste any video/file link or share text..."), fontSize = 13.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()
                                            if (!clip.isNullOrEmpty()) {
                                                urlInput = clip
                                                extractedStreams = emptyList()
                                            } else {
                                                Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Paste Link", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (allowTxt) {
                                    OutlinedButton(
                                        onClick = { txtPicker.launch(arrayOf("text/plain", "text/*", "*/*")) },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text("Load .txt", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    }
                                    if (urlInput.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = {
                                                urlInput = ""
                                                errorMsg = null
                                                extractedStreams = emptyList()
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        ) {
                                            Text("Clear", fontSize = 12.sp)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        val clean = validatedUrlOrToast() ?: return@Button
                                        analyzeUrl(clean)
                                    },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(13.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = cs.primary,
                                        contentColor = cs.onPrimary,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (busy) "Checking Link..." else RemoteConfig.text("downloader_check_btn", "Check Link"),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }

                    // --- .TXT BATCH LINKS CARD ---
                    if (txtUrls.isNotEmpty()) {
                        item {
                            val allChecked = txtSelected.size == txtUrls.size
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                "TXT Links ($txtFileName)",
                                                color = cs.onSurface,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${txtSelected.size} of ${txtUrls.size} selected",
                                                color = cs.primary,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                txtSelected = if (allChecked) emptySet() else txtUrls.toSet()
                                            },
                                        ) {
                                            Text(if (allChecked) "Unselect All" else "Select All", fontSize = 11.5.sp)
                                        }
                                        TextButton(
                                            onClick = {
                                                txtUrls = emptyList()
                                                txtSelected = emptySet()
                                            },
                                        ) {
                                            Text("Close", fontSize = 11.5.sp)
                                        }
                                    }

                                    if (batchBusy && batchProgress.isNotEmpty()) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(10.dp))
                                            Text(batchProgress, color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Button(
                                            enabled = !batchBusy && txtSelected.isNotEmpty(),
                                            onClick = { runBatchSelected(downloadMode = true) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                            modifier = Modifier.weight(1.2f),
                                        ) {
                                            Text("Download (${txtSelected.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            enabled = !batchBusy && txtSelected.isNotEmpty(),
                                            onClick = { runBatchSelected(downloadMode = false) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Save (${txtSelected.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }

                                    Spacer(Modifier.height(8.dp))
                                    txtUrls.forEachIndexed { idx, link ->
                                        val isChecked = link in txtSelected
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    txtSelected = if (isChecked) txtSelected - link else txtSelected + link
                                                }
                                                .padding(vertical = 2.dp),
                                        ) {
                                            Checkbox(
                                                checked = isChecked,
                                                onCheckedChange = { c ->
                                                    txtSelected = if (c) txtSelected + link else txtSelected - link
                                                },
                                            )
                                            Text(
                                                "${idx + 1}. $link",
                                                color = cs.onSurface,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(
                                                onClick = {
                                                    urlInput = link
                                                    analyzeUrl(link)
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Text("Check", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (busy) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier.padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Text(busyLabel, color = cs.onSurface, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    if (errorMsg != null) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = cs.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    errorMsg ?: "",
                                    color = cs.onErrorContainer,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                    }

                    // --- PREVIEW CARD (Thumbnail + Title + Quality Select + Play / Download / Original URL / Save) ---
                    if (extractedStreams.isNotEmpty()) {
                        item {
                            val isVideo = extractedMediaType == "video"
                            val isAudio = extractedMediaType == "audio"
                            val chosen = selectedQuality() ?: extractedStreams[0]
                            val badge = mediaTypeBadge(extractedMediaType, chosen.ext.ifEmpty { extractedExt })
                            val alreadySaved = savedList.any {
                                (extractedSourceUrl.isNotEmpty() && it.sourceUrl == extractedSourceUrl) ||
                                    (chosen.directUrl.isNotEmpty() && it.directUrl == chosen.directUrl)
                            }
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    // Thumbnail preview
                                    if (extractedThumbnail.isNotEmpty() || isVideo) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(16f / 9f)
                                                .clip(RoundedCornerShape(14.dp)),
                                        ) {
                                            RemoteThumbnail(
                                                url = extractedThumbnail,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = Color.Black.copy(alpha = 0.72f),
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(8.dp),
                                            ) {
                                                Text(
                                                    "$badge • $extractedSite",
                                                    color = Color.White,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                            if (chosen.size.isNotEmpty()) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = Color.Black.copy(alpha = 0.72f),
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .padding(8.dp),
                                                ) {
                                                    Text(
                                                        chosen.size,
                                                        color = Color.White,
                                                        fontSize = 10.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                    } else {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(shape = RoundedCornerShape(10.dp), color = cs.primaryContainer) {
                                                Text(
                                                    badge,
                                                    color = cs.onPrimaryContainer,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                "$extractedSite" + if (chosen.size.isNotEmpty()) " • ${chosen.size}" else "",
                                                color = cs.onSurfaceVariant,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        Spacer(Modifier.height(8.dp))
                                    }

                                    // Title
                                    Text(
                                        extractedTitle,
                                        color = cs.onSurface,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )

                                    // Quality Selector Chips right inside Preview Card
                                    if (extractedStreams.size > 1) {
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            "Select Quality:",
                                            color = cs.onSurfaceVariant,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Row(
                                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        ) {
                                            extractedStreams.forEachIndexed { idx, q ->
                                                val isSel = idx == selectedQualityIdx
                                                Surface(
                                                    shape = RoundedCornerShape(99.dp),
                                                    color = if (isSel) cs.primary else cs.surfaceContainerHigh,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(99.dp))
                                                        .clickable { selectedQualityIdx = idx },
                                                ) {
                                                    val chipLabel = buildString {
                                                        append(q.label)
                                                        if (q.size.isNotEmpty()) append(" (${q.size})")
                                                    }
                                                    Text(
                                                        chipLabel,
                                                        color = if (isSel) cs.onPrimary else cs.onSurfaceVariant,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(14.dp))
                                    // 3 Primary Action Buttons: Play | Download | Original Stream URL
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (isVideo || isAudio) {
                                            Button(
                                                onClick = { playExtractedSelected() },
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = cs.primary,
                                                    contentColor = cs.onPrimary,
                                                ),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(
                                                    "Play",
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                startPrivateDownload(
                                                    chosen,
                                                    extractedTitle,
                                                    extractedSite,
                                                    extractedMediaType,
                                                    openStatus = true,
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = cs.secondaryContainer,
                                                contentColor = cs.onSecondaryContainer,
                                            ),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                            modifier = Modifier.weight(1.1f),
                                        ) {
                                            Text(
                                                "Download",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                            )
                                        }
                                        if (allowCopyUrl) {
                                        OutlinedButton(
                                            onClick = {
                                                copyToClipboard(
                                                    ctx,
                                                    "Original Stream URL",
                                                    chosen.directUrl.ifEmpty { chosen.streamUrl },
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                            modifier = Modifier.weight(1.15f),
                                        ) {
                                            Text(
                                                "Stream URL",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
                                        }
                                        }
                                    }

                                    if (allowSaved) {
                                    // Save Stream URL to Saved Playlist button
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedButton(
                                        onClick = { saveExtractedToPlaylist() },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            if (alreadySaved) "Saved in Playlist ✓ (Tap to Update)" else "+ Save Stream URL (Watch Later Without Downloading)",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    }
                                    if (extractedMediaType == "video" && extractedSourceUrl.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        OutlinedButton(
                                            onClick = {
                                                subTab = 4
                                                extractSubtitles(extractedSourceUrl, "auto")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                "Extract Transcript / SRT Subtitles",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                // ---------------- 2. SUPPORTED WEBSITES & APPS TAB ----------------
                val cats = listOf("All", "Video", "Social", "Audio", "TV & News", "Education", "Files")
                val filtered = SUPPORTED_SITES.filter { s ->
                    (siteCategory == "All" || s.category == siteCategory) &&
                        (siteQuery.isBlank() || s.name.contains(siteQuery, true) || s.domain.contains(siteQuery, true))
                }
                val rows = filtered.chunked(2)

                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        OutlinedTextField(
                            value = siteQuery,
                            onValueChange = { siteQuery = it },
                            placeholder = { Text("Search ${SUPPORTED_SITES.size} supported sites...", fontSize = 13.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            cats.forEach { cat ->
                                val sel = siteCategory == cat
                                Surface(
                                    shape = RoundedCornerShape(99.dp),
                                    color = if (sel) cs.primary else cs.surfaceContainerHigh,
                                    modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { siteCategory = cat },
                                ) {
                                    Text(
                                        cat,
                                        color = if (sel) cs.onPrimary else cs.onSurfaceVariant,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                    items(rows) { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { site ->
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = cs.surfaceContainerLow,
                                    modifier = Modifier
                                        .weight(1f)
                                        .outlined(RoundedCornerShape(18.dp))
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable {
                                            subTab = 0
                                            Toast.makeText(ctx, "Paste a ${site.name} link to download!", Toast.LENGTH_SHORT).show()
                                        },
                                ) {
                                    Row(
                                        Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        SiteVectorLogo(site)
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                site.name,
                                                color = cs.onSurface,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                site.domain,
                                                color = cs.onSurfaceVariant,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            2 -> {
                // ---------------- 3. SAVED STREAM URLS PLAYLIST TAB ----------------
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (savedList.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    MIcon(R.drawable.m_play, cs.onSurfaceVariant, 34.dp)
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "No saved stream URLs yet",
                                        color = cs.onSurface,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Check any video link and tap 'Save Stream URL' to watch anytime without downloading.",
                                        color = cs.onSurfaceVariant,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        items(savedList, key = { it.id }) { item ->
                            val isRefreshing = refreshingSavedId == item.id
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(20.dp)),
                            ) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        RemoteThumbnail(
                                            url = item.thumbnail,
                                            modifier = Modifier
                                                .width(104.dp)
                                                .height(62.dp)
                                                .clip(RoundedCornerShape(10.dp)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                item.title,
                                                color = cs.onSurface,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                "${item.site} • ${item.qualityLabel}",
                                                color = cs.primary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                        TextButton(
                                            onClick = { SavedStreams.remove(ctx, item.id) },
                                            contentPadding = PaddingValues(horizontal = 6.dp),
                                        ) {
                                            Text("Remove", fontSize = 11.5.sp)
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Button(
                                            onClick = {
                                                val orig = item.directUrl.ifEmpty { item.streamUrl }
                                                val fb = if (item.streamUrl.isNotEmpty() && item.streamUrl != orig) item.streamUrl else ""
                                                val sIdx = savedList.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                                                openInAppPlayer(
                                                    ctx = ctx,
                                                    streamUrl = orig,
                                                    title = item.title,
                                                    subtitle = "${item.site} • ${item.qualityLabel}",
                                                    audioUrl = item.audioUrl,
                                                    preBuiltQualitiesJson = item.qualitiesJson,
                                                    fallbackUrl = fb,
                                                    savedPlaylist = savedList,
                                                    savedStartIdx = sIdx,
                                                )
                                            },
                                            shape = RoundedCornerShape(11.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Play", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        if (item.sourceUrl.isNotEmpty()) {
                                            OutlinedButton(
                                                enabled = !isRefreshing,
                                                onClick = {
                                                    refreshingSavedId = item.id
                                                    scope.launch {
                                                        val fresh = withContext(Dispatchers.IO) {
                                                            try {
                                                                extractMediaBlocking(item.sourceUrl)
                                                            } catch (_: Exception) {
                                                                null
                                                            }
                                                        }
                                                        refreshingSavedId = null
                                                        if (fresh != null) {
                                                            val qs = parseQualities(
                                                                if (fresh.has("qualities") && fresh.get("qualities").isJsonArray)
                                                                    fresh.getAsJsonArray("qualities") else null,
                                                            ).filter { it.playableUrl().isNotEmpty() }
                                                            if (qs.isNotEmpty()) {
                                                                val q0 = qs[0]
                                                                val audio = Models.str(fresh, "audio_url")
                                                                val updated = SavedStreams.saveOrUpdate(
                                                                    ctx,
                                                                    item.copy(
                                                                        title = Models.str(fresh, "title").ifEmpty { item.title },
                                                                        thumbnail = Models.str(fresh, "thumbnail").ifEmpty { item.thumbnail },
                                                                        qualityLabel = q0.label,
                                                                        directUrl = q0.directUrl.ifEmpty { q0.streamUrl },
                                                                        streamUrl = q0.streamUrl.ifEmpty { q0.directUrl },
                                                                        downloadUrl = q0.downloadUrl,
                                                                        audioUrl = audio,
                                                                        qualitiesJson = buildQualitiesJson(qs, audio),
                                                                    ),
                                                                )
                                                                val latestSaved = SavedStreams.snapshot(ctx)
                                                                val rIdx = latestSaved.indexOfFirst { it.id == updated.id }.coerceAtLeast(0)
                                                                openInAppPlayer(
                                                                    ctx = ctx,
                                                                    streamUrl = updated.playableUrl(),
                                                                    title = updated.title,
                                                                    subtitle = "${updated.site} • ${updated.qualityLabel}",
                                                                    audioUrl = updated.audioUrl,
                                                                    preBuiltQualitiesJson = updated.qualitiesJson,
                                                                    savedPlaylist = latestSaved,
                                                                    savedStartIdx = rIdx,
                                                                )
                                                            } else {
                                                                Toast.makeText(ctx, "Could not refresh link.", Toast.LENGTH_SHORT).show()
                                                            }
                                                        } else {
                                                            Toast.makeText(ctx, "Refresh failed. Try again.", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(11.dp),
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
                                                modifier = Modifier.weight(1.1f),
                                            ) {
                                                Text(if (isRefreshing) "..." else "Refresh", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                copyToClipboard(ctx, "Original Stream URL", item.directUrl.ifEmpty { item.streamUrl })
                                            },
                                            shape = RoundedCornerShape(11.dp),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Copy URL", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val exp = (System.currentTimeMillis() / 1000L) + 3600L
                                                PrivateDownloads.startDownload(
                                                    ctx = ctx,
                                                    title = item.title,
                                                    site = item.site,
                                                    quality = item.qualityLabel,
                                                    ext = item.ext,
                                                    directUrl = item.directUrl,
                                                    streamUrl = item.streamUrl,
                                                    downloadUrl = item.downloadUrl,
                                                    expiresAtSec = exp,
                                                    mediaType = item.mediaType,
                                                )
                                                subTab = 3
                                                Toast.makeText(ctx, "Downloading privately...", Toast.LENGTH_SHORT).show()
                                            },
                                            shape = RoundedCornerShape(11.dp),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
                                            modifier = Modifier.weight(0.9f),
                                        ) {
                                            Text("DL", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            3 -> {
                // ---------------- 4. DOWNLOAD STATUS & PRIVATE VAULT TAB (WITH PAUSE / RESUME) ----------------
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (tasks.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    MIcon(R.drawable.m_download, cs.onSurfaceVariant, 34.dp)
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        "No downloads yet",
                                        color = cs.onSurface,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Downloaded videos are saved privately inside the app first. Use 'Save to Gallery' anytime to export them.",
                                        color = cs.onSurfaceVariant,
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        items(tasks, key = { it.id }) { task ->
                            val rem = (task.expiresAtSec - nowSec).coerceAtLeast(0L)
                            val isDone = task.status == "completed"
                            val isDownloading = task.status == "downloading"
                            val isPaused = task.status == "paused"
                            val isFailed = task.status == "failed"
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(20.dp)),
                            ) {
                                Column(Modifier.padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                task.title,
                                                color = cs.onSurface,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            val statusBadge = when (task.status) {
                                                "completed" -> "DOWNLOADED (PRIVATE)" +
                                                    if (task.totalBytes > 0L) " • ${formatBytes(task.totalBytes)}" else ""
                                                "downloading" -> "DOWNLOADING" +
                                                    if (task.expiresAtSec > 0L) " • Stream ${formatExpiry(rem)}" else ""
                                                "paused" -> "PAUSED"
                                                else -> task.status.uppercase()
                                            }
                                            Text(
                                                "${task.quality} • $statusBadge",
                                                color = when {
                                                    isDone -> cs.primary
                                                    isPaused -> cs.tertiary
                                                    isFailed -> cs.error
                                                    else -> cs.onSurfaceVariant
                                                },
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                        TextButton(
                                            onClick = { PrivateDownloads.cancelOrDelete(ctx, task.id) },
                                        ) {
                                            Text(if (isDownloading) "Cancel" else "Delete", fontSize = 12.sp)
                                        }
                                    }

                                    if (isDownloading || isPaused) {
                                        Spacer(Modifier.height(8.dp))
                                        LinearProgressIndicator(
                                            progress = { (task.percent.coerceIn(0, 100)) / 100f },
                                            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)),
                                        )
                                        Spacer(Modifier.height(5.dp))
                                        Text(
                                            buildString {
                                                append("${task.percent}%")
                                                if (task.downloadedBytes > 0L) append(" • ${formatBytes(task.downloadedBytes)}")
                                                if (task.totalBytes > 0L) append(" / ${formatBytes(task.totalBytes)}")
                                                if (task.detail.isNotEmpty()) append(" • ${task.detail}")
                                            },
                                            color = cs.onSurfaceVariant,
                                            fontSize = 11.5.sp,
                                        )
                                    }

                                    if (isFailed && task.error.isNotEmpty()) {
                                        Text(
                                            task.error,
                                            color = cs.error,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(top = 6.dp),
                                        )
                                    }

                                    Spacer(Modifier.height(10.dp))
                                    val playable = task.isPlayable()
                                    val exportText = PrivateDownloads.exportLabel(task)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (isDownloading) {
                                            Button(
                                                onClick = { PrivateDownloads.pauseDownload(ctx, task.id) },
                                                shape = RoundedCornerShape(12.dp),
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = cs.secondaryContainer,
                                                    contentColor = cs.onSecondaryContainer,
                                                ),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Pause", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        } else if (isPaused || isFailed) {
                                            Button(
                                                onClick = { PrivateDownloads.resumeDownload(ctx, task.id) },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text(if (isPaused) "Resume" else "Retry", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }

                                        if (playable) {
                                            Button(
                                                onClick = {
                                                    val localUri = task.localUriString()
                                                    val playUrl = if (isDone && localUri.isNotEmpty()) {
                                                        localUri
                                                    } else {
                                                        task.streamUrl.ifEmpty { task.directUrl }
                                                    }
                                                    openInAppPlayer(
                                                        ctx,
                                                        playUrl,
                                                        task.title,
                                                        if (isDone) "Offline Private • ${task.quality}" else "${task.quality} • ${task.site}",
                                                    )
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1.1f),
                                            ) {
                                                Text(
                                                    if (task.resolvedType() == "audio") "Play Audio" else "Play",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                        if (isDone && allowGallery) {
                                            OutlinedButton(
                                                enabled = exportingId != task.id,
                                                onClick = {
                                                    exportingId = task.id
                                                    scope.launch {
                                                        val res = withContext(Dispatchers.IO) {
                                                            PrivateDownloads.exportToGallery(ctx, task)
                                                        }
                                                        exportingId = null
                                                        res.onSuccess { path ->
                                                            Toast.makeText(ctx, "Saved: $path", Toast.LENGTH_LONG).show()
                                                        }.onFailure { err ->
                                                            Toast.makeText(ctx, "Save failed: ${err.message}", Toast.LENGTH_SHORT).show()
                                                        }
                                                    }
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1.2f),
                                            ) {
                                                Text(
                                                    if (exportingId == task.id) "Saving..." else exportText,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                )
                                            }
                                        } else if (!isDone && allowCopyUrl) {
                                            OutlinedButton(
                                                onClick = { copyToClipboard(ctx, "File URL", task.directUrl.ifEmpty { task.streamUrl }) },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Copy URL", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                    if (isDone && allowCopyUrl && task.directUrl.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        OutlinedButton(
                                            onClick = { copyToClipboard(ctx, "Original Stream URL", task.directUrl) },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text("Copy Original Stream URL", fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            4 -> {
                // ---------------- 5. TRANSCRIPT & SRT EXTRACTOR TAB ----------------
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = cs.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "Transcript & SRT Extractor",
                                    color = cs.onSurface,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "Paste a YouTube or video URL to extract clean Transcript, Timestamped Script, or .SRT subtitles in any available language.",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = srtUrlInput,
                                    onValueChange = { srtUrlInput = it },
                                    singleLine = true,
                                    placeholder = { Text("https://youtu.be/... or any video link", fontSize = 13.sp) },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim().orEmpty()
                                            if (clip.isNotEmpty()) {
                                                srtUrlInput = clip
                                                Toast.makeText(ctx, "Link pasted", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(ctx, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        Text("Paste", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Button(
                                        onClick = { extractSubtitles(srtUrlInput, "auto") },
                                        enabled = !srtBusy && srtUrlInput.isNotBlank(),
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (srtBusy) {
                                            CircularProgressIndicator(
                                                color = cs.onPrimary,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text("Extracting...", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        } else {
                                            Text("Extract SRT & Transcript", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                if (srtError != null) {
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        srtError!!,
                                        color = cs.error,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    val res = srtResult
                    if (res != null) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = cs.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().outlined(RoundedCornerShape(22.dp)),
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(
                                        res.title,
                                        color = cs.onSurface,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    val wordCount = remember(res.transcript) {
                                        res.transcript.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
                                    }
                                    Text(
                                        "${res.site} • ${res.languageName} • ${res.segmentCount} cues • $wordCount words",
                                        color = cs.primary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )

                                    if (res.languages.size > 1) {
                                        Spacer(Modifier.height(10.dp))
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(res.languages) { lang ->
                                                val active = lang.code.equals(res.language, ignoreCase = true) && lang.isAuto == res.isAuto
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (active) cs.primary else cs.surfaceContainerHighest,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .clickable(enabled = !srtBusy) {
                                                            extractSubtitles(srtUrlInput, lang.code)
                                                        },
                                                ) {
                                                    Text(
                                                        lang.name,
                                                        color = if (active) cs.onPrimary else cs.onSurfaceVariant,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(12.dp))
                                    // 3-way view mode: Transcript | Timestamps | SRT
                                    val modes = listOf("Transcript", "Timestamps", "SRT")
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = cs.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(Modifier.fillMaxWidth().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            modes.forEachIndexed { idx, lbl ->
                                                val sel = srtViewMode == idx
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = if (sel) cs.primary else Color.Transparent,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .clickable { srtViewMode = idx },
                                                ) {
                                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                                        Text(
                                                            lbl,
                                                            color = if (sel) cs.onPrimary else cs.onSurfaceVariant,
                                                            fontSize = 12.sp,
                                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.SemiBold,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))
                                    val activeText = when (srtViewMode) {
                                        0 -> res.transcript
                                        1 -> res.timestamped.ifEmpty { res.transcript }
                                        else -> res.srt
                                    }

                                    // Copy & Save action buttons
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                copyToClipboard(ctx, modes[srtViewMode], activeText)
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Copy ${modes[srtViewMode]}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    val saved = withContext(Dispatchers.IO) {
                                                        try {
                                                            SubtitleExtractor.saveToDownloads(ctx, res.title, "srt", res.srt)
                                                        } catch (e: Exception) {
                                                            "ERR:${e.message}"
                                                        }
                                                    }
                                                    if (saved.startsWith("ERR:")) {
                                                        Toast.makeText(ctx, saved.removePrefix("ERR:"), Toast.LENGTH_LONG).show()
                                                    } else {
                                                        Toast.makeText(ctx, "Saved .srt: $saved", Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Save .SRT", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val txtBody = if (srtViewMode == 1) res.timestamped.ifEmpty { res.transcript } else res.transcript
                                                val saved = withContext(Dispatchers.IO) {
                                                    try {
                                                        SubtitleExtractor.saveToDownloads(ctx, res.title, "txt", txtBody)
                                                    } catch (e: Exception) {
                                                        "ERR:${e.message}"
                                                    }
                                                }
                                                if (saved.startsWith("ERR:")) {
                                                    Toast.makeText(ctx, saved.removePrefix("ERR:"), Toast.LENGTH_LONG).show()
                                                } else {
                                                    Toast.makeText(ctx, "Saved .txt: $saved", Toast.LENGTH_LONG).show()
                                                }
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("Save Transcript (.TXT) to Downloads", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }

                                    Spacer(Modifier.height(12.dp))
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = cs.surfaceContainerHighest.copy(alpha = 0.65f),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                activeText.take(18000) + if (activeText.length > 18000) "\n\n... (Full text included when you Copy or Save)" else "",
                                                color = cs.onSurface,
                                                fontSize = if (srtViewMode == 2) 11.5.sp else 13.sp,
                                                lineHeight = if (srtViewMode == 2) 16.sp else 20.sp,
                                                fontFamily = if (srtViewMode == 2) FontFamily.Monospace else FontFamily.Default,
                                                modifier = Modifier.padding(12.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Crisp custom-drawn vector brand icon for each supported website/app (zero external image downloads). */
@Composable
private fun SiteVectorLogo(site: SupportedSite) {
    val bg = Brush.linearGradient(listOf(Color(site.bgColor), Color(site.bgColor2)))
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(bg),
    ) {
        when (site.key) {
            "youtube", "rumble", "streamable", "direct_video" -> {
                Canvas(Modifier.size(18.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.22f, size.height * 0.14f)
                        lineTo(size.width * 0.88f, size.height * 0.50f)
                        lineTo(size.width * 0.22f, size.height * 0.86f)
                        close()
                    }
                    drawPath(p, Color.White)
                }
            }
            "ytmusic" -> {
                Canvas(Modifier.size(22.dp)) {
                    drawCircle(Color.White, radius = size.minDimension * 0.44f, style = Stroke(width = 2.2f))
                    val p = Path().apply {
                        moveTo(size.width * 0.40f, size.height * 0.30f)
                        lineTo(size.width * 0.72f, size.height * 0.50f)
                        lineTo(size.width * 0.40f, size.height * 0.70f)
                        close()
                    }
                    drawPath(p, Color.White)
                }
            }
            "instagram" -> {
                Canvas(Modifier.size(20.dp)) {
                    drawRoundRect(
                        Color.White,
                        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    drawCircle(Color.White, radius = size.minDimension * 0.22f, style = Stroke(width = 1.8.dp.toPx()))
                    drawCircle(Color.White, radius = 1.5.dp.toPx(), center = Offset(size.width * 0.76f, size.height * 0.24f))
                }
            }
            "soundcloud" -> {
                Canvas(Modifier.size(22.dp)) {
                    val ys = listOf(0.55f, 0.35f, 0.22f, 0.40f, 0.28f)
                    ys.forEachIndexed { i, top ->
                        val x = size.width * (0.14f + i * 0.18f)
                        drawLine(
                            Color.White,
                            start = Offset(x, size.height * top),
                            end = Offset(x, size.height * 0.80f),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            "telegram" -> {
                Canvas(Modifier.size(20.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.10f, size.height * 0.48f)
                        lineTo(size.width * 0.90f, size.height * 0.14f)
                        lineTo(size.width * 0.72f, size.height * 0.86f)
                        lineTo(size.width * 0.46f, size.height * 0.62f)
                        close()
                    }
                    drawPath(p, Color.White)
                }
            }
            "googledrive", "gdrive" -> {
                Canvas(Modifier.size(20.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.50f, size.height * 0.14f)
                        lineTo(size.width * 0.88f, size.height * 0.82f)
                        lineTo(size.width * 0.12f, size.height * 0.82f)
                        close()
                    }
                    drawPath(p, Color.White, style = Stroke(width = 2.2.dp.toPx()))
                }
            }
            else -> {
                val fg = if (site.key == "snapchat" || site.key == "kick") Color(0xFF111111) else Color.White
                Text(
                    site.badgeText.ifEmpty { site.name.take(2).uppercase() },
                    color = fg,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = DisplayFont,
                )
            }
        }
    }
}

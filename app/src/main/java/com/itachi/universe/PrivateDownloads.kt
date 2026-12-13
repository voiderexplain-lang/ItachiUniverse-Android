package com.itachi.universe

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Private in-app video vault for the Downloader tab (mirrors Downloads.java's private vault).
 * - Saves videos strictly inside app-private storage (`filesDir/dl_vault`, hidden from Gallery via `.nomedia`).
 * - Persists downloaded items across app restarts (`dl_vault/index.json`) so they stay in Status tab.
 * - Downloads directly over HTTP (never flaky Android DownloadManager — fixes TikTok!) AND automatically
 *   downloads & merges HLS (.m3u8) segments into a real playable offline video (fixes Pinterest/xHamster!).
 * - Exports to the phone's Gallery ONLY when the user explicitly taps "Save to Gallery".
 */
object PrivateDownloads {
    data class Item(
        val id: String,
        val title: String,
        val site: String,
        val quality: String,
        val ext: String,
        val directUrl: String,
        val streamUrl: String,
        val downloadUrl: String = "",
        val filePath: String = "",
        val status: String = "downloading", // downloading, paused, completed, failed, cancelled
        val percent: Int = 0,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val detail: String = "",
        val expiresAtSec: Long = 0L,
        val error: String = "",
        val createdAtMs: Long = System.currentTimeMillis(),
        val mediaType: String = "video", // video, audio, image, document, archive, file
    ) {
        fun localFile(): File? = if (filePath.isNotEmpty()) File(filePath) else null
        fun localUriString(): String {
            val f = localFile()
            return if (f != null && f.exists() && f.length() > 0L) Uri.fromFile(f).toString() else ""
        }
        fun resolvedType(): String {
            val mt = mediaType.lowercase()
            if (mt in setOf("video", "audio", "image", "document", "archive", "file")) return mt
            val e = ext.lowercase()
            return when {
                e in setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "ts", "m3u8", "3gp") -> "video"
                e in setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus") -> "audio"
                e in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "avif") -> "image"
                e in setOf("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "txt", "csv", "epub") -> "document"
                e in setOf("zip", "rar", "7z", "tar", "gz", "apk", "xapk", "exe", "iso") -> "archive"
                else -> "file"
            }
        }
        fun isPlayable(): Boolean = resolvedType() == "video" || resolvedType() == "audio"
    }

    fun exportLabel(item: Item): String = when (item.resolvedType()) {
        "video", "image" -> "Save to Gallery"
        "audio" -> "Save to Music"
        else -> "Save to Downloads"
    }

    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    private val lock = Any()
    private val itemsList = ArrayList<Item>()
    private val cancelFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val pauseFlags = ConcurrentHashMap<String, AtomicBoolean>()
    private val listeners = ConcurrentHashMap.newKeySet<() -> Unit>()
    private var loaded = false

    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private fun vaultDir(ctx: Context): File {
        val d = File(ctx.applicationContext.filesDir, "dl_vault")
        if (!d.exists()) d.mkdirs()
        val nm = File(d, ".nomedia")
        if (!nm.exists()) {
            try { nm.createNewFile() } catch (_: Exception) {}
        }
        return d
    }

    private fun indexFile(ctx: Context): File = File(vaultDir(ctx), "index.json")

    fun ensureLoaded(ctx: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val f = indexFile(ctx)
            if (f.exists()) {
                try {
                    val text = f.readText(Charsets.UTF_8)
                    val type = object : TypeToken<List<Item>>() {}.type
                    val parsed: List<Item>? = gson.fromJson(text, type)
                    if (parsed != null) {
                        itemsList.clear()
                        for (it in parsed) {
                            // If app was killed mid-download, mark as paused so user can Resume
                            val fixed = if (it.status == "downloading") {
                                it.copy(status = "paused", detail = "Paused (tap Resume)", error = "")
                            } else if (it.status == "completed" && it.localUriString().isEmpty()) {
                                continue
                            } else {
                                it
                            }
                            itemsList.add(fixed)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    private fun saveIndexLocked(ctx: Context) {
        try {
            val f = indexFile(ctx)
            val tmp = File(f.parentFile, "index.json.tmp")
            tmp.writeText(gson.toJson(itemsList), Charsets.UTF_8)
            tmp.renameTo(f)
        } catch (_: Exception) {}
    }

    private fun notifyListeners() {
        mainHandler.post {
            for (l in listeners) {
                try { l() } catch (_: Exception) {}
            }
        }
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun snapshot(ctx: Context): List<Item> {
        ensureLoaded(ctx)
        synchronized(lock) { return ArrayList(itemsList) }
    }

    private fun updateItem(ctx: Context, id: String, persist: Boolean, transform: (Item) -> Item) {
        synchronized(lock) {
            val idx = itemsList.indexOfFirst { it.id == id }
            if (idx >= 0) {
                itemsList[idx] = transform(itemsList[idx])
                if (persist) saveIndexLocked(ctx)
            }
        }
        notifyListeners()
    }

    fun pauseDownload(ctx: Context, id: String) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        pauseFlags[id]?.set(true)
        updateItem(appCtx, id, persist = true) {
            if (it.status == "downloading") it.copy(status = "paused", detail = "Paused") else it
        }
    }

    fun resumeDownload(ctx: Context, id: String) {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        val item = synchronized(lock) { itemsList.firstOrNull { it.id == id } } ?: return
        if (item.status == "downloading" || item.status == "completed") return
        val outFile = item.localFile() ?: File(vaultDir(appCtx), "dl_${id}.${item.ext.ifEmpty { "mp4" }}")
        val cancel = AtomicBoolean(false)
        val pause = AtomicBoolean(false)
        cancelFlags[id] = cancel
        pauseFlags[id] = pause
        updateItem(appCtx, id, persist = true) {
            it.copy(status = "downloading", detail = "Resuming...", error = "", filePath = outFile.absolutePath)
        }
        val primaryUrl = item.downloadUrl.ifEmpty { item.streamUrl }.ifEmpty { item.directUrl }
        val fallbackUrl = if (item.directUrl.isNotEmpty() && item.directUrl != primaryUrl) item.directUrl else ""
        val isHlsHint = item.ext.equals("m3u8", ignoreCase = true) ||
            primaryUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
            item.directUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)
        launchDownloadWorker(appCtx, id, primaryUrl, fallbackUrl, isHlsHint, outFile, cancel, pause)
    }

    fun cancelOrDelete(ctx: Context, id: String) {
        ensureLoaded(ctx)
        cancelFlags[id]?.set(true)
        pauseFlags[id]?.set(false)
        var fileToDel: File? = null
        synchronized(lock) {
            val idx = itemsList.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val it = itemsList.removeAt(idx)
                fileToDel = it.localFile()
                saveIndexLocked(ctx)
            }
        }
        try { fileToDel?.delete() } catch (_: Exception) {}
        notifyListeners()
    }

    fun startDownload(
        ctx: Context,
        title: String,
        site: String,
        quality: String,
        ext: String,
        directUrl: String,
        streamUrl: String,
        downloadUrl: String,
        expiresAtSec: Long,
        mediaType: String = "video",
    ): String {
        val appCtx = ctx.applicationContext
        ensureLoaded(appCtx)
        val id = UUID.randomUUID().toString().replace("-", "").take(12)
        val rawExt = ext.trim().lowercase().replace(Regex("[^a-z0-9]"), "")
        val cleanExt = when {
            rawExt == "m3u8" -> "ts"
            rawExt.isNotEmpty() -> rawExt
            mediaType == "audio" -> "mp3"
            mediaType == "image" -> "jpg"
            mediaType == "document" -> "pdf"
            else -> "mp4"
        }
        val outFile = File(vaultDir(appCtx), "dl_${id}.$cleanExt")
        val item = Item(
            id = id,
            title = title.ifEmpty { "File" },
            site = site.ifEmpty { "Web" },
            quality = quality.ifEmpty { cleanExt.uppercase() },
            ext = cleanExt,
            directUrl = directUrl.ifEmpty { streamUrl },
            streamUrl = streamUrl.ifEmpty { directUrl },
            downloadUrl = downloadUrl.ifEmpty { streamUrl }.ifEmpty { directUrl },
            filePath = outFile.absolutePath,
            status = "downloading",
            percent = 0,
            expiresAtSec = expiresAtSec,
            mediaType = mediaType.ifEmpty { "file" },
        )
        val cancel = AtomicBoolean(false)
        val pause = AtomicBoolean(false)
        cancelFlags[id] = cancel
        pauseFlags[id] = pause
        synchronized(lock) {
            itemsList.add(0, item)
            saveIndexLocked(appCtx)
        }
        notifyListeners()

        val primaryUrl = downloadUrl.ifEmpty { streamUrl }.ifEmpty { directUrl }
        val fallbackUrl = if (directUrl.isNotEmpty() && directUrl != primaryUrl) directUrl else ""
        val isHlsHint = ext.equals("m3u8", ignoreCase = true) ||
            primaryUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true) ||
            directUrl.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

        launchDownloadWorker(appCtx, id, primaryUrl, fallbackUrl, isHlsHint, outFile, cancel, pause)
        return id
    }

    private fun launchDownloadWorker(
        appCtx: Context,
        id: String,
        primaryUrl: String,
        fallbackUrl: String,
        isHlsHint: Boolean,
        outFile: File,
        cancel: AtomicBoolean,
        pause: AtomicBoolean,
    ) {
        pool.execute {
            try {
                if (isHlsHint) {
                    downloadHlsToFile(appCtx, id, primaryUrl, outFile, cancel, pause)
                } else {
                    try {
                        downloadHttpToFile(appCtx, id, primaryUrl, outFile, cancel, pause)
                    } catch (firstErr: Exception) {
                        if (cancel.get() || pause.get()) throw firstErr
                        if (fallbackUrl.isNotEmpty()) {
                            downloadHttpToFile(appCtx, id, fallbackUrl, outFile, cancel, pause)
                        } else {
                            throw firstErr
                        }
                    }
                }
                if (cancel.get()) {
                    try { outFile.delete() } catch (_: Exception) {}
                    return@execute
                }
                if (pause.get()) {
                    val curSize = if (outFile.exists()) outFile.length() else 0L
                    updateItem(appCtx, id, persist = true) {
                        val pct = if (it.totalBytes > 0L) ((curSize * 100L) / it.totalBytes).toInt().coerceIn(0, 99) else it.percent
                        it.copy(status = "paused", percent = pct, downloadedBytes = curSize, detail = "Paused")
                    }
                    return@execute
                }
                val finalSize = outFile.length()
                if (finalSize <= 0L) throw IllegalStateException("Empty file downloaded.")
                updateItem(appCtx, id, persist = true) {
                    it.copy(
                        status = "completed",
                        percent = 100,
                        downloadedBytes = finalSize,
                        totalBytes = finalSize,
                        detail = "Saved privately in app",
                        error = "",
                    )
                }
            } catch (e: Exception) {
                if (pause.get()) {
                    val curSize = if (outFile.exists()) outFile.length() else 0L
                    updateItem(appCtx, id, persist = true) {
                        it.copy(status = "paused", downloadedBytes = curSize, detail = "Paused")
                    }
                } else {
                    if (!cancel.get()) {
                        val msg = (e.message ?: "Download failed").take(140)
                        updateItem(appCtx, id, persist = true) {
                            it.copy(status = "failed", error = msg)
                        }
                    } else {
                        try { outFile.delete() } catch (_: Exception) {}
                    }
                }
            } finally {
                cancelFlags.remove(id)
                pauseFlags.remove(id)
            }
        }
    }

    private fun openConn(urlStr: String, timeoutMs: Int = 25000, rangeStart: Long = 0L): HttpURLConnection {
        var current = urlStr
        for (hop in 0 until 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = 35000
                instanceFollowRedirects = false
                val ua = if (current.contains("googlevideo.com", ignoreCase = true)) YouTubeExtractor.activeUa() else CHROME_UA
                setRequestProperty("User-Agent", ua)
                setRequestProperty("Accept", "*/*")
                if (current.contains("/s?t=v1.", ignoreCase = true) || current.contains(".workers.dev/", ignoreCase = true)) {
                    try {
                        val u = URL(current)
                        val origin = "${u.protocol}://${u.host}"
                        setRequestProperty("Origin", origin)
                        setRequestProperty("Referer", "$origin/")
                    } catch (_: Exception) { }
                }
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrEmpty()) throw IllegalStateException("Redirect missing Location")
                current = URL(URL(current), loc).toString()
                continue
            }
            if (code >= 400) {
                conn.disconnect()
                throw IllegalStateException("Server returned HTTP $code")
            }
            return conn
        }
        throw IllegalStateException("Too many redirects")
    }

    private fun downloadHttpToFile(
        ctx: Context,
        id: String,
        urlStr: String,
        outFile: File,
        cancel: AtomicBoolean,
        pause: AtomicBoolean,
    ) {
        val existingBytes = if (outFile.exists()) outFile.length() else 0L
        var conn = openConn(urlStr, rangeStart = existingBytes)
        var appendMode = existingBytes > 0L && conn.responseCode == 206
        if (existingBytes > 0L && conn.responseCode == 416) {
            conn.disconnect()
            conn = openConn(urlStr, rangeStart = 0L)
            appendMode = false
        }
        val ctype = (conn.contentType ?: "").lowercase()
        val respLen = conn.contentLengthLong
        val total = if (appendMode && respLen > 0L) existingBytes + respLen else respLen
        try {
            val input: InputStream = conn.inputStream
            val firstBuf = ByteArray(4096)
            val firstRead = input.read(firstBuf)
            if (firstRead <= 0) throw IllegalStateException("Empty response from server")

            // Auto-detect HLS (.m3u8) even if server didn't tag ext="m3u8" (e.g. Pinterest!)
            val headStr = String(firstBuf, 0, minOf(firstRead, 64), Charsets.UTF_8).trimStart()
            if (!appendMode && (ctype.contains("mpegurl") || headStr.startsWith("#EXTM3U"))) {
                val rest = input.readBytes()
                val fullText = String(firstBuf, 0, firstRead, Charsets.UTF_8) + String(rest, Charsets.UTF_8)
                conn.disconnect()
                downloadHlsPlaylistText(ctx, id, conn.url.toString(), fullText, outFile, cancel, pause)
                return
            }

            BufferedOutputStream(FileOutputStream(outFile, appendMode), 65536).use { out ->
                out.write(firstBuf, 0, firstRead)
                var downloaded = (if (appendMode) existingBytes else 0L) + firstRead.toLong()
                val buf = ByteArray(65536)
                var lastUi = 0L
                while (!cancel.get() && !pause.get()) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    downloaded += n
                    val now = System.currentTimeMillis()
                    if (now - lastUi >= 400L) {
                        lastUi = now
                        val pct = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 99) else 0
                        updateItem(ctx, id, persist = false) {
                            it.copy(
                                percent = pct,
                                downloadedBytes = downloaded,
                                totalBytes = if (total > 0L) total else 0L,
                                detail = "",
                            )
                        }
                    }
                }
                out.flush()
            }
        } finally {
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    private fun downloadHlsToFile(
        ctx: Context,
        id: String,
        playlistUrl: String,
        outFile: File,
        cancel: AtomicBoolean,
        pause: AtomicBoolean,
    ) {
        val conn = openConn(playlistUrl)
        val text = try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } finally {
            conn.disconnect()
        }
        downloadHlsPlaylistText(ctx, id, conn.url.toString(), text, outFile, cancel, pause)
    }

    private fun downloadHlsPlaylistText(
        ctx: Context,
        id: String,
        baseUrl: String,
        playlistText: String,
        outFile: File,
        cancel: AtomicBoolean,
        pause: AtomicBoolean,
    ) {
        var currentBase = baseUrl
        var lines = playlistText.trimStart('\uFEFF').lines()

        // Unwrap up to 3 levels of master playlists (#EXT-X-STREAM-INF) picking highest bandwidth
        var depth = 0
        while (depth < 3 && lines.any { it.trim().startsWith("#EXT-X-STREAM-INF") }) {
            depth++
            var bestBw = -1L
            var bestUri: String? = null
            var pendingBw = 0L
            for (raw in lines) {
                val line = raw.trim()
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val m = Regex("BANDWIDTH=(\\d+)").find(line)
                    pendingBw = m?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                } else if (line.isNotEmpty() && !line.startsWith("#")) {
                    if (pendingBw >= bestBw || bestUri == null) {
                        bestBw = pendingBw
                        bestUri = URL(URL(currentBase), line).toString()
                    }
                    pendingBw = 0L
                }
            }
            if (bestUri == null) break
            val vConn = openConn(bestUri)
            val vText = try {
                vConn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            } finally {
                vConn.disconnect()
            }
            currentBase = vConn.url.toString()
            lines = vText.trimStart('\uFEFF').lines()
        }

        // Collect optional EXT-X-MAP init segment (for fMP4 HLS) + all media segments
        val segments = ArrayList<String>()
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-MAP:")) {
                val m = Regex("URI=\"([^\"]+)\"").find(line)
                val u = m?.groupValues?.getOrNull(1)
                if (!u.isNullOrEmpty()) segments.add(URL(URL(currentBase), u).toString())
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                segments.add(URL(URL(currentBase), line).toString())
            }
        }
        if (segments.isEmpty()) throw IllegalStateException("HLS playlist has no downloadable segments.")

        var totalBytes = 0L
        BufferedOutputStream(FileOutputStream(outFile), 65536).use { out ->
            val buf = ByteArray(32768)
            for ((idx, segUrl) in segments.withIndex()) {
                if (cancel.get() || pause.get()) return
                val sc = openConn(segUrl, timeoutMs = 20000)
                try {
                    sc.inputStream.use { ins ->
                        while (!cancel.get() && !pause.get()) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            totalBytes += n
                        }
                    }
                } finally {
                    try { sc.disconnect() } catch (_: Exception) {}
                }
                val pct = (((idx + 1) * 100) / segments.size).coerceIn(1, 99)
                updateItem(ctx, id, persist = false) {
                    it.copy(
                        percent = pct,
                        downloadedBytes = totalBytes,
                        detail = "Segment ${idx + 1}/${segments.size}",
                    )
                }
            }
            out.flush()
        }
    }

    /**
     * Copies a privately saved video into the phone's Gallery (Movies/ItachiUniverse)
     * ONLY when the user taps "Save to Gallery".
     */
    fun exportToGallery(ctx: Context, item: Item): Result<String> {
        return try {
            val src = item.localFile()
            if (src == null || !src.exists() || src.length() <= 0L) {
                return Result.failure(IllegalStateException("Private file not found."))
            }
            val safe = item.title.replace(Regex("[^a-zA-Z0-9._\\- ]+"), "_").trim().take(65).ifEmpty { "Itachi_File" }
            val ext = item.ext.lowercase().ifEmpty { "bin" }
            val outExt = if (ext == "ts") "mp4" else ext
            val displayName = "${safe}_${item.id.take(4)}.$outExt"
            val mType = item.resolvedType()
            val mime = when (outExt) {
                "mp4", "m4v" -> "video/mp4"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "wav" -> "audio/wav"
                "ogg" -> "audio/ogg"
                "flac" -> "audio/flac"
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "pdf" -> "application/pdf"
                "zip" -> "application/zip"
                "rar" -> "application/x-rar-compressed"
                "7z" -> "application/x-7z-compressed"
                "apk" -> "application/vnd.android.package-archive"
                "txt" -> "text/plain"
                "csv" -> "text/csv"
                "doc" -> "application/msword"
                "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                "ppt" -> "application/vnd.ms-powerpoint"
                "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                "xls" -> "application/vnd.ms-excel"
                "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                else -> "application/octet-stream"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = ctx.contentResolver
                val (collection, relDir) = when (mType) {
                    "video" -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_MOVIES}/ItachiUniverse"
                    "image" -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_PICTURES}/ItachiUniverse"
                    "audio" -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_MUSIC}/ItachiUniverse"
                    else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_DOWNLOADS}/ItachiUniverse"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values)
                    ?: return Result.failure(IllegalStateException("Could not create destination entry."))
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(src).use { ins -> ins.copyTo(out, 65536) }
                } ?: return Result.failure(IllegalStateException("Could not write exported file."))
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                Result.success("$relDir/$displayName")
            } else {
                val baseDir = when (mType) {
                    "video" -> Environment.DIRECTORY_MOVIES
                    "image" -> Environment.DIRECTORY_PICTURES
                    "audio" -> Environment.DIRECTORY_MUSIC
                    else -> Environment.DIRECTORY_DOWNLOADS
                }
                val dir = File(Environment.getExternalStoragePublicDirectory(baseDir), "ItachiUniverse")
                if (!dir.exists()) dir.mkdirs()
                val dst = File(dir, displayName)
                FileInputStream(src).use { ins ->
                    FileOutputStream(dst).use { out -> ins.copyTo(out, 65536) }
                }
                MediaScannerConnection.scanFile(ctx, arrayOf(dst.absolutePath), arrayOf(mime), null)
                Result.success("$baseDir/ItachiUniverse/$displayName")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

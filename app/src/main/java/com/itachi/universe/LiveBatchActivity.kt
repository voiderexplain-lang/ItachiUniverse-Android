package com.itachi.universe

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.*

/** Native viewer for AppX / Live Institute batches inside the Admin App.
 *  Supports 0ms DB-first folder tree navigation, Play in PlayerActivity, Offline Video Download,
 *  built-in native PdfActivity viewer, and direct WhatsApp/Telegram/Web LINK cards. */
class LiveBatchActivity : BaseActivity() {

    private var sessionId = 0
    private var courseId = ""
    private var courseName = "Course"
    private var instituteName = ""
    private var fwHint = "1"

    private var folderStack by mutableStateOf<List<Pair<String, String>>>(emptyList())
    private var itemsList by mutableStateOf<List<JsonObject>>(emptyList())
    private var loading by mutableStateOf(true)
    private val treeCache = java.util.concurrent.ConcurrentHashMap<String, List<JsonObject>>()
    private var treeLoaded = false
    private var busyPlayId by mutableStateOf<String?>(null)
    private val dlTick = DlTick()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionId = intent.getIntExtra("session_id", 0)
        courseId = intent.getStringExtra("course_id") ?: ""
        courseName = intent.getStringExtra("course_name") ?: "Course"
        instituteName = intent.getStringExtra("institute_name") ?: ""
        fwHint = intent.getStringExtra("fw_hint") ?: "1"
        if (sessionId <= 0 || courseId.isEmpty()) { finish(); return }

        folderStack = listOf("-1" to courseName)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)
        setContent { ItachiTheme(dark) { Root(glassOn) } }
        loadFolder("-1", false)
    }

    override fun onStart() { super.onStart(); dlTick.start() }
    override fun onStop() { super.onStop(); dlTick.stop() }

    private fun goBack() {
        if (folderStack.size > 1) {
            val next = folderStack.dropLast(1)
            folderStack = next
            loadFolder(next.last().first, false)
        } else {
            finish()
        }
    }

    private fun naturalPad(s: String): String {
        return Regex("\\d+").replace(s.trim().lowercase()) { m -> m.value.padStart(6, '0') }
    }

    private fun organizeItems(arr: JsonArray): List<JsonObject> {
        val raw = arr.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val o = el.asJsonObject
            val t = Models.str(o, "type").uppercase()
            val nm = Models.str(o, "title").trim().lowercase()
            if (t == "FOLDER" && nm == "home") null else o
        }
        // Clean organization: Folders first (sort_order + natural numeric order), then Videos, then PDFs/Links
        return raw.sortedWith(
            compareBy<JsonObject>(
                {
                    when (Models.str(it, "type").uppercase()) {
                        "FOLDER" -> 0
                        "VIDEO", "LIVE" -> 1
                        else -> 2
                    }
                },
                { Models.num(it, "sort_order") },
                { naturalPad(Models.str(it, "title")) },
            )
        )
    }

    private fun loadFolder(parentId: String, refresh: Boolean) {
        if (!refresh) {
            val hit = treeCache[parentId]
            if (!hit.isNullOrEmpty()) {
                itemsList = hit
                loading = false
                if (treeLoaded) return
            }
        }
        loading = true
        run(Api.Job {
            if (refresh || !treeLoaded) {
                if (refresh) {
                    treeCache.clear()
                    treeLoaded = false
                }
                try {
                    val treeRes = Api.liveTree(sessionId, courseId, fwHint, refresh)
                    if (treeRes.has("folders") && treeRes.get("folders").isJsonObject) {
                        val fObj = treeRes.getAsJsonObject("folders")
                        for ((pid, el) in fObj.entrySet()) {
                            if (el.isJsonArray) {
                                val organized = organizeItems(el.asJsonArray)
                                if (organized.isNotEmpty()) {
                                    treeCache[pid] = organized
                                }
                            }
                        }
                        if (treeCache.isNotEmpty()) {
                            treeLoaded = true
                            val treeHit = treeCache[parentId]
                            if (!treeHit.isNullOrEmpty()) return@Job treeHit
                        }
                    }
                } catch (_: Exception) {}
            }

            var res = Api.liveFolder(sessionId, courseId, parentId, if (parentId == "-1") fwHint else "", refresh)
            var arr = if (res.has("items") && res.get("items").isJsonArray) res.getAsJsonArray("items") else JsonArray()
            var list = organizeItems(arr)

            // Fallback to subject-wise mode ("0") if root returned empty with fwHint="1"
            if (list.isEmpty() && parentId == "-1" && fwHint != "0") {
                try {
                    res = Api.liveFolder(sessionId, courseId, "-1", "0", refresh)
                    arr = if (res.has("items") && res.get("items").isJsonArray) res.getAsJsonArray("items") else JsonArray()
                    list = organizeItems(arr)
                } catch (_: Exception) {}
            }

            if (list.isNotEmpty()) {
                treeCache[parentId] = list
            }
            list
        }, object : Api.Callback<List<JsonObject>> {
            override fun onSuccess(r: List<JsonObject>) {
                itemsList = r
                loading = false
            }
            override fun onError(e: Api.ApiException) {
                loading = false
                toast(e.message ?: "Could not load folder.")
            }
        })
    }

    private fun playLiveItem(item: JsonObject) {
        val iid = Models.str(item, "id")
        val title = Models.str(item, "title").ifEmpty { "Lecture" }
        val fw = !item.has("folder_wise") || Models.bool(item, "folder_wise")
        val yt = Models.num(item, "yt_flag")
        val vaultId = Downloads.liveVaultId(sessionId, courseId, iid)

        if (Downloads.has(this, vaultId)) {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra("id", vaultId)
                    .putExtra("title", title)
                    .putExtra("subtitle", courseName)
            )
            return
        }

        busyPlayId = iid
        run(Api.Job {
            Api.liveVideo(sessionId, courseId, iid, title, fw, yt)
        }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                busyPlayId = null
                val arr = if (r.has("streams") && r.get("streams").isJsonArray) r.getAsJsonArray("streams") else JsonArray()
                var bestUrl = ""
                for (el in arr) {
                    if (!el.isJsonObject) continue
                    val u = Models.str(el.asJsonObject, "url")
                    if (u.startsWith("http")) {
                        bestUrl = u
                        val q = Models.str(el.asJsonObject, "quality").lowercase()
                        if (q.contains("720") || q.contains("480") || q.contains("auto")) break
                    }
                }
                if (bestUrl.isEmpty()) {
                    toast("Video stream unavailable.")
                    return
                }
                startActivity(
                    Intent(this@LiveBatchActivity, PlayerActivity::class.java)
                        .putExtra("id", vaultId)
                        .putExtra("title", title)
                        .putExtra("subtitle", courseName)
                        .putExtra("direct_url", bestUrl)
                )
            }
            override fun onError(e: Api.ApiException) {
                busyPlayId = null
                toast(e.message ?: "Could not load video.")
            }
        })
    }

    private fun openExternal(url: String) {
        if (url.isBlank()) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("No app found to open link.")
        }
    }

    @Composable
    private fun Root(glassOn: Boolean) {
        val cs = MaterialTheme.colorScheme
        val curNode = folderStack.lastOrNull() ?: ("-1" to courseName)
        val tick = dlTick.value
        val defThumbV = remember { RemoteConfig.defaultThumbV().ifEmpty { if (RemoteConfig.defaultThumbUrl().isNotEmpty()) "def" else "" } }
        var defThumbBmp by remember(defThumbV) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(defThumbV) {
            if (defThumbV.isNotEmpty()) {
                Thumbs.loadPathBitmap(this@LiveBatchActivity, "def_thumb_$defThumbV", "/thumb/default?v=$defThumbV") { defThumbBmp = it }
            }
        }
        BackHandler { goBack() }

        ScreenScaffold(glassOn, "Course", curNode.second, { goBack() }) { pad ->
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "hdr_actions") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${itemsList.size} item(s)", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { loadFolder(curNode.first, true) }, enabled = !loading) {
                            Text(if (loading) "Loading..." else "Refresh", fontWeight = FontWeight.Bold)
                        }
                    }
                }

                if (loading && itemsList.isEmpty()) {
                    item(key = "ld") {
                        Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = cs.primary)
                        }
                    }
                } else if (itemsList.isEmpty()) {
                    item(key = "emp") {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("No items inside this folder.", color = cs.onSurfaceVariant, fontSize = 13.sp)
                            OutlinedButton(onClick = { loadFolder(curNode.first, true) }) {
                                Text("Refresh", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    items(itemsList, key = { "li_${Models.str(it, "id")}_${Models.str(it, "type")}" }) { itObj ->
                        val iid = Models.str(itObj, "id")
                        val title = Models.str(itObj, "title").ifEmpty { "Untitled" }
                        val type = Models.str(itObj, "type").uppercase()
                        val url = Models.str(itObj, "url")
                        val linkKind = Models.str(itObj, "link_kind").lowercase()
                        val fw = !itObj.has("folder_wise") || Models.bool(itObj, "folder_wise")
                        val yt = Models.num(itObj, "yt_flag")
                        val shape = RoundedCornerShape(20.dp)

                        when (type) {
                            "FOLDER" -> {
                                Row(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape)
                                        .clickable {
                                            folderStack = folderStack + (iid to title)
                                            loadFolder(iid, false)
                                        }
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier.size(width = 4.dp, height = 38.dp).clip(RoundedCornerShape(50)).background(cs.primary)
                                    )
                                    Box(
                                        Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(
                                            if (cs.background.red > 0.5f) Color(0xFFEEF0F6) else cs.primary.copy(alpha = 0.14f)
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) { MIcon(R.drawable.m_folder_outline, cs.primary, 22.dp) }
                                    Column(Modifier.weight(1f)) {
                                        Text(title, color = cs.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("Folder", color = cs.onSurfaceVariant, fontSize = 11.5.sp)
                                    }
                                    Text("›", color = cs.onSurfaceVariant, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            "LINK" -> {
                                val btnLabel = when (linkKind) {
                                    "whatsapp" -> "Join WhatsApp"
                                    "telegram" -> "Open Telegram"
                                    "meet" -> "Join Meeting"
                                    "form" -> "Open Form"
                                    else -> "Open Link"
                                }
                                Row(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(btnLabel, color = Color(0xFF059669), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Button(
                                        onClick = { openExternal(url) },
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) { Text(btnLabel, fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            "PDF", "TEST", "IMAGE" -> {
                                Row(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape)
                                        .clickable {
                                            if (type == "IMAGE" && url.startsWith("http")) {
                                                openExternal(url)
                                            } else {
                                                val pdfVaultId = Downloads.liveVaultId(sessionId, courseId, "pdf_$iid")
                                                val pdfUrl = Api.livePdfUrl(sessionId, courseId, iid, title, fw)
                                                startActivity(
                                                    Intent(this@LiveBatchActivity, PdfActivity::class.java)
                                                        .putExtra("id", pdfVaultId)
                                                        .putExtra("title", title)
                                                        .putExtra("subtitle", courseName)
                                                        .putExtra("direct_url", pdfUrl)
                                                )
                                            }
                                        }
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFFF59E0B).copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) { MIcon(R.drawable.m_file_pdf_box, Color(0xFFD97706), 20.dp) }
                                    Column(Modifier.weight(1f)) {
                                        Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(type, color = cs.onSurfaceVariant, fontSize = 11.sp)
                                    }
                                    Button(
                                        onClick = {
                                            if (type == "IMAGE" && url.startsWith("http")) {
                                                openExternal(url)
                                            } else {
                                                val pdfVaultId = Downloads.liveVaultId(sessionId, courseId, "pdf_$iid")
                                                val pdfUrl = Api.livePdfUrl(sessionId, courseId, iid, title, fw)
                                                startActivity(
                                                    Intent(this@LiveBatchActivity, PdfActivity::class.java)
                                                        .putExtra("id", pdfVaultId)
                                                        .putExtra("title", title)
                                                        .putExtra("subtitle", courseName)
                                                        .putExtra("direct_url", pdfUrl)
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    ) { Text("Open", fontSize = 11.5.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            else -> {
                                val vaultId = Downloads.liveVaultId(sessionId, courseId, iid)
                                val isDownloaded = remember(tick, vaultId) { Downloads.has(this@LiveBatchActivity, vaultId) }
                                val dlPct = remember(tick, vaultId) { Downloads.progress(vaultId) }
                                Column(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (defThumbBmp != null) {
                                        Box(
                                            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
                                                .clickable { playLiveItem(itObj) }
                                        ) {
                                            Image(
                                                bitmap = defThumbBmp!!.asImageBitmap(),
                                                contentDescription = title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Box(
                                            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center,
                                        ) { MIcon(R.drawable.m_play, cs.primary, 20.dp) }
                                        Column(Modifier.weight(1f)) {
                                            Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                if (isDownloaded) "Saved Offline ✓" else if (dlPct >= 0) "Downloading $dlPct%..." else type,
                                                color = if (isDownloaded) Color(0xFF059669) else cs.onSurfaceVariant,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    val hasAttachedPdf = Models.bool(itObj, "has_pdf") ||
                                        Models.bool(itObj, "tg_pdf_synced") ||
                                        Models.str(itObj, "pdf_url").isNotEmpty() ||
                                        (itObj.has("pdf_candidates") && itObj.get("pdf_candidates").isJsonArray && itObj.getAsJsonArray("pdf_candidates").size() > 0)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { playLiveItem(itObj) },
                                            enabled = busyPlayId != iid,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 8.dp),
                                        ) {
                                            Text(if (busyPlayId == iid) "Loading..." else if (isDownloaded) "Play Offline" else "Play", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        if (hasAttachedPdf) {
                                            OutlinedButton(
                                                onClick = {
                                                    val pdfVaultId = Downloads.liveVaultId(sessionId, courseId, "pdf_$iid")
                                                    val pdfUrl = Api.livePdfUrl(sessionId, courseId, iid, title, fw)
                                                    startActivity(
                                                        Intent(this@LiveBatchActivity, PdfActivity::class.java)
                                                            .putExtra("id", pdfVaultId)
                                                            .putExtra("title", title)
                                                            .putExtra("subtitle", courseName)
                                                            .putExtra("direct_url", pdfUrl)
                                                    )
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            ) {
                                                Text("PDF", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                if (dlPct >= 0) {
                                                    Downloads.cancel(vaultId)
                                                    toast("Download cancelled")
                                                } else if (isDownloaded) {
                                                    toast("Already saved offline")
                                                } else {
                                                    toast("Downloading video...")
                                                    Downloads.startLiveVideo(
                                                        this@LiveBatchActivity, sessionId, courseId, iid,
                                                        title, courseName, fw, yt,
                                                    ) { err -> if (alive()) toast(err) }
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 8.dp),
                                        ) {
                                            Text(
                                                when {
                                                    isDownloaded -> "Saved ✓"
                                                    dlPct >= 0 -> "Cancel ($dlPct%)"
                                                    else -> "Download"
                                                },
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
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

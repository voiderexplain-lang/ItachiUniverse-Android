package com.itachi.universe

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.*

/** Dedicated full-screen page for each Home category (Courses, Anime, Movies, Drama, eBooks, More)
 *  with built-in Search and Multi-Select Download (In-App or Telegram OTP Bot). */
class CategoryActivity : BaseActivity() {

    private fun collectVideoIds(batch: Models.Batch): List<Triple<Int, String, Boolean>> {
        val out = ArrayList<Triple<Int, String, Boolean>>()
        fun addUnit(u: Models.UnitItem) {
            for (l in u.lectures) if (l.hasVideo) out.add(Triple(l.id, l.title, l.hasPdf))
        }
        addUnit(batch.direct)
        for (s in batch.subjects) {
            addUnit(s.direct)
            for (u in s.units) addUnit(u)
        }
        return out
    }

    private fun openTelegramBotDownload(ids: List<Int>) {
        if (ids.isEmpty()) { toast("No downloadable videos selected."); return }
        val bot = RemoteConfig.otpBotUsername()
        if (bot.isEmpty()) {
            toast("Telegram download bot is not configured on server.")
            return
        }
        val payload = ids.take(10).joinToString("_")
        val url = "https://t.me/$bot?start=dl_$payload"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("Could not open Telegram.")
        }
    }

    private fun startInAppBatchDownload(items: List<Triple<Int, String, Boolean>>, folderName: String) {
        if (items.isEmpty()) { toast("No downloadable videos selected."); return }
        if (Access.isDemo()) { toast("Premium required for downloads."); return }
        var started = 0
        for ((id, title, hasPdf) in items) {
            if (!Downloads.has(this, id)) {
                Downloads.start(this, id, title, folderName, hasPdf) { msg ->
                    if (alive()) toast(msg)
                }
                started++
            }
        }
        if (started > 0) toast("Downloading $started video(s)...")
        else toast("Selected videos are already downloaded.")
    }

    private fun playLiveFeedItem(item: JsonObject) {
        val sid = Models.num(item, "session_id")
        val cid = Models.str(item, "course_id")
        val iid = Models.str(item, "item_id")
        val title = Models.str(item, "title").ifEmpty { "Class" }
        val courseName = Models.str(item, "course_name").ifEmpty { Models.str(item, "institute_name") }
        val fw = !item.has("folder_wise") || Models.bool(item, "folder_wise")
        val yt = Models.num(item, "yt_flag")
        val type = Models.str(item, "type").uppercase()
        if (type == "PDF") {
            val pdfVaultId = Downloads.liveVaultId(sid, cid, "pdf_$iid")
            startActivity(
                Intent(this, PdfActivity::class.java)
                    .putExtra("id", pdfVaultId)
                    .putExtra("title", title)
                    .putExtra("subtitle", courseName)
                    .putExtra("direct_url", Api.livePdfUrl(sid, cid, iid, title, fw))
            )
            return
        }
        val vaultId = Downloads.liveVaultId(sid, cid, iid)
        if (Downloads.has(this, vaultId)) {
            startActivity(Intent(this, PlayerActivity::class.java).putExtra("id", vaultId).putExtra("title", title).putExtra("subtitle", courseName))
            return
        }
        toast("Loading stream...")
        run(Api.Job { Api.liveVideo(sid, cid, iid, title, fw, yt) }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                val arr = if (r.has("streams") && r.get("streams").isJsonArray) r.getAsJsonArray("streams") else JsonArray()
                var bestUrl = ""
                for (el in arr) {
                    if (!el.isJsonObject) continue
                    val u = Models.str(el.asJsonObject, "url")
                    if (u.startsWith("http")) { bestUrl = u; break }
                }
                if (bestUrl.isEmpty()) { toast("Stream not ready yet."); return }
                startActivity(
                    Intent(this@CategoryActivity, PlayerActivity::class.java)
                        .putExtra("id", vaultId)
                        .putExtra("title", title)
                        .putExtra("subtitle", courseName)
                        .putExtra("direct_url", bestUrl)
                )
            }
            override fun onError(e: Api.ApiException) { toast(e.message ?: "Could not open class.") }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val catKey = (intent.getStringExtra("cat") ?: "courses").lowercase()
        val catTitle = when (catKey) {
            "courses" -> "Courses"
            "live" -> "Live"
            "tests" -> "Tests"
            "syllabus" -> "Syllabus"
            "notice" -> "Notice"
            "study_material" -> "Study Material"
            "pyq" -> "PYQ Bank"
            else -> "All Courses"
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }

        setContent {
            ItachiTheme(dark) {
                val cs = MaterialTheme.colorScheme
                var query by remember { mutableStateOf("") }
                var selectMode by remember { mutableStateOf(false) }
                val selectedBatchIds = remember { mutableStateListOf<Int>() }

                val allowApp = RemoteConfig.categoryDownloadInApp(catKey)
                val allowTg = RemoteConfig.categoryDownloadByTelegram(catKey)
                val canDownload = allowApp || allowTg

                val studyData = if (catKey == "tests") rememberStudyFolderData(null, null, null) else StudyFolderData(loaded = true)
                var allAdminLive by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var liveBatches by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var liveNow by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var upcomingLive by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var todayNew by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
                var announceText by remember { mutableStateOf("") }
                var announceLink by remember { mutableStateOf("") }
                var feedLoading by remember { mutableStateOf(catKey in listOf("live", "notice")) }
                var reloadTick by remember { mutableIntStateOf(0) }

                LaunchedEffect(catKey, reloadTick) {
                    val forceFeed = reloadTick > 0 || catKey == "live"
                    if (catKey in listOf("live", "notice")) feedLoading = true
                    run(Api.Job {
                        val allLb = if (catKey in listOf("courses", "all", "live")) {
                            try {
                                val obj = Api.liveBatches(reloadTick > 0)
                                val arr = if (obj.has("admin_batches") && obj.get("admin_batches").isJsonArray) obj.getAsJsonArray("admin_batches") else JsonArray()
                                arr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                            } catch (_: Exception) { emptyList() }
                        } else emptyList()

                        val topLb = allLb.filter { lb ->
                            val hasParents = (lb.has("parent_batch_ids") && lb.get("parent_batch_ids").isJsonArray && lb.getAsJsonArray("parent_batch_ids").size() > 0) || Models.num(lb, "parent_batch_id") > 0
                            val lbCat = Models.str(lb, "category").ifEmpty { "courses" }
                            !hasParents && (catKey == "all" || lbCat.equals(catKey, ignoreCase = true))
                        }

                        val feedObj = if (catKey == "live" || catKey == "notice") {
                            try { Api.liveFeed(forceFeed) } catch (_: Exception) { JsonObject() }
                        } else JsonObject()

                        val annObj = if (catKey == "notice") {
                            try { Api.announce() } catch (_: Exception) { JsonObject() }
                        } else JsonObject()

                        listOf(allLb, topLb, feedObj, annObj)
                    }, object : Api.Callback<List<Any>> {
                        @Suppress("UNCHECKED_CAST")
                        override fun onSuccess(r: List<Any>) {
                            allAdminLive = r[0] as List<JsonObject>
                            liveBatches = r[1] as List<JsonObject>
                            val f = r[2] as JsonObject
                            liveNow = (if (f.has("live_now") && f.get("live_now").isJsonArray) f.getAsJsonArray("live_now") else JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                            upcomingLive = (if (f.has("upcoming_live") && f.get("upcoming_live").isJsonArray) f.getAsJsonArray("upcoming_live") else JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                            todayNew = (if (f.has("today_new") && f.get("today_new").isJsonArray) f.getAsJsonArray("today_new") else JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                            val ann = r[3] as JsonObject
                            announceText = Models.str(ann, "text")
                            announceLink = Models.str(ann, "link")
                            feedLoading = false
                        }
                        override fun onError(e: Api.ApiException) {
                            feedLoading = false
                        }
                    })
                }
                val allInCat = remember(Catalog.batches.size, catKey) {
                    Catalog.batches.mapIndexedNotNull { idx, b ->
                        if (!b.isDirectRoot() && (catKey == "all" || b.category.equals(catKey, ignoreCase = true))) idx to b else null
                    }
                }
                val directLectures = remember(Catalog.batches.size, catKey) {
                    val out = ArrayList<Models.Lecture>()
                    for (b in Catalog.batches) {
                        if (b.isDirectRoot() && (catKey == "all" || b.category.equals(catKey, ignoreCase = true))) {
                            out.addAll(b.direct.lectures)
                        }
                    }
                    out
                }
                val q = query.trim().lowercase()
                val filtered = remember(allInCat, q) {
                    if (q.isEmpty()) allInCat
                    else allInCat.filter { (_, b) ->
                        b.name.lowercase().contains(q) ||
                            b.subjects.any { s ->
                                s.name.lowercase().contains(q) ||
                                    s.direct.lectures.any { it.title.lowercase().contains(q) } ||
                                    s.units.any { u -> u.name.lowercase().contains(q) || u.lectures.any { it.title.lowercase().contains(q) } }
                            } ||
                            b.direct.lectures.any { it.title.lowercase().contains(q) }
                    }
                }
                val filteredDirect = remember(directLectures, q) {
                    if (q.isEmpty()) directLectures else directLectures.filter { it.title.lowercase().contains(q) }
                }
                val filteredTests = remember(studyData.tests, q) {
                    if (q.isEmpty()) studyData.tests else studyData.tests.filter { it.title.lowercase().contains(q) }
                }
                val isPoster = false

                Box(Modifier.fillMaxSize().background(cs.background)) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier.size(40.dp)
                                    .clip(CircleShape)
                                    .background(cs.surfaceContainerHigh.copy(alpha = 0.85f))
                                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                    .clickable { finish() },
                                contentAlignment = Alignment.Center,
                            ) {
                                MIcon(R.drawable.m_arrow_left, cs.onSurface, 20.dp)
                            }
                            Text(
                                catTitle,
                                color = cs.onSurface,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = DisplayFont,
                                modifier = Modifier.weight(1f),
                            )
                            if (catKey in listOf("live", "notice", "courses", "all")) {
                                Text(
                                    if (feedLoading) "..." else "Refresh",
                                    color = cs.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(cs.primaryContainer.copy(alpha = 0.7f))
                                        .clickable(enabled = !feedLoading) { reloadTick++ }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                            if (canDownload && filtered.isNotEmpty()) {
                                val label = if (selectMode) {
                                    if (selectedBatchIds.isEmpty()) "Cancel" else "${selectedBatchIds.size} Selected"
                                } else "Select"
                                Text(
                                    label,
                                    color = if (selectMode) cs.onPrimary else cs.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (selectMode) cs.primary else cs.primaryContainer.copy(alpha = 0.7f))
                                        .clickable {
                                            if (selectMode) {
                                                selectMode = false
                                                selectedBatchIds.clear()
                                            } else {
                                                selectMode = true
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }

                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search in $catTitle") },
                            leadingIcon = { MIcon(R.drawable.m_magnify, cs.onSurfaceVariant, 20.dp) },
                            singleLine = true,
                            shape = RoundedCornerShape(28.dp),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                        )

                        Spacer(Modifier.height(8.dp))

                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 110.dp),
                        ) {
                            val hasLiveFeed = catKey == "live" && (liveNow.isNotEmpty() || upcomingLive.isNotEmpty())
                            val hasNoticeFeed = catKey == "notice" && (announceText.isNotEmpty() || todayNew.isNotEmpty())
                            val filteredLiveBatches = if (q.isEmpty()) liveBatches else liveBatches.filter { Models.str(it, "name").lowercase().contains(q) || Models.str(it, "institute_name").lowercase().contains(q) }
                            if (feedLoading && filtered.isEmpty() && filteredDirect.isEmpty() && filteredTests.isEmpty() && filteredLiveBatches.isEmpty() && !hasLiveFeed && !hasNoticeFeed) {
                                item(key = "feed_loading") {
                                    Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = cs.primary)
                                    }
                                }
                            } else if (filtered.isEmpty() && filteredDirect.isEmpty() && filteredTests.isEmpty() && filteredLiveBatches.isEmpty() && !hasLiveFeed && !hasNoticeFeed) {
                                item(key = "empty") {
                                    Column(
                                        Modifier.fillMaxWidth().padding(top = 36.dp)
                                            .background(cs.surfaceContainerHigh.copy(alpha = 0.75f), RoundedCornerShape(24.dp))
                                            .outlined(RoundedCornerShape(24.dp))
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            if (q.isNotEmpty()) "No results found" else if (catKey == "more") "Coming Soon" else "No $catTitle yet",
                                            color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp, fontFamily = DisplayFont,
                                        )
                                        Text(
                                            if (q.isNotEmpty()) "Try another search keyword."
                                            else "Nothing published yet. Check back soon!",
                                            color = cs.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            } else {
                                // 1. LIVE CLASSES ONLY (Live Now + Scheduled — NO todayNew recorded videos!)
                                if (catKey == "live") {
                                    if (liveNow.isNotEmpty()) {
                                        item(key = "lv_now_hdr") { SectionTitle("Live Right Now (${liveNow.size})") }
                                        liveNow.forEach { lv ->
                                            item(key = "lvn_${Models.str(lv, "item_key")}") {
                                                val shape = RoundedCornerShape(20.dp)
                                                Row(
                                                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).cardSurface(shape)
                                                        .clickable { playLiveFeedItem(lv) }.padding(14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(Models.str(lv, "title"), color = cs.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                        Text("${Models.str(lv, "institute_name")} • ${Models.str(lv, "course_name")}", color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                        val st = Models.str(lv, "scheduled_at")
                                                        if (st.isNotEmpty()) Text(st, color = cs.primary, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                                    }
                                                    Surface(color = cs.primary, shape = RoundedCornerShape(50)) {
                                                        Text("JOIN LIVE", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (upcomingLive.isNotEmpty()) {
                                        item(key = "lv_upc_hdr") { SectionTitle("Scheduled Live Classes (${upcomingLive.size})") }
                                        upcomingLive.forEach { lv ->
                                            item(key = "lvu_${Models.str(lv, "item_key")}") {
                                                val shape = RoundedCornerShape(20.dp)
                                                Row(
                                                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).cardSurface(shape)
                                                        .clickable { playLiveFeedItem(lv) }.padding(14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(Models.str(lv, "title"), color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                        Text("${Models.str(lv, "institute_name")} • ${Models.str(lv, "scheduled_at")}", color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    Surface(color = Color(0xFFF59E0B).copy(alpha = 0.16f), shape = RoundedCornerShape(50)) {
                                                        Text("SCHEDULED", color = Color(0xFFD97706), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 2. NOTICE SECTION: Pinned Announcement + ALL Newly Added Lectures/PDFs (today_new)
                                if (catKey == "notice") {
                                    if (announceText.isNotEmpty()) {
                                        item(key = "nt_ann") {
                                            val shape = RoundedCornerShape(20.dp)
                                            Column(
                                                Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(shape).cardSurface(shape).padding(14.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text("PINNED NOTICE", color = cs.primary, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                                                Text(announceText, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                                if (announceLink.isNotEmpty()) {
                                                    TextButton(onClick = {
                                                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(announceLink))) } catch (_: Exception) {}
                                                    }) { Text("Open Link", fontWeight = FontWeight.Bold) }
                                                }
                                            }
                                        }
                                    }
                                    if (todayNew.isNotEmpty()) {
                                        item(key = "nt_new_hdr") { SectionTitle("Newly Added Lectures & Notes (${todayNew.size})") }
                                        todayNew.forEach { nw ->
                                            item(key = "ntn_${Models.str(nw, "item_key")}") {
                                                val isPdf = Models.str(nw, "type").equals("PDF", ignoreCase = true)
                                                val shape = RoundedCornerShape(20.dp)
                                                Row(
                                                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(shape).cardSurface(shape)
                                                        .clickable { playLiveFeedItem(nw) }.padding(14.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(Models.str(nw, "title"), color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                        val sub = listOf(Models.str(nw, "institute_name"), Models.str(nw, "course_name"), Models.str(nw, "folder_path")).filter { it.isNotEmpty() }.joinToString(" • ")
                                                        if (sub.isNotEmpty()) Text(sub, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    Surface(color = Color(0xFF10B981).copy(alpha = 0.16f), shape = RoundedCornerShape(50)) {
                                                        Text(if (isPdf) "NEW PDF" else "NEW", color = Color(0xFF059669), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // 3. TOP-LEVEL LIVE INSTITUTE BATCHES (Synced with Portal App)
                                if (filteredLiveBatches.isNotEmpty()) {
                                    item(key = "cat_live_hdr") { SectionTitle("Extracted / Live Batches (${filteredLiveBatches.size})") }
                                    filteredLiveBatches.forEach { lb ->
                                        val sid = Models.num(lb, "session_id")
                                        val cid = Models.str(lb, "course_id")
                                        val nm = Models.str(lb, "name")
                                        val inst = Models.str(lb, "institute_name")
                                        val extCnt = Models.num(lb, "extracted_count")
                                        val fw = Models.str(lb, "folder_wise_course").ifEmpty { "1" }
                                        val tv = Models.str(lb, "thumb_v").ifEmpty { RemoteConfig.defaultThumbV() }
                                        item(key = "clb_${sid}_$cid") {
                                            val ctx = LocalContext.current
                                            val shape = RoundedCornerShape(24.dp)
                                            var lbBmp by remember(sid, cid, tv) { mutableStateOf<Bitmap?>(null) }
                                            LaunchedEffect(sid, cid, tv) {
                                                if (tv.isNotEmpty()) {
                                                    val path = "/api/live/batch-thumb?session_id=$sid&course_id=${java.net.URLEncoder.encode(cid, "UTF-8")}&v=$tv"
                                                    Thumbs.loadPathBitmap(ctx, "lb_${sid}_${cid}_$tv", path) { lbBmp = it }
                                                }
                                            }
                                            Column(
                                                Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(shape).cardSurface(shape)
                                                    .clickable {
                                                        startActivity(
                                                            Intent(this@CategoryActivity, LiveBatchActivity::class.java)
                                                                .putExtra("session_id", sid)
                                                                .putExtra("course_id", cid)
                                                                .putExtra("course_name", nm)
                                                                .putExtra("institute_name", inst)
                                                                .putExtra("fw_hint", fw)
                                                        )
                                                    }
                                                    .padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                if (lbBmp != null) {
                                                    Image(
                                                        bitmap = lbBmp!!.asImageBitmap(),
                                                        contentDescription = nm,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)),
                                                    )
                                                }
                                                Row(
                                                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    if (lbBmp == null) {
                                                        Box(
                                                            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(cs.primary),
                                                            contentAlignment = Alignment.Center,
                                                        ) { MIcon(R.drawable.m_folder_outline, Color.White, 22.dp) }
                                                    }
                                                    Column(Modifier.weight(1f)) {
                                                        Text(nm, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                        Text(inst + (if (extCnt > 0) " • $extCnt videos" else ""), color = cs.primary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    Text("›", color = cs.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (false && isPoster) {
                                filtered.chunked(2).forEach { pair ->
                                    item(key = "pg_${pair.first().second.id}") {
                                        Row(
                                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            pair.forEach { (idx, b) ->
                                                val sel = selectedBatchIds.contains(b.id)
                                                PosterCard(
                                                    batch = b,
                                                    selectMode = selectMode,
                                                    selected = sel,
                                                    onClick = {
                                                        if (selectMode) {
                                                            if (sel) selectedBatchIds.remove(b.id) else selectedBatchIds.add(b.id)
                                                        } else {
                                                            startActivity(Intent(this@CategoryActivity, SubjectsActivity::class.java).putExtra("b", idx))
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else {
                                // 1. Direct Objective Tests (when inside Tests card)
                                filteredTests.forEach { t ->
                                    item(key = "dt_${t.id}") {
                                        Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                            StudyTestCard(item = t, caption = catTitle)
                                        }
                                    }
                                }
                                // 2. Direct Files (PDF / Video published directly inside this card)
                                filteredDirect.forEach { lec ->
                                    item(key = "dl_${lec.id}") {
                                        val shape = RoundedCornerShape(22.dp)
                                        Row(
                                            Modifier.fillMaxWidth().padding(bottom = 10.dp)
                                                .cardSurface(shape).clip(shape)
                                                .clickable {
                                                    if (lec.hasVideo) {
                                                        val i = Intent(this@CategoryActivity, PlayerActivity::class.java)
                                                        i.putExtra("id", lec.id)
                                                        i.putExtra("title", lec.title)
                                                        i.putExtra("subtitle", catTitle)
                                                        i.putExtra("pdf", lec.hasPdf)
                                                        startActivity(i)
                                                    } else if (lec.hasPdf) {
                                                        val i = Intent(this@CategoryActivity, PdfActivity::class.java)
                                                        i.putExtra("id", lec.id)
                                                        i.putExtra("title", lec.title)
                                                        i.putExtra("subtitle", catTitle)
                                                        startActivity(i)
                                                    }
                                                }
                                                .padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Box(
                                                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                                                    .background(cs.primary.copy(alpha = 0.14f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                MIcon(if (lec.hasVideo) R.drawable.m_play else R.drawable.m_book_open_variant_outline, cs.primary, 22.dp)
                                            }
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(lec.title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                    if (lec.isNew) {
                                                        Text(
                                                            "NEW",
                                                            color = Color.White,
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Black,
                                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFFEF4444)).padding(horizontal = 6.dp, vertical = 2.dp),
                                                        )
                                                    }
                                                }
                                                val meta = listOfNotNull(
                                                    if (lec.hasVideo) "Video" else null,
                                                    if (lec.hasPdf) "PDF" else null,
                                                    if (lec.free) "FREE" else null,
                                                ).joinToString("  ·  ")
                                                if (meta.isNotEmpty()) {
                                                    Text(meta, color = cs.onSurfaceVariant, fontSize = 12.sp)
                                                }
                                            }
                                            Text("›", color = cs.onSurfaceVariant, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                // 3. Folders inside this category
                                filtered.forEach { (idx, b) ->
                                    item(key = "cf_${b.id}") {
                                        val sel = selectedBatchIds.contains(b.id)
                                        val linkedForBatch = allAdminLive.filter { lb ->
                                            var m = Models.num(lb, "parent_batch_id") == b.id
                                            if (!m && lb.has("parent_batch_ids") && lb.get("parent_batch_ids").isJsonArray) {
                                                for (pe in lb.getAsJsonArray("parent_batch_ids")) {
                                                    if (runCatching { pe.asInt }.getOrNull() == b.id) { m = true; break }
                                                }
                                            }
                                            m
                                        }
                                        val totalFoldersCnt = b.subjects.size + linkedForBatch.size
                                        val totalFilesCnt = b.lectures() + linkedForBatch.sumOf { Models.num(it, "extracted_count") }
                                        val fPills = buildList {
                                            if (b.isNew) add("NEW")
                                            if (b.price > 0) add("₹${b.price}")
                                            if ("admin".equals(b.visibility, true)) add("PRIVATE")
                                            add("$totalFoldersCnt folders")
                                            add("$totalFilesCnt files")
                                        }
                                        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                                            FolderCard(
                                                title = b.name,
                                                pills = fPills,
                                                kind = "batch", id = b.id, thumbV = b.thumbV,
                                                tint = Color(b.tint or 0xFF000000.toInt()),
                                                icon = if (catKey == "ebooks") R.drawable.m_book_open_variant_outline else R.drawable.m_folder_outline,
                                                onClick = {
                                                    if (selectMode) {
                                                        if (sel) selectedBatchIds.remove(b.id) else selectedBatchIds.add(b.id)
                                                    } else {
                                                        startActivity(Intent(this@CategoryActivity, SubjectsActivity::class.java).putExtra("b", idx))
                                                    }
                                                },
                                            )
                                            if (selectMode) {
                                                Box(
                                                    Modifier.align(Alignment.TopEnd).padding(10.dp)
                                                        .size(26.dp)
                                                        .clip(CircleShape)
                                                        .background(if (sel) cs.primary else Color.Black.copy(alpha = 0.45f))
                                                        .border(1.5.dp, Color.White, CircleShape),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    if (sel) Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (selectMode && selectedBatchIds.isNotEmpty() && canDownload) {
                        val chosenBatches = Catalog.batches.filter { selectedBatchIds.contains(it.id) }
                        val allItems = chosenBatches.flatMap { collectVideoIds(it) }
                        Row(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(28.dp))
                                .background(cs.surfaceContainerHigh.copy(alpha = 0.94f))
                                .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(28.dp))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (allowTg) {
                                Button(
                                    onClick = {
                                        openTelegramBotDownload(allItems.map { it.first })
                                        selectMode = false
                                        selectedBatchIds.clear()
                                    },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF229ED9), contentColor = Color.White),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Telegram (${allItems.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                            if (allowApp) {
                                Button(
                                    onClick = {
                                        startInAppBatchDownload(allItems, catTitle)
                                        selectMode = false
                                        selectedBatchIds.clear()
                                    },
                                    shape = RoundedCornerShape(22.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("In App (${allItems.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PosterCard(
        batch: Models.Batch,
        selectMode: Boolean,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val ctx = LocalContext.current
        val cs = MaterialTheme.colorScheme
        var bmp by remember(batch.id, batch.thumbV) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(batch.id, batch.thumbV) {
            if (batch.thumbV.isNotEmpty()) {
                Thumbs.loadFolderBitmap(ctx, "batch", batch.id, batch.thumbV) { bmp = it }
            }
        }
        val shape = RoundedCornerShape(22.dp)
        Box(
            modifier = modifier
                .aspectRatio(0.75f)
                .clip(shape)
                .background(Color(batch.tint or 0xFF000000.toInt()))
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) cs.primary else Color.White.copy(alpha = 0.28f),
                    shape = shape,
                )
                .clickable(onClick = onClick),
        ) {
            bmp?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = batch.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.80f)))
                )
            )
            if (selectMode) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (selected) cs.primary else Color.Black.copy(alpha = 0.45f))
                        .border(1.5.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(
                Modifier.align(Alignment.BottomStart).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    batch.name,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = DisplayFont,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text("${batch.lectures()} videos", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
            }
        }
    }
}

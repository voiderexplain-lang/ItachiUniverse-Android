package com.itachi.universe

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.*

/** Manage batches > subjects > units > lectures. */
class AdminContentActivity : BaseActivity() {
    companion object {
        private val KINDS = arrayOf("batches", "subjects", "units", "lectures")
        private val WORDS = arrayOf("category folder", "folder", "subfolder", "video")
        private const val THUMB_HINT = "Thumbnail link (optional, blank = none)"
    }

    private var data by mutableStateOf(JsonArray())
    private var liveBatches by mutableStateOf<List<JsonObject>>(emptyList())
    private var path by mutableStateOf<List<Int>>(emptyList())
    private var unitGroupPath by mutableStateOf<List<String>>(emptyList())
    private var selectedCat by mutableStateOf<String?>(null)
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)

    private fun level(): Int = path.size

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)
        setContent { ItachiTheme(dark) { Root(glassOn) } }
        load()
    }

    private fun goUp() {
        if (unitGroupPath.isNotEmpty()) { unitGroupPath = unitGroupPath.dropLast(1); return }
        if (path.isNotEmpty()) { path = path.dropLast(1); return }
        if (selectedCat != null) { selectedCat = null; return }
        finish()
    }

    private fun parseParentIds(obj: JsonObject): List<Int> {
        val out = mutableListOf<Int>()
        if (obj.has("parent_batch_ids") && obj.get("parent_batch_ids").isJsonArray) {
            for (el in obj.getAsJsonArray("parent_batch_ids")) {
                val v = runCatching { el.asInt }.getOrNull() ?: 0
                if (v > 0 && !out.contains(v)) out.add(v)
            }
        }
        if (out.isEmpty()) {
            val single = Models.num(obj, "parent_batch_id")
            if (single > 0) out.add(single)
        }
        return out
    }

    private fun toLogin() {
        startActivity(Intent(this, AdminLoginActivity::class.java))
        finish()
    }

    private fun findObj(arr: JsonArray, id: Int): JsonObject? {
        for (e in arr) {
            val o = e.asJsonObject
            if (Models.num(o, "id") == id) return o
        }
        return null
    }

    private fun current(d: JsonArray, p: List<Int>, lvl: Int): JsonObject? {
        if (p.size < lvl || lvl <= 0) return null
        var m = findObj(d, p[0]) ?: return null
        if (lvl >= 2) m = findObj(m.getAsJsonArray("subjects"), p[1]) ?: return null
        if (lvl >= 3) m = findObj(m.getAsJsonArray("units"), p[2]) ?: return null
        return m
    }

    private fun folders(d: JsonArray, p: List<Int>): List<JsonObject> {
        val arr = when (p.size) {
            0 -> d
            1 -> current(d, p, 1)?.getAsJsonArray("subjects") ?: JsonArray()
            2 -> current(d, p, 2)?.getAsJsonArray("units") ?: JsonArray()
            else -> JsonArray()
        }
        return arr.map { it.asJsonObject }
    }

    private fun lecturesHere(d: JsonArray, p: List<Int>): List<JsonObject> {
        if (p.isEmpty()) return emptyList()
        val cur = current(d, p, p.size) ?: return emptyList()
        val arr = if (cur.has("lectures") && cur.get("lectures").isJsonArray) cur.getAsJsonArray("lectures") else JsonArray()
        return arr.map { it.asJsonObject }
    }

    private fun titleOf(m: JsonObject): String =
        if (m.has("name")) Models.str(m, "name") else Models.str(m, "title")

    private fun lecturesIn(m: JsonObject): Int {
        var n = if (m.has("lectures")) m.getAsJsonArray("lectures").size() else 0
        for (key in arrayOf("subjects", "units")) {
            if (!m.has(key)) continue
            for (c in m.getAsJsonArray(key)) n += lecturesIn(c.asJsonObject)
        }
        return n
    }

    private fun subtitle(m: JsonObject, lecture: Boolean, lvl: Int): String {
        val priceVal = if (lvl == 0) Models.num(m, "price") else 0
        val pos = Models.num(m, "sort_order")
        val isNew = Models.bool(m, "is_new")
        val prefix = buildString {
            if (isNew) append("NEW  ·  ")
            if (priceVal > 0) append("₹$priceVal  ·  ")
            if (pos > 0) append("#$pos  ·  ")
        }
        if (lecture) {
            val parts = mutableListOf<String>()
            if (Models.bool(m, "free")) parts.add("FREE")
            if (Models.str(m, "video_url").isNotEmpty()) parts.add("Video")
            if (Models.str(m, "pdf_url").isNotEmpty()) parts.add("PDF")
            return prefix + parts.joinToString("  \u00B7  ")
        }
        return prefix + when (lvl) {
            0 -> {
                val bid = Models.num(m, "id")
                val linkedHere = liveBatches.filter { parseParentIds(it).contains(bid) }
                val totalFolders = m.getAsJsonArray("subjects").size() + linkedHere.size
                val totalFiles = lecturesIn(m) + linkedHere.sumOf { Models.num(it, "extracted_count") }
                (when (Models.str(m, "visibility")) { "hidden" -> "HIDDEN  ·  "; "admin" -> "PRIVATE  ·  "; else -> "" }) + "$totalFolders folders, $totalFiles files"
            }
            1 -> (if (Models.bool(m, "linked")) "LINKED (${Models.str(m, "source_batch_name")})  ·  " else "") + "${m.getAsJsonArray("units").size()} units, ${lecturesIn(m)} files"
            else -> "${lecturesIn(m)} files"
        }
    }

    private fun load() {
        loading = true
        error = null
        run(Api.Job<Pair<JsonArray, List<JsonObject>>> {
            val d = Api.adminContent()
            val lb = try {
                val obj = Api.adminInstituteBatches(false)
                (obj.getAsJsonArray("batches") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            } catch (_: Exception) { emptyList() }
            d to lb
        }, object : Api.Callback<Pair<JsonArray, List<JsonObject>>> {
            override fun onSuccess(res: Pair<JsonArray, List<JsonObject>>) {
                val d = res.first
                var p = path
                if (p.size >= 1 && findObj(d, p[0]) == null) p = emptyList()
                if (p.size >= 2 && current(d, p, 2) == null) p = p.take(1)
                if (p.size >= 3 && current(d, p, 3) == null) p = p.take(2)
                data = d
                liveBatches = res.second
                path = p
                loading = false
            }
            override fun onError(e: Api.ApiException) {
                loading = false
                if (e.unauthorized) { toLogin(); return }
                error = e.message ?: "Could not load content."
            }
        })
    }

    private fun change(job: Api.Job<Any?>, done: String) {
        run(job, object : Api.Callback<Any?> {
            override fun onSuccess(r: Any?) {
                Catalog.dirty = true
                Catalog.load(null)
                toast(done)
                load()
            }
            override fun onError(e: Api.ApiException) {
                if (e.unauthorized) toLogin() else toast(e.message ?: "Action failed.")
            }
        })
    }

    private data class FolderDialogState(val title: String, val initialName: String, val initialThumb: String, val initialCat: String, val initialVis: String, val editId: Int?, val lvl: Int, val initialOrder: Int = 0, val initialNew: Boolean = false, val initialPrice: Int = 0)

    @Composable
    private fun Root(glassOn: Boolean) {
        val cs = MaterialTheme.colorScheme
        val lvl = path.size
        val curObj = current(data, path, lvl)
        val caption = if (lvl == 0) "Admin" else "Back"
        val catNames = mapOf("courses" to "Courses", "live" to "Live", "tests" to "Tests", "syllabus" to "Syllabus", "notice" to "Notice", "study_material" to "Study Material", "pyq" to "PYQ Bank")
        val title = when {
            lvl == 2 && unitGroupPath.isNotEmpty() -> unitGroupPath.last()
            lvl > 0 -> curObj?.let { titleOf(it) } ?: "Content"
            selectedCat != null -> catNames[selectedCat] ?: "Content"
            else -> "Content Manager"
        }

        var showAddChoice by remember { mutableStateOf(false) }
        var folderDialog by remember { mutableStateOf<FolderDialogState?>(null) }
        var lectureDialog by remember { mutableStateOf<Pair<Boolean, JsonObject?>>(false to null) }
        var showTgTopicDialog by remember { mutableStateOf(false) }
        var showTxtImportDialog by remember { mutableStateOf(false) }
        var showLinkSubjectsDialog by remember { mutableStateOf(false) }
        var linkSearch by remember { mutableStateOf("") }
        var linkSelectedIds by remember { mutableStateOf<Set<Int>>(emptySet()) }
        var linkBusy by remember { mutableStateOf(false) }
        var txtContent by remember { mutableStateOf("") }
        var txtFileName by remember { mutableStateOf("") }
        var txtBatchName by remember { mutableStateOf("") }
        var txtUsePath by remember { mutableStateOf(true) }
        var txtFree by remember { mutableStateOf(false) }
        var txtBusy by remember { mutableStateOf(false) }

        val txtFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri == null) return@rememberLauncherForActivityResult
            try {
                val raw = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (raw.isBlank()) {
                    toast("Selected TXT file is empty.")
                } else {
                    txtContent = raw
                    txtFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "selected.txt"
                    val cnt = Regex("""(?i)(?:video|pdf)\s+name\s*:""").findAll(raw).count()
                    toast("Loaded $txtFileName (${if (cnt > 0) "$cnt videos" else "${raw.length} chars"})")
                }
            } catch (e: Exception) {
                toast("Could not read file: ${e.message}")
            }
        }
        var showMqTopicDialog by remember { mutableStateOf(false) }
        var showSmartTopicDialog by remember { mutableStateOf(false) }
        var importingTopic by remember { mutableStateOf(false) }
        var showManageSync by remember { mutableStateOf(false) }
        var syncTopics by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
        var syncBusy by remember { mutableStateOf(false) }
        var deleteDialog by remember { mutableStateOf<Pair<JsonObject, Boolean>?>(null) }
        var editLiveBatch by remember { mutableStateOf<JsonObject?>(null) }
        var deleteLiveBatch by remember { mutableStateOf<JsonObject?>(null) }

        BackHandler { goUp() }

        val rawFolderItems = remember(data, path) { folders(data, path) }
        val folderItems = remember(rawFolderItems, lvl, selectedCat) {
            if (lvl == 0 && selectedCat != null) {
                rawFolderItems.filter {
                    !Models.str(it, "name").startsWith("__direct__") &&
                        Models.str(it, "category").ifEmpty { "courses" }.equals(selectedCat, ignoreCase = true)
                }
            } else if (lvl == 0) {
                rawFolderItems.filter { !Models.str(it, "name").startsWith("__direct__") }
            } else rawFolderItems
        }
        val lectureItems = remember(data, path, selectedCat) {
            if (lvl == 0 && selectedCat != null) {
                val rootName = "__direct__${selectedCat}"
                val directBatch = rawFolderItems.firstOrNull { Models.str(it, "name").equals(rootName, ignoreCase = true) }
                if (directBatch != null && directBatch.has("lectures") && directBatch.get("lectures").isJsonArray) {
                    directBatch.getAsJsonArray("lectures").map { it.asJsonObject }
                } else emptyList()
            } else {
                lecturesHere(data, path)
            }
        }
        val extractedLiveHere = remember(liveBatches, lvl, selectedCat, path) {
            when {
                lvl == 0 && selectedCat != null -> liveBatches.filter {
                    val cat = Models.str(it, "category").ifEmpty { "courses" }
                    val pbids = parseParentIds(it)
                    val ext = Models.bool(it, "is_extracted") || Models.num(it, "extracted_count") > 0
                    ext && pbids.isEmpty() && cat.equals(selectedCat, ignoreCase = true)
                }
                lvl == 1 && path.isNotEmpty() -> {
                    val curBid = path[0]
                    liveBatches.filter { parseParentIds(it).contains(curBid) }
                }
                else -> emptyList()
            }
        }
        val customBatchesForPicker = remember(data) {
            data.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val o = el.asJsonObject
                val id = Models.num(o, "id")
                val nm = Models.str(o, "name")
                if (id > 0 && nm.isNotEmpty() && !nm.startsWith("__direct__")) id to nm else null
            }
        }

        Box(Modifier.fillMaxSize()) {
            ScreenScaffold(glassOn, caption, title, { goUp() }) { pad ->
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 18.dp, end = 18.dp,
                        top = pad.calculateTopPadding(), bottom = 104.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (loading && data.size() == 0) {
                        item(key = "load") {
                            Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = cs.primary)
                            }
                        }
                    } else if (error != null) {
                        item(key = "err") {
                            val shape = RoundedCornerShape(24.dp)
                            Column(Modifier.fillMaxWidth().cardSurface(shape).padding(16.dp)) {
                                Text(error ?: "", color = cs.onSurfaceVariant, fontSize = 14.sp)
                                TextButton(onClick = { load() }) { Text("Try again") }
                            }
                        }
                    } else if (folderItems.isEmpty() && lectureItems.isEmpty() && extractedLiveHere.isEmpty()) {
                        item(key = "empty") {
                            Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    if (lvl == 3) "No lectures yet. Tap + Add." else "Nothing here yet. Tap + Add.",
                                    color = cs.onSurfaceVariant, fontSize = 14.sp,
                                )
                            }
                        }
                    } else {
                        if (lvl == 0 && selectedCat == null) {
                            val catOrder = listOf(
                                "courses" to "Courses",
                                "live" to "Live",
                                "tests" to "Tests",
                                "syllabus" to "Syllabus",
                                "notice" to "Notice",
                                "study_material" to "Study Material",
                                "pyq" to "PYQ Bank",
                            )
                            items(catOrder, key = { "cat_${it.first}" }) { (ck, cl) ->
                                val customCnt = rawFolderItems.count { !Models.str(it, "name").startsWith("__direct__") && Models.str(it, "category").ifEmpty { "courses" }.equals(ck, ignoreCase = true) }
                                val extCnt = liveBatches.count { (Models.bool(it, "is_extracted") || Models.num(it, "extracted_count") > 0) && parseParentIds(it).isEmpty() && Models.str(it, "category").ifEmpty { "courses" }.equals(ck, ignoreCase = true) }
                                val cnt = customCnt + extCnt
                                val shape = RoundedCornerShape(22.dp)
                                Row(
                                    Modifier.fillMaxWidth().cardSurface(shape)
                                        .clickable { selectedCat = ck }
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                                            .background(Brush.linearGradient(listOf(cs.primary, Color(0xFF4A0D16)))),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MIcon(R.drawable.m_folder_outline, Color.White, 22.dp)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(cl, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = DisplayFont)
                                        Text("$cnt folder(s)", color = cs.onSurfaceVariant, fontSize = 12.sp)
                                    }
                                    Text("›", color = cs.onSurfaceVariant, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                        if (lvl == 2) {
                            val sepRegex = Regex("""\s*[›>]\s*""")
                            val groupOrder = mutableListOf<String>()
                            val groupMap = linkedMapOf<String, MutableList<JsonObject>>()
                            val leafUnits = mutableListOf<Pair<String, JsonObject>>()
                            for (u in folderItems) {
                                val parts = titleOf(u).split(sepRegex).map { it.trim() }.filter { it.isNotEmpty() }
                                if (parts.size <= unitGroupPath.size) continue
                                var ok = true
                                for (i in unitGroupPath.indices) {
                                    if (!parts[i].equals(unitGroupPath[i], ignoreCase = true)) { ok = false; break }
                                }
                                if (!ok) continue
                                if (parts.size == unitGroupPath.size + 1) {
                                    leafUnits.add(parts.last() to u)
                                } else {
                                    val gName = parts[unitGroupPath.size]
                                    val gKey = gName.lowercase()
                                    if (!groupMap.containsKey(gKey)) {
                                        groupOrder.add(gKey)
                                        groupMap[gKey] = mutableListOf()
                                    }
                                    groupMap[gKey]!!.add(u)
                                }
                            }
                            items(groupOrder, key = { "grp_${unitGroupPath.size}_$it" }) { gKey ->
                                val list = groupMap[gKey] ?: emptyList()
                                val gTitle = list.firstOrNull()?.let { titleOf(it).split(sepRegex).map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.getOrNull(unitGroupPath.size) } ?: gKey
                                val totalFiles = list.sumOf { lecturesIn(it) }
                                val subFolders = list.mapNotNull { titleOf(it).split(sepRegex).map { s -> s.trim() }.filter { s -> s.isNotEmpty() }.getOrNull(unitGroupPath.size + 1)?.lowercase() }.toSet().size
                                val shape = RoundedCornerShape(22.dp)
                                Row(
                                    Modifier.fillMaxWidth().cardSurface(shape)
                                        .clickable { unitGroupPath = unitGroupPath + gTitle }
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                                            .background(Brush.linearGradient(listOf(cs.primary, Color(0xFF4A0D16)))),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MIcon(R.drawable.m_folder_outline, Color.White, 22.dp)
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(gTitle, color = cs.onSurface, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, fontFamily = DisplayFont, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("$subFolders folders  ·  $totalFiles files", color = cs.onSurfaceVariant, fontSize = 12.sp)
                                    }
                                    Text("›", color = cs.onSurfaceVariant, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            items(leafUnits, key = { "f-${Models.num(it.second, "id")}" }) { (shortName, m) ->
                                ContentCard(
                                    m = m,
                                    lecture = false,
                                    sub = subtitle(m, false, lvl),
                                    onClick = { path = path + Models.num(m, "id") },
                                    onEdit = {
                                        folderDialog = FolderDialogState(
                                            "Edit ${WORDS[lvl]}", titleOf(m), Models.str(m, "thumb_url"), Models.str(m, "category").ifEmpty { "courses" }, Models.str(m, "visibility").ifEmpty { if (Models.bool(m, "hidden")) "hidden" else "public" }, Models.num(m, "id"), lvl,
                                            Models.num(m, "sort_order"), Models.bool(m, "is_new"), Models.num(m, "price"),
                                        )
                                    },
                                    onDelete = { deleteDialog = m to false },
                                    titleOverride = shortName,
                                )
                            }
                        } else {
                        items(folderItems, key = { "f-${Models.num(it, "id")}" }) { m ->
                            ContentCard(
                                m = m,
                                lecture = false,
                                sub = subtitle(m, false, lvl),
                                onClick = {
                                    unitGroupPath = emptyList()
                                    path = path + Models.num(m, "id")
                                },
                                onEdit = {
                                    folderDialog = FolderDialogState(
                                        "Edit ${WORDS[lvl]}", titleOf(m), Models.str(m, "thumb_url"), Models.str(m, "category").ifEmpty { "courses" }, Models.str(m, "visibility").ifEmpty { if (Models.bool(m, "hidden")) "hidden" else "public" }, Models.num(m, "id"), lvl,
                                        Models.num(m, "sort_order"), Models.bool(m, "is_new"), Models.num(m, "price"),
                                    )
                                },
                                onDelete = { deleteDialog = m to false },
                            )
                        }
                        }
                        if (extractedLiveHere.isNotEmpty()) {
                            item(key = "ext_live_hdr") {
                                Text(
                                    if (lvl == 1) "Linked AppX Batches (${extractedLiveHere.size})" else "Extracted Batches (${extractedLiveHere.size})",
                                    color = cs.primary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                                )
                            }
                            items(extractedLiveHere, key = { "extlb_${Models.num(it, "session_id")}_${Models.str(it, "course_id")}" }) { lb ->
                                val sid = Models.num(lb, "session_id")
                                val cid = Models.str(lb, "course_id")
                                val pbids = parseParentIds(lb)
                                val nm = Models.str(lb, "name")
                                val inst = Models.str(lb, "institute_name")
                                val extCnt = Models.num(lb, "extracted_count")
                                val ord = Models.num(lb, "sort_order")
                                val hidden = Models.bool(lb, "hidden")
                                val isNew = Models.bool(lb, "is_new")
                                val price = Models.num(lb, "price")
                                val cat = Models.str(lb, "category").ifEmpty { "courses" }
                                val thumb = Models.str(lb, "thumb_url")
                                val fw = Models.str(lb, "folder_wise_course").ifEmpty { "1" }
                                val shape = RoundedCornerShape(22.dp)

                                Column(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Column(Modifier.weight(1f)) {
                                            Text(nm, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text("$inst • Order #$ord" + (if (price > 0) " • ₹$price" else ""), color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Surface(
                                            color = if (extCnt > 0) Color(0xFF10B981).copy(alpha = 0.15f) else Color(0xFFF59E0B).copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(50),
                                        ) {
                                            Text(
                                                if (extCnt > 0) "Extracted ($extCnt)" else "Live",
                                                color = if (extCnt > 0) Color(0xFF059669) else Color(0xFFD97706),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                        if (hidden) {
                                            Surface(color = Color(0xFFEF4444).copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                                                Text("HIDDEN", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            onClick = {
                                                startActivity(
                                                    Intent(this@AdminContentActivity, AdminInstitutesActivity::class.java)
                                                        .putExtra("open_session_id", sid)
                                                        .putExtra("open_course_id", cid)
                                                        .putExtra("open_course_name", nm)
                                                        .putExtra("open_fw_hint", fw)
                                                )
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 7.dp),
                                        ) { Text("Folders & Videos", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        OutlinedButton(
                                            onClick = {
                                                change(Api.Job {
                                                    Api.adminSaveInstituteBatchMeta(sid, cid, pbids, Models.str(lb, "custom_name"), thumb, cat, hidden, ord - 1, price, isNew)
                                                    null
                                                }, "Moved up")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                        ) { Text("↑", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                                        OutlinedButton(
                                            onClick = {
                                                change(Api.Job {
                                                    Api.adminSaveInstituteBatchMeta(sid, cid, pbids, Models.str(lb, "custom_name"), thumb, cat, hidden, ord + 1, price, isNew)
                                                    null
                                                }, "Moved down")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
                                        ) { Text("↓", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = { editLiveBatch = lb },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 7.dp),
                                        ) { Text("Edit", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        OutlinedButton(
                                            onClick = {
                                                change(Api.Job {
                                                    Api.adminSaveInstituteBatchMeta(sid, cid, pbids, Models.str(lb, "custom_name"), thumb, cat, !hidden, ord, price, isNew)
                                                    null
                                                }, if (hidden) "Unhidden!" else "Hidden!")
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 7.dp),
                                        ) { Text(if (hidden) "Unhide" else "Hide", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        OutlinedButton(
                                            onClick = { deleteLiveBatch = lb },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 7.dp),
                                        ) { Text("Delete", color = cs.error, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                                                if (!(lvl == 2 && unitGroupPath.isNotEmpty())) items(lectureItems, key = { "l-${Models.num(it, "id")}" }) { m ->
                            ContentCard(
                                m = m,
                                lecture = true,
                                sub = subtitle(m, true, lvl),
                                onClick = { lectureDialog = true to m },
                                onEdit = { lectureDialog = true to m },
                                onDelete = { deleteDialog = m to true },
                            )
                        }
                        }
                    }
                }
            }

            ExtendedFloatingActionButton(
                onClick = {
                    if (lvl > 0 || selectedCat != null) showAddChoice = true
                    else folderDialog = FolderDialogState("New ${WORDS[lvl]}", "", "", "courses", "public", null, lvl)
                },
                containerColor = cs.primary,
                contentColor = cs.onPrimary,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(end = 20.dp, bottom = 20.dp),
            ) {
                Text("+  Add", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }

        if (showAddChoice && (lvl > 0 || selectedCat != null)) {
            AlertDialog(
                onDismissRequest = { showAddChoice = false },
                title = { Text(if (lvl == 0) "Add to ${catNames[selectedCat] ?: "Category"}" else "Add to this ${WORDS[lvl - 1]}", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (lvl < 3) {
                            ChoiceCard(
                                if (lvl == 0) "New Folder" else "New ${WORDS[lvl]}",
                                if (lvl == 0) "Create a folder inside ${catNames[selectedCat] ?: "this card"}" else "Create a folder inside this ${WORDS[lvl - 1]}",
                                icon = R.drawable.m_folder_outline,
                            ) {
                                showAddChoice = false
                                val initPrefix = if (lvl == 2 && unitGroupPath.isNotEmpty()) unitGroupPath.joinToString(" › ") + " › " else ""
                                folderDialog = FolderDialogState("New ${WORDS[lvl]}", initPrefix, "", selectedCat ?: "courses", "public", null, lvl)
                            }
                        }
                        ChoiceCard(
                            if (lvl == 0) "Add Direct File (PDF / Video)" else "New lecture here",
                            if (lvl == 0) "Publish a PDF or Video directly here (no folder needed)" else "Add a video or PDF directly inside",
                            icon = R.drawable.m_play,
                        ) {
                            showAddChoice = false
                            lectureDialog = true to null
                        }
                        if (lvl == 0 && selectedCat == "tests") {
                            ChoiceCard(
                                "Add Direct Objective Test (.txt)",
                                "Upload MCQ test directly into the Home Tests card",
                                icon = R.drawable.m_book_open_variant_outline,
                            ) {
                                showAddChoice = false
                                startActivity(Intent(this@AdminContentActivity, AdminStudyActivity::class.java).putExtra("direct_mode", true))
                            }
                        }
                        if (lvl == 1 || lvl == 2) ChoiceCard(
                            "Link Existing Subject (Live Mirror)",
                            "Share a common subject (like Maths/Physics) across branches — edit once, updates everywhere!",
                            icon = R.drawable.m_folder_outline,
                        ) {
                            showAddChoice = false
                            linkSearch = ""
                            val curSubs = current(data, path, 1)?.getAsJsonArray("subjects") ?: JsonArray()
                            val pre = mutableSetOf<Int>()
                            for (se in curSubs) {
                                val so = se.asJsonObject
                                if (Models.bool(so, "linked")) pre.add(Models.num(so, "id"))
                            }
                            linkSelectedIds = pre
                            showLinkSubjectsDialog = true
                        }
                        ChoiceCard(
                            "Import from TXT (Upload / Paste)",
                            "Upload .txt file or paste text to auto-create folders & all video qualities",
                            icon = R.drawable.m_book_open_variant_outline,
                        ) {
                            showAddChoice = false
                            txtFileName = ""
                            txtBatchName = ""
                            txtUsePath = true
                            txtFree = false
                            showTxtImportDialog = true
                        }
                        if (lvl > 0) ChoiceCard("Import from TG Topic", "Bulk-add & auto-sync videos from a Telegram topic", icon = R.drawable.m_play) {
                            showAddChoice = false
                            showTgTopicDialog = true
                        }
                        if (lvl > 0) ChoiceCard("Manual TG Sync", "Manually sync linked Telegram topics on demand", icon = R.drawable.m_folder_outline) {
                            showAddChoice = false
                            showManageSync = true
                            syncBusy = true
                            run(Api.Job { Api.listTgTopics() }, object : Api.Callback<JsonObject> {
                                override fun onSuccess(res: JsonObject) {
                                    syncBusy = false
                                    val arr = res.getAsJsonArray("items") ?: JsonArray()
                                    syncTopics = arr.map { it.asJsonObject }
                                }
                                override fun onError(e: Api.ApiException) {
                                    syncBusy = false
                                    toast(e.message ?: "Could not load synced topics.")
                                }
                            })
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showAddChoice = false }) { Text("Cancel") } },
            )
        }

        if (showTxtImportDialog) {
            val detectedCount = remember(txtContent) {
                Regex("""(?i)(?:video|pdf)\s+name\s*:""").findAll(txtContent).count()
            }
            AlertDialog(
                onDismissRequest = { if (!txtBusy) showTxtImportDialog = false },
                title = { Text("Import from TXT", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            if (lvl == 0) "Upload a .txt file or paste TXT content. Folders & all video qualities will be created automatically."
                            else "Upload or paste TXT. Videos will auto-route to their exact Subject/Unit folder from the TXT path.",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.5.sp,
                        )
                        OutlinedButton(
                            enabled = !txtBusy,
                            onClick = { txtFilePicker.launch(arrayOf("text/plain", "text/*", "*/*")) },
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (txtFileName.isNotEmpty()) "Picked: $txtFileName (Change)"
                                else "Upload .txt File from Phone",
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (detectedCount > 0) {
                            Text(
                                "Detected ~$detectedCount video entries ready to import",
                                color = cs.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (lvl == 0) {
                            OutlinedTextField(
                                value = txtBatchName,
                                onValueChange = { txtBatchName = it },
                                label = { Text("Course / Batch name (optional, auto from TXT)") },
                                singleLine = true,
                                enabled = !txtBusy,
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            value = txtContent,
                            onValueChange = { txtContent = it },
                            label = { Text("Or paste TXT content here") },
                            minLines = 4,
                            maxLines = 8,
                            enabled = !txtBusy,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        var pathMenuOpen by remember { mutableStateOf(false) }
                        val curFolderLabel = curObj?.let { titleOf(it) }?.ifEmpty { "Current Folder" } ?: (catNames[selectedCat] ?: "Course Root")
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Path Selection Mode", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = cs.onSurfaceVariant)
                            Box(Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    enabled = !txtBusy,
                                    onClick = { pathMenuOpen = true },
                                    shape = MaterialTheme.shapes.large,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (txtUsePath) "Automatic (From TXT Path)  ▾"
                                        else "Custom (Save in: ${curFolderLabel.take(22)})  ▾",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                DropdownMenu(
                                    expanded = pathMenuOpen,
                                    onDismissRequest = { pathMenuOpen = false },
                                ) {
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text("Automatic (From TXT Path)", fontWeight = FontWeight.Bold)
                                                Text("Auto-create Subject & Unit folders from TXT", fontSize = 11.5.sp, color = cs.onSurfaceVariant)
                                            }
                                        },
                                        onClick = { txtUsePath = true; pathMenuOpen = false },
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text("Custom (Current Folder: ${curFolderLabel.take(24)})", fontWeight = FontWeight.Bold)
                                                Text("Save/attach Videos & PDFs directly inside this folder by name", fontSize = 11.5.sp, color = cs.onSurfaceVariant)
                                            }
                                        },
                                        onClick = { txtUsePath = false; pathMenuOpen = false },
                                    )
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Mark videos as Free", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Switch(checked = txtFree, onCheckedChange = { txtFree = it }, enabled = !txtBusy)
                        }
                    }
                },
                dismissButton = {
                    TextButton(enabled = !txtBusy, onClick = { showTxtImportDialog = false }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = !txtBusy && txtContent.trim().length >= 10,
                        onClick = {
                            val folderKind = when (lvl) {
                                1 -> "batch"
                                2 -> "subject"
                                3 -> "unit"
                                else -> null
                            }
                            val folderId = if (lvl > 0) path.lastOrNull() else null
                            val cat = selectedCat ?: "courses"
                            txtBusy = true
                            run(
                                Api.Job {
                                    Api.importTxt(folderKind, folderId, txtContent, txtBatchName, cat, txtFree, txtUsePath)
                                },
                                object : Api.Callback<JsonObject> {
                                    override fun onSuccess(res: JsonObject) {
                                        txtBusy = false
                                        showTxtImportDialog = false
                                        txtContent = ""
                                        txtFileName = ""
                                        val addedN = Models.num(res, "added")
                                        val updN = Models.num(res, "updated")
                                        val subN = Models.num(res, "subjects_created")
                                        val unitN = Models.num(res, "units_created")
                                        Catalog.dirty = true
                                        Catalog.load(null)
                                        val pdfN = Models.num(res, "pdfs_attached")
                                        toast("Done! Added $addedN · Updated $updN · PDFs $pdfN")
                                        load()
                                    }
                                    override fun onError(e: Api.ApiException) {
                                        txtBusy = false
                                        if (e.unauthorized) toLogin() else toast(e.message ?: "TXT import failed.")
                                    }
                                },
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (txtBusy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        } else {
                            Text("Import Now", fontWeight = FontWeight.Bold)
                        }
                    }
                },
            )
        }

        folderDialog?.let { st ->
            var name by remember(st) { mutableStateOf(st.initialName) }
            var thumb by remember(st) { mutableStateOf(st.initialThumb) }
            var category by remember(st) { mutableStateOf(st.initialCat.ifEmpty { "courses" }) }
            var privateAdmin by remember(st) { mutableStateOf(st.initialVis == "admin") }
            var hideEverywhere by remember(st) { mutableStateOf(st.initialVis == "hidden") }
            var orderTxt by remember(st) { mutableStateOf(if (st.initialOrder > 0) st.initialOrder.toString() else "") }
            var isNew by remember(st) { mutableStateOf(st.initialNew) }
            var priceTxt by remember(st) { mutableStateOf(if (st.initialPrice > 0) st.initialPrice.toString() else "") }
            AlertDialog(
                onDismissRequest = { folderDialog = null },
                title = { Text(st.title, fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            label = { Text("Name") }, singleLine = true,
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = thumb, onValueChange = { thumb = it },
                            label = { Text(THUMB_HINT) }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        if (st.lvl == 0) {
                            Text("Home Category", color = cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            val cats = listOf("courses" to "Courses", "live" to "Live", "tests" to "Tests", "syllabus" to "Syllabus", "notice" to "Notice", "study_material" to "Material", "pyq" to "PYQ Bank")
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                cats.chunked(3).forEach { row ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        row.forEach { (ck, cl) ->
                                            val sel = category == ck
                                            Box(
                                                Modifier.weight(1f)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (sel) cs.primary else cs.surfaceContainerHighest)
                                                    .clickable { category = ck }
                                                    .padding(vertical = 8.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(cl, color = if (sel) cs.onPrimary else cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Private (Admin Device Only)", color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Shows on Admin Home/Library, hidden from students", color = cs.onSurfaceVariant, fontSize = 11.sp)
                                }
                                Switch(checked = privateAdmin, onCheckedChange = { privateAdmin = it; if (it) hideEverywhere = false })
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Hide Everywhere (Panel Only)", color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Hidden from everyone (even Admin Home)", color = cs.onSurfaceVariant, fontSize = 11.sp)
                                }
                                Switch(checked = hideEverywhere, onCheckedChange = { hideEverywhere = it; if (it) privateAdmin = false })
                            }
                        }
                        if (st.lvl == 0) {
                            OutlinedTextField(
                                value = priceTxt, onValueChange = { priceTxt = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Course Price (₹, blank = free/hide price)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OutlinedTextField(
                            value = orderTxt, onValueChange = { orderTxt = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Position (1 = top, blank = newest first)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Show NEW Tag", color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("Highlights this item with a NEW badge", color = cs.onSurfaceVariant, fontSize = 11.sp)
                            }
                            Switch(checked = isNew, onCheckedChange = { isNew = it })
                        }
                        Text(
                            "Image link, Google Drive link (shared with anyone) or a public Telegram post link.",
                            color = cs.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                    }
                },
                dismissButton = { TextButton(onClick = { folderDialog = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            val n = name.trim()
                            val th = thumb.trim()
                            if (n.isEmpty()) return@Button
                            folderDialog = null
                            val visOut = when { hideEverywhere -> "hidden"; privateAdmin -> "admin"; else -> "public" }
                            if (st.editId == null) {
                                val parentId: Int? = if (st.lvl == 0) null else path[st.lvl - 1]
                                change(Api.Job { Api.addItemVis(KINDS[st.lvl], n, parentId, th, if (st.lvl == 0) category else null, if (st.lvl == 0) visOut else null, orderTxt.toIntOrNull() ?: 0, isNew, if (st.lvl == 0) (priceTxt.toIntOrNull() ?: 0) else null); null }, "Added.")
                            } else {
                                run(Api.Job<JsonObject> { Api.renameItemVis(KINDS[st.lvl], st.editId, n, th, if (st.lvl == 0) category else null, if (st.lvl == 0) visOut else null, orderTxt.toIntOrNull() ?: 0, isNew, if (st.lvl == 0) (priceTxt.toIntOrNull() ?: 0) else null) }, object : Api.Callback<JsonObject> {
                                    override fun onSuccess(res: JsonObject) {
                                        Catalog.dirty = true
                                        Catalog.load(null)
                                        if (st.lvl == 0) {
                                            val savedVis = Models.str(res, "visibility")
                                            if (savedVis.isEmpty() || !savedVis.equals(visOut, true)) {
                                                toast("Server update pending — push backend fix & wait 2 min.")
                                            } else {
                                                val lbl = when (savedVis.lowercase()) {
                                                    "hidden" -> "Hidden Everywhere"
                                                    "admin" -> "Private (Admin Only)"
                                                    else -> "Public"
                                                }
                                                toast("Saved: $lbl")
                                            }
                                        } else {
                                            toast("Saved.")
                                        }
                                        load()
                                    }
                                    override fun onError(e: Api.ApiException) {
                                        if (e.unauthorized) toLogin() else toast(e.message ?: "Action failed.")
                                    }
                                })
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Save") }
                },
            )
        }

        if (lectureDialog.first) {
            val existing = lectureDialog.second
            LectureDialog(
                lecture = existing,
                lvl = lvl,
                folderId = if (lvl == 0) null else path[lvl - 1],
                onDismiss = { lectureDialog = false to null },
                onSave = { id, folderKind, folderId, t, v, p, free, th, qMap, ord, isNewFlag ->
                    lectureDialog = false to null
                    val dCat = if (lvl == 0) (selectedCat ?: "courses") else null
                    change(Api.Job { Api.saveLecture(id, folderKind, folderId, t, v, p, free, th, qMap, dCat, ord, isNewFlag); null }, "Saved.")
                },
            )
        }

        if (showManageSync) {
            AlertDialog(
                onDismissRequest = { if (!syncBusy) showManageSync = false },
                title = { Text("TG Auto-Sync Topics", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (syncBusy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                                Text("Working...", color = cs.onSurfaceVariant, fontSize = 13.sp)
                            }
                        } else if (syncTopics.isEmpty()) {
                            Text("No topics linked for auto-sync yet.", color = cs.onSurfaceVariant, fontSize = 13.sp)
                        } else {
                            syncTopics.forEach { it ->
                                val key = Models.str(it, "key")
                                val lbl = Models.str(it, "label").ifEmpty { "Topic ${Models.num(it, "topic_id")}" }
                                val added = Models.num(it, "last_added")
                                val rem = Models.num(it, "last_removed")
                                val err = Models.str(it, "last_error")
                                Row(
                                    Modifier.fillMaxWidth().cardSurface(RoundedCornerShape(14.dp)).padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(lbl, color = cs.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        Text(
                                            if (err.isNotEmpty()) "Error: $err"
                                            else "Last sync: +$added added, -$rem removed",
                                            color = if (err.isNotEmpty()) cs.error else cs.onSurfaceVariant,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    TextButton(
                                        enabled = !syncBusy,
                                        onClick = {
                                            syncBusy = true
                                            run(Api.Job { Api.deleteTgTopicLink(key); Api.listTgTopics() }, object : Api.Callback<JsonObject> {
                                                override fun onSuccess(res: JsonObject) {
                                                    syncBusy = false
                                                    val arr = res.getAsJsonArray("items") ?: JsonArray()
                                                    syncTopics = arr.map { x -> x.asJsonObject }
                                                    toast("Unlinked.")
                                                }
                                                override fun onError(e: Api.ApiException) {
                                                    syncBusy = false
                                                    toast(e.message ?: "Failed to unlink.")
                                                }
                                            })
                                        },
                                    ) { Text("Remove", color = cs.error, fontSize = 12.sp) }
                                }
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(enabled = !syncBusy, onClick = { showManageSync = false }) { Text("Close") }
                },
                confirmButton = {
                    Button(
                        enabled = !syncBusy,
                        onClick = {
                            syncBusy = true
                            run(Api.Job {
                                val r = Api.syncTgTopicsNow()
                                val list = Api.listTgTopics()
                                list.add("_sync_res", r)
                                list
                            }, object : Api.Callback<JsonObject> {
                                override fun onSuccess(res: JsonObject) {
                                    syncBusy = false
                                    val arr = res.getAsJsonArray("items") ?: JsonArray()
                                    syncTopics = arr.map { x -> x.asJsonObject }
                                    val sr = if (res.has("_sync_res")) res.getAsJsonObject("_sync_res") else JsonObject()
                                    toast("Synced: +${Models.num(sr, "added")} added, -${Models.num(sr, "removed")} removed.")
                                    load()
                                }
                                override fun onError(e: Api.ApiException) {
                                    syncBusy = false
                                    toast(e.message ?: "Sync failed.")
                                }
                            })
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Sync Now") }
                },
            )
        }

        if (showSmartTopicDialog) {
            var topicLink by remember { mutableStateOf("") }
            var chatId by remember { mutableStateOf("") }
            var free by remember { mutableStateOf(false) }
            val folderKind = when (lvl) { 3 -> "unit"; 2 -> "subject"; else -> "batch" }
            val folderId = if (lvl == 0) null else path[lvl - 1]
            AlertDialog(
                onDismissRequest = { if (!importingTopic) showSmartTopicDialog = false },
                title = { Text("Smart Auto-Organize Topic", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Paste ONE Telegram topic link. Text headers like 'Season 1 [1080p]' or 'Unit 1' auto-create folders & group qualities. PDFs posted below videos attach automatically; standalone PDFs become eBooks.",
                            color = cs.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                        OutlinedTextField(
                            value = topicLink, onValueChange = { topicLink = it },
                            label = { Text("Telegram Topic Link or ID") },
                            placeholder = { Text("https://t.me/c/.../42") },
                            singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = chatId, onValueChange = { chatId = it },
                            label = { Text("Group ID / @username (optional)") },
                            singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Free in Demo Mode", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = free, onCheckedChange = { free = it }, enabled = !importingTopic)
                        }
                        if (importingTopic) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                                Text("Scanning topic & organizing...", color = cs.onSurfaceVariant, fontSize = 13.sp)
                            }
                        }
                    }
                },
                dismissButton = { TextButton(enabled = !importingTopic, onClick = { showSmartTopicDialog = false }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        enabled = !importingTopic,
                        onClick = {
                            if (topicLink.isBlank()) { toast("Enter a topic link or ID."); return@Button }
                            importingTopic = true
                            run(
                                Api.Job { Api.importTgSmart(folderKind, folderId, chatId.trim(), topicLink.trim(), free) },
                                object : Api.Callback<JsonObject> {
                                    override fun onSuccess(res: JsonObject) {
                                        importingTopic = false
                                        showSmartTopicDialog = false
                                        val fc = Models.num(res, "folders_created")
                                        val va = Models.num(res, "videos_added")
                                        val qm = Models.num(res, "qualities_merged")
                                        val pa = Models.num(res, "pdfs_attached")
                                        val eb = Models.num(res, "ebooks_added")
                                        toast("Done! +$fc folders, +$va videos, +$qm qualities, +${pa + eb} PDFs")
                                        load()
                                    }
                                    override fun onError(e: Api.ApiException) {
                                        importingTopic = false
                                        if (e.unauthorized) toLogin()
                                        else toast(e.message ?: "Smart import failed.")
                                    }
                                },
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text(if (importingTopic) "Organizing..." else "Auto-Import") }
                },
            )
        }

        if (showMqTopicDialog) {
            var chatId by remember { mutableStateOf("") }
            var t360 by remember { mutableStateOf("") }
            var t480 by remember { mutableStateOf("") }
            var t720 by remember { mutableStateOf("") }
            var t1080 by remember { mutableStateOf("") }
            var t2k by remember { mutableStateOf("") }
            var free by remember { mutableStateOf(false) }
            var skipDup by remember { mutableStateOf(true) }
            val folderKind = when (lvl) { 3 -> "unit"; 2 -> "subject"; else -> "batch" }
            val folderId = if (lvl == 0) null else path[lvl - 1]
            AlertDialog(
                onDismissRequest = { if (!importingTopic) showMqTopicDialog = false },
                title = { Text("Multi-Quality TG Topics", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Paste topic IDs or t.me links for each quality you uploaded. Matching videos are grouped automatically.",
                            color = cs.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp,
                        )
                        OutlinedTextField(value = t360, onValueChange = { t360 = it }, label = { Text("360p Topic ID / Link") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = t480, onValueChange = { t480 = it }, label = { Text("480p Topic ID / Link") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = t720, onValueChange = { t720 = it }, label = { Text("720p Topic ID / Link") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = t1080, onValueChange = { t1080 = it }, label = { Text("1080p Topic ID / Link") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = t2k, onValueChange = { t2k = it }, label = { Text("2K Topic ID / Link") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = chatId, onValueChange = { chatId = it }, label = { Text("Group ID / @username (optional)") }, singleLine = true, enabled = !importingTopic, modifier = Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Free in Demo Mode", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = free, onCheckedChange = { free = it }, enabled = !importingTopic)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Merge with existing titles", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = skipDup, onCheckedChange = { skipDup = it }, enabled = !importingTopic)
                        }
                        if (importingTopic) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                                Text("Grouping & importing...", color = cs.onSurfaceVariant, fontSize = 13.sp)
                            }
                        }
                    }
                },
                dismissButton = { TextButton(enabled = !importingTopic, onClick = { showMqTopicDialog = false }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        enabled = !importingTopic,
                        onClick = {
                            val map = mutableMapOf<String, String>()
                            if (t360.isNotBlank()) map["360p"] = t360.trim()
                            if (t480.isNotBlank()) map["480p"] = t480.trim()
                            if (t720.isNotBlank()) map["720p"] = t720.trim()
                            if (t1080.isNotBlank()) map["1080p"] = t1080.trim()
                            if (t2k.isNotBlank()) map["2k"] = t2k.trim()
                            if (map.isEmpty()) { toast("Enter at least one quality topic."); return@Button }
                            importingTopic = true
                            run(
                                Api.Job { Api.importTgMultiQuality(folderKind, folderId, chatId.trim(), map, free, skipDup) },
                                object : Api.Callback<JsonObject> {
                                    override fun onSuccess(res: JsonObject) {
                                        importingTopic = false
                                        showMqTopicDialog = false
                                        toast("Added ${Models.num(res, "added")}, updated ${Models.num(res, "updated")} items!")
                                        load()
                                    }
                                    override fun onError(e: Api.ApiException) {
                                        importingTopic = false
                                        if (e.unauthorized) toLogin()
                                        else toast(e.message ?: "Import failed.")
                                    }
                                },
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text(if (importingTopic) "Importing..." else "Import All") }
                },
            )
        }

        if (showTgTopicDialog) {
            TgTopicImportDialog(
                lvl = lvl,
                folderId = if (lvl == 0) null else path[lvl - 1],
                busy = importingTopic,
                onDismiss = { if (!importingTopic) showTgTopicDialog = false },
                onImport = { folderKind, folderId, chatId, topicId, free, skipDup, autoSync, removeDeleted ->
                    importingTopic = true
                    run(
                        Api.Job { Api.importTgTopic(folderKind, folderId, chatId, topicId, free, skipDup, autoSync, removeDeleted) },
                        object : Api.Callback<JsonObject> {
                            override fun onSuccess(res: JsonObject) {
                                importingTopic = false
                                showTgTopicDialog = false
                                val added = Models.num(res, "added")
                                val removed = Models.num(res, "removed")
                                val skipped = Models.num(res, "skipped")
                                val total = Models.num(res, "total_found")
                                val msg = when {
                                    total == 0 -> "No videos found in this topic."
                                    removed > 0 -> "Added $added, removed $removed deleted (skipped $skipped)."
                                    skipped > 0 -> "Added $added lectures (skipped $skipped duplicates)."
                                    else -> "Added $added lectures! Auto-sync active."
                                }
                                toast(msg)
                                load()
                            }
                            override fun onError(e: Api.ApiException) {
                                importingTopic = false
                                if (e.unauthorized) toLogin()
                                else toast(e.message ?: "Topic import failed.")
                            }
                        },
                    )
                },
            )
        }

        if (showLinkSubjectsDialog && (lvl == 1 || lvl == 2) && path.isNotEmpty()) {
            val targetBatchId = path[0]
            val candidates = remember(data, targetBatchId) {
                val out = mutableListOf<Triple<Int, String, String>>()
                for (be in data) {
                    val bo = be.asJsonObject
                    val bid = Models.num(bo, "id")
                    val bname = Models.str(bo, "name")
                    if (bid == targetBatchId || bname.startsWith("__direct__")) continue
                    val subs = bo.getAsJsonArray("subjects") ?: continue
                    for (se in subs) {
                        val so = se.asJsonObject
                        if (Models.bool(so, "linked")) continue
                        val sid = Models.num(so, "id")
                        val sname = Models.str(so, "name")
                        if (sid > 0 && sname.isNotEmpty()) out.add(Triple(sid, sname, bname))
                    }
                }
                out
            }
            val filtered = remember(candidates, linkSearch) {
                val q = linkSearch.trim().lowercase()
                if (q.isEmpty()) candidates
                else candidates.filter { it.second.lowercase().contains(q) || it.third.lowercase().contains(q) }
            }
            AlertDialog(
                onDismissRequest = { if (!linkBusy) showLinkSubjectsDialog = false },
                title = { Text("Link Subjects to Batch", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Select common subjects to mirror here. Any new video, PDF, or TXT update in the original subject will auto-appear here.",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                        OutlinedTextField(
                            value = linkSearch,
                            onValueChange = { linkSearch = it },
                            label = { Text("Search subject or branch") },
                            singleLine = true,
                            enabled = !linkBusy,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Column(
                            Modifier
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (filtered.isEmpty()) {
                                Text("No subjects found in other batches.", color = cs.onSurfaceVariant, fontSize = 13.sp)
                            } else {
                                filtered.forEach { (sid, sname, bname) ->
                                    val checked = linkSelectedIds.contains(sid)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (checked) cs.primary.copy(alpha = 0.14f) else cs.surfaceVariant.copy(alpha = 0.45f))
                                            .clickable(enabled = !linkBusy) {
                                                linkSelectedIds = if (checked) linkSelectedIds - sid else linkSelectedIds + sid
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            enabled = !linkBusy,
                                            onCheckedChange = { c ->
                                                linkSelectedIds = if (c) linkSelectedIds + sid else linkSelectedIds - sid
                                            },
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(sname, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("from $bname", color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(enabled = !linkBusy, onClick = { showLinkSubjectsDialog = false }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = !linkBusy,
                        onClick = {
                            linkBusy = true
                            val ids = linkSelectedIds.toList()
                            run(
                                Api.Job { Api.linkSubjectsToBatch(targetBatchId, ids) },
                                object : Api.Callback<JsonObject> {
                                    override fun onSuccess(res: JsonObject) {
                                        linkBusy = false
                                        showLinkSubjectsDialog = false
                                        Catalog.dirty = true
                                        Catalog.load(null)
                                        toast("Linked ${ids.size} subject(s)!")
                                        load()
                                    }
                                    override fun onError(e: Api.ApiException) {
                                        linkBusy = false
                                        if (e.unauthorized) toLogin() else toast(e.message ?: "Could not save links.")
                                    }
                                },
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (linkBusy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        } else {
                            Text("Save (${linkSelectedIds.size})", fontWeight = FontWeight.Bold)
                        }
                    }
                },
            )
        }

        editLiveBatch?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val origName = Models.str(b, "original_name").ifEmpty { Models.str(b, "name") }
            val parentBatchIds = remember(b) { mutableStateListOf<Int>().apply { addAll(parseParentIds(b)) } }
            var customName by remember(b) { mutableStateOf(Models.str(b, "custom_name").ifEmpty { Models.str(b, "name") }) }
            var thumbUrl by remember(b) { mutableStateOf(Models.str(b, "thumb_url")) }
            var sortStr by remember(b) { mutableStateOf("${Models.num(b, "sort_order")}") }
            var priceStr by remember(b) { mutableStateOf("${Models.num(b, "price")}") }
            var category by remember(b) { mutableStateOf(Models.str(b, "category").ifEmpty { "courses" }) }
            var hidden by remember(b) { mutableStateOf(Models.bool(b, "hidden")) }
            var isNew by remember(b) { mutableStateOf(Models.bool(b, "is_new")) }

            AlertDialog(
                onDismissRequest = { editLiveBatch = null },
                title = { Text("Edit Extracted Batch", fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Original: $origName", color = cs.onSurfaceVariant, fontSize = 11.sp)
                        OutlinedTextField(value = customName, onValueChange = { customName = it }, label = { Text("Custom Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = thumbUrl, onValueChange = { thumbUrl = it }, label = { Text("Thumbnail URL (blank = Default Thumb)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("Put inside Custom Batches (Multi-Select)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val noneSel = parentBatchIds.isEmpty()
                            Surface(
                                color = if (noneSel) cs.primary else cs.surfaceVariant,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { parentBatchIds.clear() },
                            ) {
                                Text((if (noneSel) "✓ " else "") + "Top-Level", color = if (noneSel) Color.White else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            customBatchesForPicker.forEach { (id, nm) ->
                                val sel = parentBatchIds.contains(id)
                                Surface(
                                    color = if (sel) cs.primary else cs.surfaceVariant,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                        if (sel) parentBatchIds.remove(id) else parentBatchIds.add(id)
                                    },
                                ) {
                                    Text((if (sel) "✓ " else "") + nm, color = if (sel) Color.White else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = sortStr, onValueChange = { sortStr = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Order") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = priceStr, onValueChange = { priceStr = it.filter { ch -> ch.isDigit() } },
                                label = { Text("Price (₹)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("courses", "live", "tests", "syllabus", "notice", "study_material").forEach { cat ->
                                val sel = category == cat
                                Surface(
                                    color = if (sel) cs.primary else cs.surfaceVariant,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { category = cat },
                                ) {
                                    Text(cat, color = if (sel) Color.White else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Hide from students", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Switch(checked = hidden, onCheckedChange = { hidden = it })
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Show NEW badge", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Switch(checked = isNew, onCheckedChange = { isNew = it })
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { editLiveBatch = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(onClick = {
                        val saveName = if (customName.trim() == origName) "" else customName.trim()
                        val ord = sortStr.toIntOrNull() ?: 0
                        val pr = priceStr.toIntOrNull() ?: 0
                        editLiveBatch = null
                        change(Api.Job {
                            Api.adminSaveInstituteBatchMeta(sid, cid, parentBatchIds.toList(), saveName, thumbUrl, category, hidden, ord, pr, isNew)
                            null
                        }, "Batch updated!")
                    }) { Text("Save") }
                },
            )
        }

        deleteLiveBatch?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val bname = Models.str(b, "name")
            AlertDialog(
                onDismissRequest = { deleteLiveBatch = null },
                title = { Text("Delete extracted batch?", fontWeight = FontWeight.ExtraBold) },
                text = { Text("'$bname' and its cached video URLs/folders will be removed.") },
                dismissButton = { TextButton(onClick = { deleteLiveBatch = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            deleteLiveBatch = null
                            change(Api.Job { Api.adminInstituteDeleteBatch(sid, cid); null }, "Batch deleted!")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = Color.White),
                    ) { Text("Delete") }
                },
            )
        }

        deleteDialog?.let { (m, lecture) ->
            val dLvl = if (lecture) 3 else lvl
            val isLinkedSub = !lecture && dLvl == 1 && Models.bool(m, "linked") && path.isNotEmpty()
            AlertDialog(
                onDismissRequest = { deleteDialog = null },
                title = {
                    Text(
                        if (isLinkedSub) "Unlink subject?" else "Delete ${WORDS[dLvl]}?",
                        fontFamily = DisplayFont,
                        fontWeight = FontWeight.Bold,
                    )
                },
                text = {
                    Text(
                        when {
                            isLinkedSub -> "Removes this link from this batch only. The original subject and all its videos stay safe."
                            lecture -> "This lecture is deleted."
                            else -> "Everything inside it is deleted too."
                        }
                    )
                },
                dismissButton = { TextButton(onClick = { deleteDialog = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            deleteDialog = null
                            if (isLinkedSub) {
                                change(Api.Job { Api.unlinkSubjectFromBatch(path[0], Models.num(m, "id")); null }, "Unlinked.")
                            } else {
                                change(Api.Job { Api.deleteItem(KINDS[dLvl], Models.num(m, "id")); null }, "Deleted.")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text(if (isLinkedSub) "Unlink" else "Delete") }
                },
            )
        }
    }

    @Composable
    private fun ContentCard(
        m: JsonObject,
        lecture: Boolean,
        sub: String,
        onClick: () -> Unit,
        onEdit: () -> Unit,
        onDelete: () -> Unit,
        titleOverride: String? = null,
    ) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(22.dp)
        var menuOpen by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().cardSurface(shape).clickable(onClick = onClick)
                .padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(
                    if (lecture) Brush.linearGradient(listOf(cs.surfaceContainerHighest, cs.surfaceContainerHighest))
                    else Brush.linearGradient(listOf(cs.primary, Color(0xFF4A0D16)))
                ),
                contentAlignment = Alignment.Center,
            ) {
                MIcon(
                    if (lecture) R.drawable.m_play else R.drawable.m_folder_outline,
                    if (lecture) cs.primary else Color.White, 22.dp,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    titleOverride ?: titleOf(m), color = cs.onSurface, fontSize = 16.sp,
                    fontWeight = FontWeight.Bold, fontFamily = DisplayFont,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (sub.isNotEmpty()) {
                    Text(sub, color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    MIcon(R.drawable.ic_more, cs.onSurface, 22.dp)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("Delete", color = cs.error) }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }

    @Composable
    private fun LectureDialog(
        lecture: JsonObject?,
        lvl: Int,
        folderId: Int?,
        onDismiss: () -> Unit,
        onSave: (Int?, String, Int?, String, String, String, Boolean, String, Map<String, String>, Int, Boolean) -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        var title by remember(lecture) { mutableStateOf(lecture?.let { Models.str(it, "title") } ?: "") }
        var video by remember(lecture) { mutableStateOf(lecture?.let { Models.str(it, "video_url") } ?: "") }
        var pdf by remember(lecture) { mutableStateOf(lecture?.let { Models.str(it, "pdf_url") } ?: "") }
        var thumb by remember(lecture) { mutableStateOf(lecture?.let { Models.str(it, "thumb_url") } ?: "") }
        var free by remember(lecture) { mutableStateOf(lecture?.let { Models.bool(it, "free") } ?: false) }
        var orderTxt by remember(lecture) { mutableStateOf(lecture?.let { val o = Models.num(it, "sort_order"); if (o > 0) o.toString() else "" } ?: "") }
        var isNew by remember(lecture) { mutableStateOf(lecture?.let { Models.bool(it, "is_new") } ?: false) }
        val initQ = remember(lecture) {
            if (lecture != null && lecture.has("quality_urls") && lecture.get("quality_urls").isJsonObject) lecture.getAsJsonObject("quality_urls") else JsonObject()
        }
        var q360 by remember(lecture) { mutableStateOf(Models.str(initQ, "360p")) }
        var q480 by remember(lecture) { mutableStateOf(Models.str(initQ, "480p")) }
        var q720 by remember(lecture) { mutableStateOf(Models.str(initQ, "720p")) }
        var q1080 by remember(lecture) { mutableStateOf(Models.str(initQ, "1080p")) }
        var q2k by remember(lecture) { mutableStateOf(Models.str(initQ, "2k")) }

        val id: Int? = lecture?.let { Models.num(it, "id") }
        val folderKind = when (lvl) { 3 -> "unit"; 2 -> "subject"; else -> "batch" }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (lecture == null) "New lecture" else "Edit lecture", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title, onValueChange = { title = it },
                        label = { Text("Lecture title") }, singleLine = true,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = video, onValueChange = { video = it },
                        label = { Text("Video link (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Multi-Quality Links (optional)", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = q360, onValueChange = { q360 = it }, label = { Text("360p Telegram / video link") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = q480, onValueChange = { q480 = it }, label = { Text("480p Telegram / video link") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = q720, onValueChange = { q720 = it }, label = { Text("720p Telegram / video link") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = q1080, onValueChange = { q1080 = it }, label = { Text("1080p Telegram / video link") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = q2k, onValueChange = { q2k = it }, label = { Text("2K Telegram / video link") }, singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = pdf, onValueChange = { pdf = it },
                        label = { Text("PDF link (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = thumb, onValueChange = { thumb = it },
                        label = { Text(THUMB_HINT) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = orderTxt, onValueChange = { orderTxt = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Position (1 = top, blank = newest first)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Show NEW Tag", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(checked = isNew, onCheckedChange = { isNew = it })
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Free in Demo Mode", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(checked = free, onCheckedChange = { free = it })
                    }
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        val t = title.trim()
                        if (t.isEmpty()) { toast("Enter a title."); return@Button }
                        val qMap = mutableMapOf<String, String>()
                        if (q360.isNotBlank()) qMap["360p"] = q360.trim()
                        if (q480.isNotBlank()) qMap["480p"] = q480.trim()
                        if (q720.isNotBlank()) qMap["720p"] = q720.trim()
                        if (q1080.isNotBlank()) qMap["1080p"] = q1080.trim()
                        if (q2k.isNotBlank()) qMap["2k"] = q2k.trim()
                        onSave(id, folderKind, folderId, t, video.trim(), pdf.trim(), free, thumb.trim(), qMap, orderTxt.toIntOrNull() ?: 0, isNew)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                ) { Text("Save") }
            },
        )
    }

    @Composable
    private fun TgTopicImportDialog(
        lvl: Int,
        folderId: Int?,
        busy: Boolean,
        onDismiss: () -> Unit,
        onImport: (String, Int?, String, String, Boolean, Boolean, Boolean, Boolean) -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        var topicId by remember { mutableStateOf("") }
        var chatId by remember { mutableStateOf("") }
        var free by remember { mutableStateOf(false) }
        var skipDup by remember { mutableStateOf(true) }
        var autoSync by remember { mutableStateOf(true) }
        var removeDeleted by remember { mutableStateOf(true) }
        val folderKind = when (lvl) { 3 -> "unit"; 2 -> "subject"; else -> "batch" }

        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Import from TG Topic", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = topicId, onValueChange = { topicId = it },
                        label = { Text("Topic ID or Topic Link") },
                        placeholder = { Text("e.g. 42 or https://t.me/c/.../42") },
                        singleLine = true,
                        enabled = !busy,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = chatId, onValueChange = { chatId = it },
                        label = { Text("Group ID / @username (optional)") },
                        placeholder = { Text("Blank = default channel") },
                        singleLine = true,
                        enabled = !busy,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "File extensions (.mp4, .MP3, .pdf, .m3u8, .mpd) are removed automatically from lecture names.",
                        color = cs.onSurfaceVariant, fontSize = 11.sp, lineHeight = 16.sp,
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Free in Demo Mode", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(checked = free, onCheckedChange = { free = it }, enabled = !busy)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Skip duplicate links", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(checked = skipDup, onCheckedChange = { skipDup = it }, enabled = !busy)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-sync new videos", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Switch(checked = autoSync, onCheckedChange = { autoSync = it }, enabled = !busy)
                    }
                    if (autoSync) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Remove deleted videos", color = cs.onSurface, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Switch(checked = removeDeleted, onCheckedChange = { removeDeleted = it }, enabled = !busy)
                        }
                    }
                    if (busy) {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                            Text("Importing videos from Telegram...", color = cs.onSurfaceVariant, fontSize = 13.sp)
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") }
            },
            confirmButton = {
                Button(
                    enabled = !busy,
                    onClick = {
                        val tid = topicId.trim()
                        if (tid.isEmpty()) { toast("Enter a topic ID or link."); return@Button }
                        onImport(folderKind, folderId, chatId.trim(), tid, free, skipDup, autoSync, removeDeleted)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                ) { Text(if (busy) "Importing..." else "Import") }
            },
        )
    }
}

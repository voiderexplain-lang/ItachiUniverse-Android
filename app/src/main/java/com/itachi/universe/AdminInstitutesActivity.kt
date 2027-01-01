package com.itachi.universe

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.*
import kotlinx.coroutines.delay

class AdminInstitutesActivity : BaseActivity() {
    private var batches by mutableStateOf<List<JsonObject>>(emptyList())
    private var customBatches by mutableStateOf<List<Pair<Int, String>>>(emptyList())
    private var sessions by mutableStateOf<List<JsonObject>>(emptyList())
    private var dirApps by mutableStateOf<List<JsonObject>>(emptyList())
    private var cacheStats by mutableStateOf<JsonObject?>(null)
    private var loading by mutableStateOf(true)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    // Live Pre-Extraction Progress State (auto-restored from backend on resume/low-RAM restart!)
    private var activeExtractJob by mutableStateOf<JsonObject?>(null)
    private var showExtractDialog by mutableStateOf(false)

    // Selective Batch Extract Picker State (sessionId, instituteName, availableBatches)
    private var extractPickerSession by mutableStateOf<Triple<Int, String, List<JsonObject>>?>(null)
    private var extractPickerLoading by mutableStateOf(false)
    private var deleteBatchTarget by mutableStateOf<JsonObject?>(null)

    // Interactive Folder & Video Browser State
    private var browsingBatch by mutableStateOf<JsonObject?>(null)
    private var folderStack by mutableStateOf<List<Pair<String, String>>>(emptyList()) // (parentId, title)
    private var folderItems by mutableStateOf<List<JsonObject>>(emptyList())
    private var folderLoading by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)
        val directSid = intent.getIntExtra("open_session_id", 0)
        val directCid = intent.getStringExtra("open_course_id") ?: ""
        val directName = intent.getStringExtra("open_course_name") ?: "Course"
        val directFw = intent.getStringExtra("open_fw_hint") ?: "1"
        if (directSid > 0 && directCid.isNotEmpty()) {
            val b = JsonObject().apply {
                addProperty("session_id", directSid)
                addProperty("course_id", directCid)
                addProperty("name", directName)
                addProperty("folder_wise_course", directFw)
            }
            browsingBatch = b
            folderStack = listOf("-1" to directName)
            loadFolderItems(b, "-1", false)
        }
        setContent {
            ItachiTheme(dark) { Root(glassOn) }
        }
    }

    override fun onResume() {
        super.onResume()
        loadAll(false)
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

    private fun loadAll(forceRefresh: Boolean) {
        loading = true
        error = null
        run(Api.Job {
            val bObj = Api.adminInstituteBatches(forceRefresh)
            val sObj = Api.adminInstituteSessions()
            val cObj = try { Api.adminInstituteCacheStats() } catch (_: Exception) { JsonObject() }
            val contentArr = try { Api.adminContent() } catch (_: Exception) { JsonArray() }
            val jobsObj = try { Api.adminInstituteExtractJobs() } catch (_: Exception) { JsonObject() }
            val bList = (bObj.getAsJsonArray("batches") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            val sList = (sObj.getAsJsonArray("sessions") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            val cbList = contentArr.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val o = el.asJsonObject
                val id = Models.num(o, "id")
                val nm = Models.str(o, "name")
                if (id > 0 && nm.isNotEmpty() && !nm.startsWith("__direct__")) id to nm else null
            }
            val jList = (jobsObj.getAsJsonArray("jobs") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            val runningOrLatest = jList.firstOrNull { Models.str(it, "status") == "running" } ?: jList.firstOrNull()
            listOf(bList, sList, cObj, cbList, runningOrLatest ?: JsonObject())
        }, object : Api.Callback<List<Any>> {
            @Suppress("UNCHECKED_CAST")
            override fun onSuccess(r: List<Any>) {
                batches = r[0] as List<JsonObject>
                sessions = r[1] as List<JsonObject>
                cacheStats = r[2] as JsonObject
                customBatches = r[3] as List<Pair<Int, String>>
                val restored = r[4] as JsonObject
                if (restored.has("job_id") && (Models.str(restored, "status") == "running" || activeExtractJob == null)) {
                    activeExtractJob = restored
                }
                loading = false
            }
            override fun onError(e: Api.ApiException) {
                loading = false
                if (e.unauthorized) { toLogin(); return }
                error = e.message ?: "Could not load live institutes."
            }
        })
    }

    private fun loadFolderItems(batch: JsonObject, parentId: String, refresh: Boolean = false) {
        val sid = Models.num(batch, "session_id")
        val cid = Models.str(batch, "course_id")
        val fw = Models.str(batch, "folder_wise_course").ifEmpty { "1" }
        folderLoading = true
        run(Api.Job {
            val res = Api.adminInstituteFolder(sid, cid, parentId, fw, refresh)
            (res.getAsJsonArray("items") ?: JsonArray()).mapNotNull {
                if (!it.isJsonObject) return@mapNotNull null
                val o = it.asJsonObject
                if (Models.str(o, "type").equals("FOLDER", ignoreCase = true) && Models.str(o, "title").trim().equals("home", ignoreCase = true)) null else o
            }
        }, object : Api.Callback<List<JsonObject>> {
            override fun onSuccess(r: List<JsonObject>) {
                folderItems = r
                folderLoading = false
            }
            override fun onError(e: Api.ApiException) {
                folderLoading = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Could not load folder.")
            }
        })
    }

    private fun searchDirectory(q: String) {
        run(Api.Job {
            val res = Api.adminInstituteDirectory(q)
            (res.getAsJsonArray("apps") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
        }, object : Api.Callback<List<JsonObject>> {
            override fun onSuccess(r: List<JsonObject>) { dirApps = r }
            override fun onError(e: Api.ApiException) {}
        })
    }

    private fun startExtraction(
        sessionId: Int,
        courseId: String = "",
        courseIds: List<String>? = null,
        forceRefresh: Boolean = false,
        folderIds: List<String>? = null,
    ) {
        busy = true
        run(Api.Job { Api.adminInstituteStartExtract(sessionId, courseId, courseIds, folderIds, forceRefresh) }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                busy = false
                val j = r.getAsJsonObject("job")
                if (j != null) {
                    activeExtractJob = j
                    showExtractDialog = true
                }
                toast(if (!folderIds.isNullOrEmpty()) "Selected folder extraction started!" else "Batch extraction started!")
            }
            override fun onError(e: Api.ApiException) {
                busy = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Could not start extraction.")
            }
        })
    }

    private fun startPdfSync(
        sessionId: Int,
        courseId: String,
        folderIds: List<String>? = null,
        forceRefresh: Boolean = false,
    ) {
        busy = true
        run(Api.Job { Api.adminInstituteSyncPdfs(sessionId, courseId, folderIds, forceRefresh) }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                busy = false
                val j = r.getAsJsonObject("job")
                if (j != null) {
                    activeExtractJob = j
                    showExtractDialog = true
                }
                toast("Syncing PDFs to Telegram...")
            }
            override fun onError(e: Api.ApiException) {
                busy = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Could not start PDF sync.")
            }
        })
    }

    private fun downloadBatchTxt(sessionId: Int, courseId: String) {
        val u = Api.adminInstituteBatchTxtUrl(sessionId, courseId)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
            toast("Downloading batch TXT...")
        } catch (_: Exception) {
            toast("No app found to download TXT.")
        }
    }

    private fun openBatchExtractPicker(sessionId: Int, instituteName: String) {
        extractPickerLoading = true
        toast("Fetching available batches...")
        run(Api.Job { Api.adminInstituteSessionBatches(sessionId, true) }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                extractPickerLoading = false
                val list = (r.getAsJsonArray("batches") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
                if (list.isEmpty()) {
                    toast("No batches found in $instituteName")
                } else {
                    extractPickerSession = Triple(sessionId, instituteName, list)
                }
            }
            override fun onError(e: Api.ApiException) {
                extractPickerLoading = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Could not fetch batches.")
            }
        })
    }

    private fun connectAndExtract(doneMsg: String, job: Api.Job<JsonObject>) {
        busy = true
        run(job, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                busy = false
                toast(doneMsg)
                loadAll(true)
            }
            override fun onError(e: Api.ApiException) {
                busy = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Connection failed.")
            }
        })
    }

    private fun pollExtractStatus(jobId: String) {
        run(Api.Job { Api.adminInstituteExtractStatus(jobId) }, object : Api.Callback<JsonObject> {
            override fun onSuccess(r: JsonObject) {
                val j = r.getAsJsonObject("job") ?: return
                val prevStatus = activeExtractJob?.let { Models.str(it, "status") } ?: ""
                activeExtractJob = j
                val newStatus = Models.str(j, "status")
                if (prevStatus == "running" && newStatus == "done") {
                    toast("Extraction complete! All URLs encrypted in DB.")
                    loadAll(false)
                }
            }
            override fun onError(e: Api.ApiException) {}
        })
    }

    private fun doAction(doneMsg: String, reloadRefresh: Boolean = false, job: Api.Job<Any?>) {
        busy = true
        run(job, object : Api.Callback<Any?> {
            override fun onSuccess(r: Any?) {
                busy = false
                toast(doneMsg)
                loadAll(reloadRefresh)
            }
            override fun onError(e: Api.ApiException) {
                busy = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Action failed.")
            }
        })
    }

    private fun doItemAction(doneMsg: String, job: Api.Job<Any?>) {
        busy = true
        run(job, object : Api.Callback<Any?> {
            override fun onSuccess(r: Any?) {
                busy = false
                toast(doneMsg)
                val b = browsingBatch
                val curPid = folderStack.lastOrNull()?.first ?: "-1"
                if (b != null) loadFolderItems(b, curPid, false)
            }
            override fun onError(e: Api.ApiException) {
                busy = false
                if (e.unauthorized) toLogin() else toast(e.message ?: "Action failed.")
            }
        })
    }

    @Composable
    private fun Root(glassOn: Boolean) {
        val cs = MaterialTheme.colorScheme
        var activeTab by remember { mutableStateOf(0) }
        var batchQuery by remember { mutableStateOf("") }
        var batchFilter by remember { mutableStateOf(0) } // 0=All, 1=Extracted, 2=Not Extracted
        var dirQuery by remember { mutableStateOf("") }
        var editBatch by remember { mutableStateOf<JsonObject?>(null) }
        var editItem by remember { mutableStateOf<JsonObject?>(null) }
        var addInstitute by remember { mutableStateOf<Pair<String, String>?>(null) }
        var folderPickerBatch by remember { mutableStateOf<JsonObject?>(null) }
        var cloneBatchTarget by remember { mutableStateOf<JsonObject?>(null) }
        var folderPickerMode by remember { mutableStateOf("video") } // "video" or "pdf"

        LaunchedEffect(activeTab, dirQuery) {
            if (activeTab == 1) {
                delay(280)
                searchDirectory(dirQuery)
            }
        }

        val extractJobId = activeExtractJob?.let { Models.str(it, "job_id") } ?: ""
        val extractStatus = activeExtractJob?.let { Models.str(it, "status") } ?: ""
        LaunchedEffect(extractJobId, extractStatus) {
            if (extractJobId.isNotEmpty() && extractStatus == "running") {
                while (true) {
                    delay(1200)
                    pollExtractStatus(extractJobId)
                }
            }
        }

        val customBatchMap = remember(customBatches) { customBatches.toMap() }
        val filteredBatches = remember(batches, batchQuery, batchFilter) {
            val q = batchQuery.trim().lowercase()
            batches.filter {
                val extOk = when (batchFilter) {
                    1 -> Models.bool(it, "is_extracted") || Models.num(it, "extracted_count") > 0
                    2 -> !Models.bool(it, "is_extracted") && Models.num(it, "extracted_count") == 0
                    else -> true
                }
                val qOk = q.isEmpty() ||
                    Models.str(it, "name").lowercase().contains(q) ||
                    Models.str(it, "original_name").lowercase().contains(q) ||
                    Models.str(it, "institute_name").lowercase().contains(q)
                extOk && qOk
            }
        }

        // ================= INLINE FOLDER & VIDEO BROWSER =================
        browsingBatch?.let { curBatch ->
            val sid = Models.num(curBatch, "session_id")
            val cid = Models.str(curBatch, "course_id")
            val curNode = folderStack.lastOrNull() ?: ("-1" to Models.str(curBatch, "name"))

            Box(Modifier.fillMaxSize().background(cs.background)) {
                ScreenScaffold(
                    glassOn,
                    if (folderStack.size > 1) folderStack[folderStack.size - 2].second else "Live Course Folders",
                    curNode.second,
                    {
                        if (folderStack.size > 1) {
                            val nextStack = folderStack.dropLast(1)
                            folderStack = nextStack
                            loadFolderItems(curBatch, nextStack.last().first, false)
                        } else {
                            browsingBatch = null
                            folderStack = emptyList()
                            folderItems = emptyList()
                        }
                    },
                ) { pad ->
                    LazyColumn(
                        Modifier.fillMaxSize().imePadding(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 48.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "f_bar") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${folderItems.size} items in folder", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                OutlinedButton(
                                    onClick = { loadFolderItems(curBatch, curNode.first, true) },
                                    enabled = !folderLoading && !busy,
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text("Force Refresh", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (folderLoading) {
                            item(key = "f_load") {
                                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = cs.primary)
                                }
                            }
                        } else if (folderItems.isEmpty()) {
                            item(key = "f_empty") {
                                Text("No items in this folder.", color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                            }
                        } else {
                            items(folderItems, key = { "it_${Models.str(it, "id")}_${Models.str(it, "type")}" }) { itObj ->
                                val iid = Models.str(itObj, "id")
                                val title = Models.str(itObj, "title")
                                val origTitle = Models.str(itObj, "original_title")
                                val type = Models.str(itObj, "type").uppercase()
                                val hidden = Models.bool(itObj, "hidden")
                                val ord = Models.num(itObj, "sort_order")
                                val extracted = Models.bool(itObj, "extracted")
                                val isFolder = type == "FOLDER"
                                val isVideo = type == "VIDEO" || type == "LIVE"
                                val shape = RoundedCornerShape(18.dp)

                                Column(
                                    Modifier.fillMaxWidth().clip(shape).cardSurface(shape)
                                        .clickable(enabled = isFolder) {
                                            if (isFolder) {
                                                folderStack = folderStack + (iid to title)
                                                loadFolderItems(curBatch, iid, false)
                                            }
                                        }
                                        .padding(13.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Column(Modifier.weight(1f)) {
                                            Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            if (origTitle.isNotEmpty() && origTitle != title) {
                                                Text("Original: $origTitle", color = cs.onSurfaceVariant, fontSize = 10.sp, maxLines = 1)
                                            }
                                            Text("$type • Order #$ord", color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        if (isVideo) {
                                            Surface(
                                                color = if (extracted) Color(0xFF10B981).copy(alpha = 0.15f) else Color(0xFFF59E0B).copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(50),
                                            ) {
                                                Text(
                                                    if (extracted) "Extracted ✓" else "Not Extracted",
                                                    color = if (extracted) Color(0xFF059669) else Color(0xFFD97706),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                        if (hidden) {
                                            Surface(color = Color(0xFFEF4444).copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                                                Text("HIDDEN", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (isFolder) {
                                            Button(
                                                onClick = {
                                                    folderStack = folderStack + (iid to title)
                                                    loadFolderItems(curBatch, iid, false)
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            ) { Text("Open", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        } else if (isVideo && !extracted) {
                                            Button(
                                                onClick = {
                                                    val fw = !itObj.has("folder_wise") || Models.bool(itObj, "folder_wise")
                                                    val yt = Models.num(itObj, "yt_flag")
                                                    doItemAction("Video extracted & encrypted!") {
                                                        Api.adminInstituteExtractOneVideo(sid, cid, iid, origTitle.ifEmpty { title }, fw, yt)
                                                    }
                                                },
                                                enabled = !busy,
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            ) { Text("Extract", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                doItemAction("Moved up") {
                                                    Api.adminSaveInstituteItemMeta(sid, cid, iid, Models.str(itObj, "custom_title"), hidden, ord - 1)
                                                }
                                            },
                                            enabled = !busy,
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                                        ) { Text("↑", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                                        OutlinedButton(
                                            onClick = {
                                                doItemAction("Moved down") {
                                                    Api.adminSaveInstituteItemMeta(sid, cid, iid, Models.str(itObj, "custom_title"), hidden, ord + 1)
                                                }
                                            },
                                            enabled = !busy,
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                                        ) { Text("↓", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                                        OutlinedButton(
                                            onClick = { editItem = itObj },
                                            enabled = !busy,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(vertical = 6.dp),
                                        ) { Text("Edit", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                        OutlinedButton(
                                            onClick = {
                                                doItemAction(if (hidden) "Item unhidden!" else "Item hidden!") {
                                                    Api.adminSaveInstituteItemMeta(sid, cid, iid, Models.str(itObj, "custom_title"), !hidden, ord)
                                                }
                                            },
                                            enabled = !busy,
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        ) { Text(if (hidden) "Unhide" else "Hide", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Full Edit Lecture / Folder Item Dialog (with decrypted Video, Multi-Quality & PDF links)
            editItem?.let { itObj ->
                val iid = Models.str(itObj, "id")
                val mtype = Models.str(itObj, "type").uppercase()
                val isFolder = mtype == "FOLDER"
                val origTitle = Models.str(itObj, "original_title").ifEmpty { Models.str(itObj, "title") }
                var customTitle by remember(itObj) { mutableStateOf(Models.str(itObj, "custom_title").ifEmpty { Models.str(itObj, "title") }) }
                var sortStr by remember(itObj) { mutableStateOf("${Models.num(itObj, "sort_order")}") }
                var hidden by remember(itObj) { mutableStateOf(Models.bool(itObj, "hidden")) }
                var videoUrl by remember(itObj) { mutableStateOf("") }
                var q360 by remember(itObj) { mutableStateOf("") }
                var q480 by remember(itObj) { mutableStateOf("") }
                var q720 by remember(itObj) { mutableStateOf("") }
                var q1080 by remember(itObj) { mutableStateOf("") }
                var q2k by remember(itObj) { mutableStateOf("") }
                var pdfUrl by remember(itObj) { mutableStateOf(Models.str(itObj, "pdf_url")) }
                var loadingLinks by remember(itObj) { mutableStateOf(!isFolder) }

                LaunchedEffect(sid, cid, iid, isFolder) {
                    if (!isFolder) {
                        loadingLinks = true
                        run(Api.Job { Api.adminInstituteItemDetails(sid, cid, iid) }, object : Api.Callback<JsonObject> {
                            override fun onSuccess(r: JsonObject) {
                                videoUrl = Models.str(r, "video_url")
                                q360 = Models.str(r, "q360")
                                q480 = Models.str(r, "q480")
                                q720 = Models.str(r, "q720")
                                q1080 = Models.str(r, "q1080")
                                q2k = Models.str(r, "q2k")
                                val p = Models.str(r, "pdf_url")
                                if (p.isNotEmpty()) pdfUrl = p
                                loadingLinks = false
                            }
                            override fun onError(e: Api.ApiException) { loadingLinks = false }
                        })
                    }
                }

                AlertDialog(
                    onDismissRequest = { editItem = null },
                    title = { Text(if (isFolder) "Edit Folder" else "Edit Lecture & Links", fontWeight = FontWeight.ExtraBold) },
                    text = {
                        Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Text("Original: $origTitle", color = cs.onSurfaceVariant, fontSize = 11.sp)
                            OutlinedTextField(value = customTitle, onValueChange = { customTitle = it }, label = { Text("Lecture / Folder Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                            if (!isFolder) {
                                if (loadingLinks) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.primary)
                                        Text("Loading decrypted video & PDF links...", fontSize = 11.sp, color = cs.onSurfaceVariant)
                                    }
                                }
                                OutlinedTextField(value = videoUrl, onValueChange = { videoUrl = it }, label = { Text("Video link (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Text("Multi-Quality Links (optional)", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = cs.onSurface)
                                OutlinedTextField(value = q360, onValueChange = { q360 = it }, label = { Text("360p Telegram / video link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = q480, onValueChange = { q480 = it }, label = { Text("480p Telegram / video link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = q720, onValueChange = { q720 = it }, label = { Text("720p Telegram / video link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = q1080, onValueChange = { q1080 = it }, label = { Text("1080p Telegram / video link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = q2k, onValueChange = { q2k = it }, label = { Text("2K Telegram / video link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = pdfUrl, onValueChange = { pdfUrl = it }, label = { Text("PDF link (Telegram / direct URL)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }

                            OutlinedTextField(
                                value = sortStr, onValueChange = { sortStr = it.filter { ch -> ch.isDigit() || ch == '-' } },
                                label = { Text("Position / Sort Order") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Hide from students", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Switch(checked = hidden, onCheckedChange = { hidden = it })
                            }
                            TextButton(onClick = {
                                editItem = null
                                doItemAction("Reset to original!") { Api.adminResetInstituteItemMeta(sid, cid, iid) }
                            }) { Text("Reset Title/Order to Default", color = cs.error, fontSize = 12.sp) }
                        }
                    },
                    confirmButton = {
                        Button(onClick = {
                            val saveTitle = if (customTitle.trim() == origTitle) "" else customTitle.trim()
                            val ord = sortStr.toIntOrNull() ?: 0
                            editItem = null
                            if (isFolder) {
                                doItemAction("Folder updated!") { Api.adminSaveInstituteItemMeta(sid, cid, iid, saveTitle, hidden, ord) }
                            } else {
                                doItemAction("Lecture & links saved!") {
                                    Api.adminInstituteSaveItemLinks(
                                        sid, cid, iid, origTitle, saveTitle, hidden, ord,
                                        videoUrl, q360, q480, q720, q1080, q2k, pdfUrl
                                    )
                                }
                            }
                        }) { Text("Save") }
                    },
                    dismissButton = { TextButton(onClick = { editItem = null }) { Text("Cancel") } },
                )
            }
            return
        }

        // ================= MAIN LIVE INSTITUTES MANAGER =================
        Column(Modifier.fillMaxSize().background(cs.background)) {
            Surface(
                color = cs.surfaceContainerHigh,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(cs.primary).clickable { finish() },
                        contentAlignment = Alignment.Center,
                    ) { MIcon(R.drawable.m_arrow_left, Color.White, 20.dp) }
                    Column(Modifier.weight(1f)) {
                        Text("Live Institutes", color = cs.onSurface, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, maxLines = 1)
                        Text("AppX & Portal Manager", color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                    Surface(
                        color = cs.primary.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = !loading && !busy) { loadAll(true) },
                    ) {
                        Text(
                            if (loading) "..." else "Refresh",
                            color = cs.primary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "tabs") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Batches (${batches.size})", "Institutes (${sessions.size})", "Sync & Cache").forEachIndexed { idx, lbl ->
                                val sel = activeTab == idx
                                Surface(
                                    color = if (sel) cs.primary else cs.surfaceVariant.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).clickable { activeTab = idx },
                                ) {
                                    Text(
                                        lbl,
                                        color = if (sel) Color.White else cs.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    }

                    activeExtractJob?.let { job ->
                        val jStatus = Models.str(job, "status")
                        val jPct = Models.num(job, "percent")
                        val jBatch = Models.str(job, "current_batch").ifEmpty { Models.str(job, "institute_name") }
                        val jItem = Models.str(job, "current_item").ifEmpty { Models.str(job, "current_folder") }
                        val jDone = Models.num(job, "videos_done") + Models.num(job, "videos_skipped_cached")
                        val jTot = Models.num(job, "videos_total")
                        item(key = "extract_banner") {
                            val shape = RoundedCornerShape(18.dp)
                            Column(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).clickable { showExtractDialog = true }.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (jStatus == "running") "Extracting & Encrypting ($jPct%)" else "Extraction ${jStatus.uppercase()}",
                                        color = cs.primary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                    Text("View Live →", color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                LinearProgressIndicator(
                                    progress = { (jPct.coerceIn(0, 100)) / 100f },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                                    color = cs.primary,
                                )
                                Text(
                                    "$jBatch • $jDone/$jTot videos • $jItem",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    cacheStats?.let { st ->
                        item(key = "stats") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MiniStat("DB URLs", "${Models.num(st, "cached_videos")}", cs.primary, Modifier.weight(1f))
                                MiniStat("Hits Saved", "${Models.num(st, "cache_hits_saved")}", Color(0xFF10B981), Modifier.weight(1f))
                                MiniStat("Folders", "${Models.num(st, "cached_folders")}", Color(0xFF0EA5E9), Modifier.weight(1f))
                                MiniStat("Live/Upc", "${Models.num(st, "live_now")}/${Models.num(st, "upcoming_live")}", Color(0xFFF59E0B), Modifier.weight(1f))
                            }
                        }
                    }

                    if (error != null) {
                        item(key = "err") { Text(error!!, color = cs.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }

                    if (loading && batches.isEmpty() && sessions.isEmpty()) {
                        item(key = "loader") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = cs.primary)
                            }
                        }
                    }

                    if (activeTab == 0) {
                        item(key = "batch_bar") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = batchQuery,
                                    onValueChange = { batchQuery = it },
                                    placeholder = { Text("Search live batches...", fontSize = 13.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                Button(
                                    onClick = { loadAll(true) },
                                    enabled = !loading && !busy,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                                ) { Text("Refresh", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            }
                        }

                        item(key = "batch_filter_chips") {
                            val extCount = batches.count { Models.bool(it, "is_extracted") || Models.num(it, "extracted_count") > 0 }
                            val notExtCount = batches.size - extCount
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("All (${batches.size})", "Extracted ($extCount)", "Not Extracted ($notExtCount)").forEachIndexed { idx, lbl ->
                                    val sel = batchFilter == idx
                                    Surface(
                                        color = if (sel) cs.primary else cs.surfaceVariant.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable { batchFilter = idx },
                                    ) {
                                        Text(
                                            lbl,
                                            color = if (sel) Color.White else cs.onSurface,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredBatches.isEmpty() && !loading) {
                            item(key = "no_batches") {
                                Text("No live batches found. Open the Institutes tab to add an AppX institute.", color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                            }
                        }

                        items(filteredBatches, key = { "b_${Models.num(it, "session_id")}_${Models.str(it, "course_id")}" }) { b ->
                            val sid = Models.num(b, "session_id")
                            val cid = Models.str(b, "course_id")
                            val pbids = parseParentIds(b)
                            val name = Models.str(b, "name")
                            val origName = Models.str(b, "original_name")
                            val inst = Models.str(b, "institute_name")
                            val hidden = Models.bool(b, "hidden")
                            val isNew = Models.bool(b, "is_new")
                            val price = Models.num(b, "price")
                            val sortOrder = Models.num(b, "sort_order")
                            val cat = Models.str(b, "category").ifEmpty { "courses" }
                            val thumb = Models.str(b, "thumb_url")
                            val shape = RoundedCornerShape(20.dp)

                            var cardMenuOpen by remember(sid, cid) { mutableStateOf(false) }
                            val extCnt = Models.num(b, "extracted_count")
                            val usingDefThumb = Models.bool(b, "using_default_thumb")
                            Column(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        Modifier.padding(top = 2.dp).size(width = 4.dp, height = 38.dp).clip(RoundedCornerShape(50))
                                            .background(if (extCnt > 0) Color(0xFF10B981) else cs.primary)
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(name, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                            if (isNew) {
                                                Surface(color = cs.primary, shape = RoundedCornerShape(6.dp)) {
                                                    Text("NEW", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                                                }
                                            }
                                        }
                                        Text("$inst • #$sortOrder • $cat", color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Box {
                                        Box(
                                            Modifier.size(34.dp).clip(CircleShape).background(cs.surfaceVariant.copy(alpha = 0.6f)).clickable { cardMenuOpen = true },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("⋮", color = cs.onSurface, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        DropdownMenu(expanded = cardMenuOpen, onDismissRequest = { cardMenuOpen = false }) {
                                            DropdownMenuItem(
                                                text = { Text("Edit / Link Folders", fontWeight = FontWeight.SemiBold) },
                                                onClick = { cardMenuOpen = false; editBatch = b },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Sync PDFs to Telegram", color = Color(0xFF0284C7), fontWeight = FontWeight.Bold) },
                                                onClick = { cardMenuOpen = false; folderPickerMode = "pdf"; folderPickerBatch = b },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Download Batch TXT", color = Color(0xFF059669), fontWeight = FontWeight.Bold) },
                                                onClick = { cardMenuOpen = false; downloadBatchTxt(sid, cid) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Clone to Content Manager", color = Color(0xFF7C3AED), fontWeight = FontWeight.ExtraBold) },
                                                onClick = { cardMenuOpen = false; cloneBatchTarget = b },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(if (hidden) "Unhide Batch" else "Hide Batch", fontWeight = FontWeight.SemiBold) },
                                                onClick = {
                                                    cardMenuOpen = false
                                                    doAction(if (hidden) "Batch unhidden!" else "Batch hidden!") {
                                                        Api.adminSaveInstituteBatchMeta(
                                                            sid, cid, pbids,
                                                            Models.str(b, "custom_name"),
                                                            thumb, cat, !hidden, sortOrder, price, isNew
                                                        )
                                                    }
                                                },
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete / Archive", color = cs.error, fontWeight = FontWeight.Bold) },
                                                onClick = { cardMenuOpen = false; deleteBatchTarget = b },
                                            )
                                        }
                                    }
                                }

                                // Compact, non-clipped metadata strip
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        color = if (extCnt > 0) Color(0xFF10B981).copy(alpha = 0.14f) else Color(0xFFF59E0B).copy(alpha = 0.15f),
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            if (extCnt > 0) "✓ $extCnt videos" else "Pending",
                                            color = if (extCnt > 0) Color(0xFF059669) else Color(0xFFD97706),
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                    if (pbids.isNotEmpty()) {
                                        val insideLbl = if (pbids.size == 1) (customBatchMap[pbids[0]] ?: "#${pbids[0]}") else "${pbids.size} courses"
                                        Surface(color = cs.primaryContainer.copy(alpha = 0.7f), shape = RoundedCornerShape(50), modifier = Modifier.weight(1f, fill = false)) {
                                            Text(
                                                "In: $insideLbl",
                                                color = cs.onPrimaryContainer,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                    if (hidden) {
                                        Surface(color = Color(0xFFEF4444).copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                                            Text("HIDDEN", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                    if (price > 0) {
                                        Text("₹$price", color = cs.primary, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                    if (thumb.isNotEmpty() || usingDefThumb) {
                                        Text(if (thumb.isNotEmpty()) "Thumb ✓" else "Def ✓", color = cs.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                // Clean 2-button primary action row
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            browsingBatch = b
                                            folderStack = listOf("-1" to name)
                                            loadFolderItems(b, "-1", false)
                                        },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(vertical = 9.dp),
                                    ) { Text("Open Content", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold) }
                                    OutlinedButton(
                                        onClick = { folderPickerMode = "video"; folderPickerBatch = b },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(14.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                                    ) { Text("Extract", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }

                    if (activeTab == 1) {
                        item(key = "inst_hdr") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Connected Sessions (${sessions.size})", color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                TextButton(onClick = { addInstitute = "Custom Institute" to "" }) { Text("+ Custom URL", fontWeight = FontWeight.Bold) }
                            }
                        }

                        items(sessions, key = { "s_${Models.num(it, "id")}" }) { s ->
                            val sid = Models.num(s, "id")
                            val nm = Models.str(s, "institute_name")
                            val lbl = Models.str(s, "account_label")
                            val scope = Models.str(s, "scope").uppercase()
                            val active = Models.bool(s, "is_active")
                            val shape = RoundedCornerShape(18.dp)
                            Row(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(nm, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$scope • $lbl", color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = { openBatchExtractPicker(sid, nm) },
                                    enabled = !busy && !extractPickerLoading && active,
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Extract", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                OutlinedButton(
                                    onClick = { doAction(if (active) "Disabled" else "Enabled", true) { Api.adminInstituteToggleSession(sid) } },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) { Text(if (active) "ON" else "OFF", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                TextButton(
                                    onClick = { doAction("Session deleted", true) { Api.adminInstituteDeleteSession(sid) } },
                                    enabled = !busy,
                                ) { Text("Delete", color = cs.error, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                        }

                        item(key = "dir_search") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Add Global AppX Institute (2,420+ Directory)", color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                                OutlinedTextField(
                                    value = dirQuery,
                                    onValueChange = { dirQuery = it },
                                    placeholder = { Text("Search coaching / AppX name...", fontSize = 13.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        items(dirApps, key = { "d_${Models.str(it, "api")}_${Models.str(it, "name")}" }) { app ->
                            val nm = Models.str(app, "name")
                            val apiUrl = Models.str(app, "api")
                            val shape = RoundedCornerShape(16.dp)
                            Row(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).clickable { addInstitute = nm to apiUrl }.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(nm, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(apiUrl, color = cs.onSurfaceVariant, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("Add", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }

                    if (activeTab == 2) {
                        item(key = "sync_tools") {
                            val shape = RoundedCornerShape(20.dp)
                            Column(Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Live Sync & Database Cache", color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                                Text("Video URLs & AppX folders are cached in PostgreSQL so folders never disappear on back and scheduled live classes auto-update in IST.", color = cs.onSurfaceVariant, fontSize = 12.sp)
                                Button(
                                    onClick = { doAction("Live, scheduled & today sync started!") { Api.adminInstituteSyncNow() } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) { Text("Sync Live & Scheduled Classes Now", fontWeight = FontWeight.Bold) }
                                OutlinedButton(
                                    onClick = { doAction("Folder DB cache refreshed!", true) { Api.adminInstituteClearCache(false, true) } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) { Text("Clear Saved Folder Cache (Keep Video URLs)", fontWeight = FontWeight.Bold) }
                                OutlinedButton(
                                    onClick = { doAction("All video & folder caches cleared!", true) { Api.adminInstituteClearCache(true, true) } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) { Text("Purge All DB Video + Folder Caches", color = cs.error, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }

        // ================= EDIT LIVE BATCH DIALOG (WITH CUSTOM BATCH PARENT PICKER) =================
        editBatch?.let { b ->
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
                onDismissRequest = { editBatch = null },
                title = { Text("Customize Live Batch", fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Original: $origName", color = cs.onSurfaceVariant, fontSize = 11.sp)
                        OutlinedTextField(value = customName, onValueChange = { customName = it }, label = { Text("Custom Name (Rename)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = thumbUrl, onValueChange = { thumbUrl = it }, label = { Text("Custom Thumbnail URL (Direct / Drive / TG)") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                        Text("Put inside Custom Batches (Multi-Select)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val noneSel = parentBatchIds.isEmpty()
                            Surface(
                                color = if (noneSel) cs.primary else cs.surfaceVariant,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { parentBatchIds.clear() },
                            ) {
                                Text((if (noneSel) "✓ " else "") + "Top-Level (None)", color = if (noneSel) Color.White else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                            }
                            customBatches.forEach { (id, nm) ->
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
                        Text("Category", fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                        TextButton(onClick = {
                            editBatch = null
                            doAction("Batch reset to default!") { Api.adminResetInstituteBatchMeta(sid, cid) }
                        }) { Text("Reset to Default", color = cs.error, fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val saveName = if (customName.trim() == origName) "" else customName.trim()
                        val ord = sortStr.toIntOrNull() ?: 0
                        val pr = priceStr.toIntOrNull() ?: 0
                        editBatch = null
                        doAction("Batch updated!") {
                            Api.adminSaveInstituteBatchMeta(sid, cid, parentBatchIds.toList(), saveName, thumbUrl, category, hidden, ord, pr, isNew)
                        }
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { editBatch = null }) { Text("Cancel") } },
            )
        }

        // ================= ADD GLOBAL INSTITUTE DIALOG =================
        addInstitute?.let { (initName, initUrl) ->
            var instName by remember(initName) { mutableStateOf(initName) }
            var apiUrl by remember(initUrl) { mutableStateOf(initUrl) }
            var mode by remember { mutableStateOf(0) }
            var email by remember { mutableStateOf("") }
            var pass by remember { mutableStateOf("") }
            var mobile by remember { mutableStateOf("") }
            var otp by remember { mutableStateOf("") }
            var otpSent by remember { mutableStateOf(false) }
            var userid by remember { mutableStateOf("") }
            var token by remember { mutableStateOf("") }

            AlertDialog(
                onDismissRequest = { addInstitute = null },
                title = { Text("Add Global Institute", fontWeight = FontWeight.ExtraBold) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = instName, onValueChange = { instName = it }, label = { Text("Institute Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = apiUrl, onValueChange = { apiUrl = it }, label = { Text("API URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("Password", "OTP", "Token").forEachIndexed { idx, lbl ->
                                Surface(
                                    color = if (mode == idx) cs.primary else cs.surfaceVariant,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).clickable { mode = idx },
                                ) {
                                    Text(lbl, color = if (mode == idx) Color.White else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp))
                                }
                            }
                        }
                        when (mode) {
                            0 -> {
                                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email / Mobile") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                            1 -> {
                                OutlinedTextField(value = mobile, onValueChange = { mobile = it }, label = { Text("Mobile Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                if (otpSent) {
                                    OutlinedTextField(value = otp, onValueChange = { otp = it }, label = { Text("Enter OTP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                }
                            }
                            else -> {
                                OutlinedTextField(value = userid, onValueChange = { userid = it }, label = { Text("User ID (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("JWT Token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        when (mode) {
                            0 -> {
                                addInstitute = null
                                connectAndExtract("Institute connected! Tap Extract on any batch.") { Api.adminInstituteLoginPassword(instName, apiUrl, email, pass) }
                            }
                            1 -> {
                                if (!otpSent) {
                                    run(Api.Job { Api.adminInstituteLoginOtpSend(instName, apiUrl, mobile) }, object : Api.Callback<JsonObject> {
                                        override fun onSuccess(r: JsonObject) { otpSent = true; toast("OTP sent!") }
                                        override fun onError(e: Api.ApiException) { toast(e.message ?: "OTP send failed") }
                                    })
                                } else {
                                    addInstitute = null
                                    connectAndExtract("Institute connected! Tap Extract on any batch.") { Api.adminInstituteLoginOtpVerify(instName, apiUrl, mobile, otp) }
                                }
                            }
                            else -> {
                                addInstitute = null
                                connectAndExtract("Institute connected! Tap Extract on any batch.") { Api.adminInstituteLoginToken(instName, apiUrl, userid, token) }
                            }
                        }
                    }) { Text(if (mode == 1 && !otpSent) "Send OTP" else "Connect") }
                },
                dismissButton = { TextButton(onClick = { addInstitute = null }) { Text("Cancel") } },
            )
        }


        // ================= SELECT BATCHES TO EXTRACT DIALOG =================
        extractPickerSession?.let { (sid, instName, availBatches) ->
            val pickedIds = remember(sid, availBatches) { mutableStateListOf<String>() }
            AlertDialog(
                onDismissRequest = { extractPickerSession = null },
                title = {
                    Column {
                        Text("Select Batches to Extract", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        Text("$instName • ${availBatches.size} batches available", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                },
                text = {
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    pickedIds.clear()
                                    availBatches.forEach { b ->
                                        val c = Models.str(b, "course_id")
                                        if (c.isNotEmpty()) pickedIds.add(c)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(vertical = 6.dp),
                            ) { Text("Select All (${availBatches.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = { pickedIds.clear() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(vertical = 6.dp),
                            ) { Text("Clear", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                        availBatches.forEach { b ->
                            val cid = Models.str(b, "course_id")
                            val bname = Models.str(b, "name").ifEmpty { cid }
                            val sel = pickedIds.contains(cid)
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) cs.primary else cs.surfaceVariant.copy(alpha = 0.7f))
                                    .clickable { if (sel) pickedIds.remove(cid) else pickedIds.add(cid) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    (if (sel) "✓  " else "") + bname,
                                    color = if (sel) Color.White else cs.onSurface,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    color = if (sel) Color.White.copy(alpha = 0.22f) else cs.primary.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        extractPickerSession = null
                                        folderPickerMode = "video"
                                        folderPickerBatch = b
                                    },
                                ) {
                                    Text(
                                        "Folders ›",
                                        color = if (sel) Color.White else cs.primary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { extractPickerSession = null }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = pickedIds.isNotEmpty(),
                        onClick = {
                            val chosen = pickedIds.toList()
                            extractPickerSession = null
                            startExtraction(sid, "", chosen, false)
                        },
                    ) { Text("Extract (${pickedIds.size})") }
                },
            )
        }

        // ================= DELETE LIVE BATCH CONFIRM DIALOG =================
        deleteBatchTarget?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val bname = Models.str(b, "name")
            AlertDialog(
                onDismissRequest = { deleteBatchTarget = null },
                title = { Text("Delete this batch?", fontWeight = FontWeight.ExtraBold) },
                text = { Text("'$bname' will be removed from Admin & Student lists along with its cached video URLs and folders.") },
                dismissButton = { TextButton(onClick = { deleteBatchTarget = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            deleteBatchTarget = null
                            doAction("Batch deleted!", true) { Api.adminInstituteDeleteBatch(sid, cid) }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = Color.White),
                    ) { Text("Delete") }
                },
            )
        }

        // ================= SELECTIVE FOLDER-TREE EXTRACT / PDF-TG SYNC DIALOG =================
        folderPickerBatch?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val bname = Models.str(b, "name").ifEmpty { cid }
            val fw = Models.str(b, "folder_wise_course").ifEmpty { "1" }
            val isPdfMode = folderPickerMode == "pdf"

            var pickerStack by remember(sid, cid) { mutableStateOf(listOf("-1" to bname)) }
            var pickerItems by remember(sid, cid) { mutableStateOf<List<JsonObject>>(emptyList()) }
            var pickerLoading by remember(sid, cid) { mutableStateOf(true) }
            val tickedMap = remember(sid, cid) { mutableStateMapOf<String, String>() }

            val curPid = pickerStack.lastOrNull()?.first ?: "-1"
            val curTitle = pickerStack.lastOrNull()?.second ?: bname

            LaunchedEffect(sid, cid, curPid) {
                pickerLoading = true
                run(Api.Job {
                    val res = Api.adminInstituteFolder(sid, cid, curPid, if (curPid == "-1") fw else "", false)
                    (res.getAsJsonArray("items") ?: JsonArray()).mapNotNull { el ->
                        if (!el.isJsonObject) return@mapNotNull null
                        val o = el.asJsonObject
                        if (Models.str(o, "type").equals("FOLDER", ignoreCase = true)) o else null
                    }
                }, object : Api.Callback<List<JsonObject>> {
                    override fun onSuccess(r: List<JsonObject>) {
                        pickerItems = r
                        pickerLoading = false
                    }
                    override fun onError(e: Api.ApiException) {
                        pickerLoading = false
                        toast(e.message ?: "Could not load folders.")
                    }
                })
            }

            AlertDialog(
                onDismissRequest = { folderPickerBatch = null },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isPdfMode) "Sync PDFs to Telegram" else "Extract Batch Folders",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                        )
                        Text(
                            curTitle,
                            color = cs.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("video" to "Extract Videos", "pdf" to "Sync PDFs to TG").forEach { (mKey, mLbl) ->
                                val activeM = folderPickerMode == mKey
                                Surface(
                                    color = if (activeM) cs.primary else cs.surfaceVariant.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(50)).clickable { folderPickerMode = mKey },
                                ) {
                                    Text(
                                        mLbl,
                                        color = if (activeM) Color.White else cs.onSurface,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                },
                text = {
                    Column(Modifier.heightIn(max = 390.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (isPdfMode) "Tick 1–2 folders to upload PDFs to Telegram & auto-link them to this batch."
                            else "Open folders & tick 1–2 at a time to extract safely without hitting rate limits (merges into this same batch).",
                            fontSize = 11.sp,
                            color = cs.onSurfaceVariant,
                        )
                        if (tickedMap.isNotEmpty()) {
                            Surface(color = cs.primaryContainer.copy(alpha = 0.65f), shape = RoundedCornerShape(12.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "Selected (${tickedMap.size}): ${tickedMap.values.take(2).joinToString(", ")}${if (tickedMap.size > 2) " +${tickedMap.size - 2}" else ""}",
                                        color = cs.onPrimaryContainer,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { tickedMap.clear() },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    ) { Text("Clear", fontSize = 10.5.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                        if (pickerStack.size > 1) {
                            TextButton(
                                onClick = { pickerStack = pickerStack.dropLast(1) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) { Text("← Back to parent folder", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                        if (pickerLoading) {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = cs.primary)
                            }
                        } else if (pickerItems.isEmpty()) {
                            Text(
                                "No subfolders here. Tap '${if (isPdfMode) "All PDFs" else "Whole Batch"}' below or go back to select a parent folder.",
                                fontSize = 12.sp,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 10.dp),
                            )
                        } else {
                            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                pickerItems.forEach { fo ->
                                    val fid = Models.str(fo, "id")
                                    val ftitle = Models.str(fo, "title").ifEmpty { fid }
                                    val sel = tickedMap.containsKey(fid)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (sel) cs.primary.copy(alpha = 0.14f) else cs.surfaceVariant.copy(alpha = 0.55f))
                                            .clickable { if (sel) tickedMap.remove(fid) else tickedMap[fid] = ftitle }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            if (sel) "☑" else "☐",
                                            color = if (sel) cs.primary else cs.onSurfaceVariant,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            ftitle,
                                            color = cs.onSurface,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        TextButton(
                                            onClick = { pickerStack = pickerStack + (fid to ftitle) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        ) { Text("Open ›", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold) }
                                    }
                                }
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        folderPickerBatch = null
                        if (isPdfMode) startPdfSync(sid, cid, null, false)
                        else startExtraction(sid, cid, null, false, null)
                    }) {
                        Text(if (isPdfMode) "All PDFs" else "Whole Batch", fontWeight = FontWeight.Bold)
                    }
                },
                confirmButton = {
                    Button(
                        enabled = tickedMap.isNotEmpty(),
                        onClick = {
                            val chosenFolders = tickedMap.keys.toList()
                            folderPickerBatch = null
                            if (isPdfMode) startPdfSync(sid, cid, chosenFolders, false)
                            else startExtraction(sid, cid, null, false, chosenFolders)
                        },
                    ) {
                        Text(if (isPdfMode) "Sync (${tickedMap.size})" else "Extract (${tickedMap.size})")
                    }
                },
            )
        }

        // ================= CLONE APPX BATCH TO EDITABLE CONTENT MANAGER DIALOG =================
        cloneBatchTarget?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val initName = Models.str(b, "name").ifEmpty { cid }
            var cloneName by remember(b) { mutableStateOf(initName) }
            var targetBatchId by remember(b) { mutableIntStateOf(0) } // 0 = New Editable Course
            var cloning by remember(b) { mutableStateOf(false) }

            AlertDialog(
                onDismissRequest = { if (!cloning) cloneBatchTarget = null },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Clone to Content Manager", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                        Text("Full manual edit: + Add folders, Edit lecture, links, PDFs & demo mode", color = cs.onSurfaceVariant, fontSize = 11.sp)
                    }
                },
                text = {
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = cloneName,
                            onValueChange = { cloneName = it },
                            label = { Text("Course / Folder Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("Destination in Content Manager:", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (targetBatchId == 0) cs.primary else cs.surfaceVariant.copy(alpha = 0.65f))
                                .clickable { targetBatchId = 0 }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(
                                (if (targetBatchId == 0) "✓  " else "") + "+ Create as New Editable Course",
                                color = if (targetBatchId == 0) Color.White else cs.onSurface,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (customBatches.isNotEmpty()) {
                            Text("Or add inside an existing Course:", fontSize = 11.sp, color = cs.onSurfaceVariant)
                            customBatches.forEach { (bid, bnm) ->
                                val sel = targetBatchId == bid
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (sel) cs.primary else cs.surfaceVariant.copy(alpha = 0.6f))
                                        .clickable { targetBatchId = bid }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        (if (sel) "✓  " else "") + bnm,
                                        color = if (sel) Color.White else cs.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (cloning) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.primary)
                                Text("Cloning folders, decrypted videos & PDFs...", fontSize = 12.sp, color = cs.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(enabled = !cloning, onClick = { cloneBatchTarget = null }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = !cloning && cloneName.trim().isNotEmpty(),
                        onClick = {
                            cloning = true
                            run(Api.Job { Api.adminInstituteCloneToCatalog(sid, cid, targetBatchId, cloneName.trim(), "courses") }, object : Api.Callback<JsonObject> {
                                override fun onSuccess(r: JsonObject) {
                                    cloning = false
                                    cloneBatchTarget = null
                                    val lecCnt = Models.num(r, "lectures_created")
                                    val subCnt = Models.num(r, "subjects_created")
                                    toast("Cloned! $subCnt folders, $lecCnt lectures ready in Content Manager.")
                                    startActivity(Intent(this@AdminInstitutesActivity, AdminContentActivity::class.java))
                                }
                                override fun onError(e: Api.ApiException) {
                                    cloning = false
                                    toast(e.message ?: "Clone failed.")
                                }
                            })
                        },
                    ) { Text(if (cloning) "Cloning..." else "Clone Now") }
                },
            )
        }

        // ================= LIVE EXTRACTION PROGRESS DIALOG =================
        if (showExtractDialog && activeExtractJob != null) {
            val job = activeExtractJob!!
            val jid = Models.str(job, "job_id")
            val jStatus = Models.str(job, "status")
            val jPhase = Models.str(job, "phase")
            val jPct = Models.num(job, "percent")
            val jInst = Models.str(job, "institute_name")
            val jBatch = Models.str(job, "current_batch")
            val jFolder = Models.str(job, "current_folder")
            val jItem = Models.str(job, "current_item")
            val bDone = Models.num(job, "batches_done")
            val bTot = Models.num(job, "batches_total")
            val fScanned = Models.num(job, "folders_scanned")
            val vDone = Models.num(job, "videos_done")
            val vSkip = Models.num(job, "videos_skipped_cached")
            val vFail = Models.num(job, "videos_failed")
            val vTot = Models.num(job, "videos_total")
            val pdfCnt = Models.num(job, "pdfs_found")
            val logsArr = job.getAsJsonArray("logs") ?: JsonArray()
            val logLines = logsArr.mapNotNull { if (it.isJsonPrimitive) it.asString else null }

            AlertDialog(
                onDismissRequest = { showExtractDialog = false },
                title = {
                    Column {
                        val isPdfJob = Models.str(job, "job_type") == "pdf_sync"
                        Text(
                            when {
                                isPdfJob && jStatus == "running" -> "Syncing PDFs to TG ($jPct%)"
                                isPdfJob -> "PDF Sync ${jStatus.uppercase()}"
                                jStatus == "running" -> "Batch Extraction ($jPct%)"
                                else -> "Extraction ${jStatus.uppercase()}"
                            },
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                        )
                        Text(jInst, color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(
                            progress = { (jPct.coerceIn(0, 100)) / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                            color = cs.primary,
                        )
                        Text("Phase: ${jPhase.replace('_', ' ')}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant)
                        if (jBatch.isNotEmpty()) Text("Batch: $jBatch", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                        if (jFolder.isNotEmpty()) Text("Folder: $jFolder", fontSize = 11.sp, color = cs.onSurfaceVariant, maxLines = 2)
                        if (jItem.isNotEmpty()) Text("Video: $jItem", fontSize = 11.sp, color = cs.primary, fontWeight = FontWeight.SemiBold, maxLines = 2)

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                        Text("Batches: $bDone / $bTot  •  Folders: $fScanned  •  PDFs: $pdfCnt", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text("Encrypted: $vDone  •  Already in DB: $vSkip  •  Failed: $vFail  (Total: $vTot)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF059669))

                        if (logLines.isNotEmpty()) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                            Surface(color = cs.surfaceVariant.copy(alpha = 0.45f), shape = RoundedCornerShape(12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    logLines.takeLast(10).forEach { ln ->
                                        Text(ln, fontSize = 10.sp, color = cs.onSurface, lineHeight = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val txtReady = Models.bool(job, "txt_ready")
                        val jSid = Models.num(job, "session_id")
                        val jCid = Models.str(job, "course_id")
                        if (jStatus == "done" && txtReady && jSid > 0 && jCid.isNotEmpty() && !jCid.contains(",")) {
                            OutlinedButton(onClick = { downloadBatchTxt(jSid, jCid) }) {
                                Text("Download TXT", fontWeight = FontWeight.Bold)
                            }
                        }
                        Button(onClick = { showExtractDialog = false }) {
                            Text(if (jStatus == "running") "Run in Background" else "Close")
                        }
                    }
                },
                dismissButton = {
                    if (jStatus == "running") {
                        TextButton(onClick = {
                            run(Api.Job { Api.adminInstituteCancelExtract(jid) }, object : Api.Callback<JsonObject> {
                                override fun onSuccess(r: JsonObject) { toast("Stopping extraction...") }
                                override fun onError(e: Api.ApiException) {}
                            })
                        }) { Text("Stop", color = cs.error, fontWeight = FontWeight.Bold) }
                    }
                },
            )
        }
    }

    @Composable
    private fun MiniStat(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
        val shape = RoundedCornerShape(16.dp)
        Column(modifier.clip(shape).cardSurface(shape).padding(10.dp)) {
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(value, color = accent, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

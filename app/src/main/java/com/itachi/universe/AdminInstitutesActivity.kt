package com.itachi.universe

import android.content.Intent
import android.os.Bundle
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
    private var sessions by mutableStateOf<List<JsonObject>>(emptyList())
    private var dirApps by mutableStateOf<List<JsonObject>>(emptyList())
    private var cacheStats by mutableStateOf<JsonObject?>(null)
    private var loading by mutableStateOf(true)
    private var busy by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)
        setContent {
            ItachiTheme(dark) { Root(glassOn) }
        }
    }

    override fun onResume() {
        super.onResume()
        loadAll(false)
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
            val bList = (bObj.getAsJsonArray("batches") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            val sList = (sObj.getAsJsonArray("sessions") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            Triple(bList, sList, cObj)
        }, object : Api.Callback<Triple<List<JsonObject>, List<JsonObject>, JsonObject>> {
            override fun onSuccess(r: Triple<List<JsonObject>, List<JsonObject>, JsonObject>) {
                batches = r.first
                sessions = r.second
                cacheStats = r.third
                loading = false
            }
            override fun onError(e: Api.ApiException) {
                loading = false
                if (e.unauthorized) { toLogin(); return }
                error = e.message ?: "Could not load live institutes."
            }
        })
    }

    private fun searchDirectory(q: String) {
        run(Api.Job {
            val res = Api.adminInstituteDirectory(q)
            (res.getAsJsonArray("apps") ?: JsonArray()).mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
        }, object : Api.Callback<List<JsonObject>> {
            override fun onSuccess(r: List<JsonObject>) { dirApps = r }
            override fun onError(e: Api.ApiException) { /* ignore transient search errors */ }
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

    @Composable
    private fun Root(glassOn: Boolean) {
        val cs = MaterialTheme.colorScheme
        var activeTab by remember { mutableStateOf(0) } // 0=Batches, 1=Institutes, 2=Cache&Sync
        var batchQuery by remember { mutableStateOf("") }
        var dirQuery by remember { mutableStateOf("") }
        var editBatch by remember { mutableStateOf<JsonObject?>(null) }
        var addInstitute by remember { mutableStateOf<Pair<String, String>?>(null) } // (name, apiUrl)

        LaunchedEffect(activeTab, dirQuery) {
            if (activeTab == 1) {
                delay(280)
                searchDirectory(dirQuery)
            }
        }

        val filteredBatches = remember(batches, batchQuery) {
            val q = batchQuery.trim().lowercase()
            if (q.isEmpty()) batches
            else batches.filter {
                Models.str(it, "name").lowercase().contains(q) ||
                    Models.str(it, "original_name").lowercase().contains(q) ||
                    Models.str(it, "institute_name").lowercase().contains(q)
            }
        }

        Box(Modifier.fillMaxSize().background(cs.background)) {
            ScreenScaffold(glassOn, "AppX & Portal", "Live Institutes Manager", { finish() }) { pad ->
                LazyColumn(
                    Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp,
                        top = pad.calculateTopPadding(), bottom = 48.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Tab Switcher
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

                    // Live DB Stats Strip
                    cacheStats?.let { st ->
                        item(key = "stats") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MiniStat("DB URLs", "${Models.num(st, "cached_videos")}", cs.primary, Modifier.weight(1f))
                                MiniStat("Hits Saved", "${Models.num(st, "cache_hits_saved")}", Color(0xFF10B981), Modifier.weight(1f))
                                MiniStat("Folders", "${Models.num(st, "cached_folders")}", Color(0xFF0EA5E9), Modifier.weight(1f))
                                MiniStat("Live", "${Models.num(st, "live_now")}", Color(0xFFF59E0B), Modifier.weight(1f))
                            }
                        }
                    }

                    if (error != null) {
                        item(key = "err") {
                            Text(error!!, color = cs.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (loading && batches.isEmpty() && sessions.isEmpty()) {
                        item(key = "loader") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = cs.primary)
                            }
                        }
                    }

                    // ================= TAB 0: LIVE BATCHES CUSTOM CONTROLS =================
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
                                ) {
                                    Text("Refresh", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        if (filteredBatches.isEmpty() && !loading) {
                            item(key = "no_batches") {
                                Text(
                                    "No live batches found. Open the Institutes tab to add an AppX institute.",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }

                        items(filteredBatches, key = { "b_${Models.num(it, "session_id")}_${Models.str(it, "course_id")}" }) { b ->
                            val sid = Models.num(b, "session_id")
                            val cid = Models.str(b, "course_id")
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

                            Column(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(name, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (origName.isNotEmpty() && origName != name) {
                                            Text("Original: $origName", color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text("$inst • #$sortOrder • $cat", color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    if (hidden) {
                                        Surface(color = Color(0xFFEF4444).copy(alpha = 0.14f), shape = RoundedCornerShape(50)) {
                                            Text("HIDDEN", color = Color(0xFFEF4444), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                    }
                                }

                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (isNew) InfoPill("NEW", strong = true)
                                    if (price > 0) InfoPill("₹$price", strong = true)
                                    InfoPill(if (thumb.isNotEmpty()) "Custom Thumb ✓" else "No Thumb")
                                }

                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { editBatch = b },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(vertical = 8.dp),
                                    ) {
                                        Text("Edit / Thumb / Order", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            doAction(if (hidden) "Batch unhidden!" else "Batch hidden!") {
                                                Api.adminSaveInstituteBatchMeta(
                                                    sid, cid,
                                                    Models.str(b, "custom_name"),
                                                    thumb, cat, !hidden, sortOrder, price, isNew
                                                )
                                            }
                                        },
                                        enabled = !busy,
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    ) {
                                        Text(if (hidden) "Unhide" else "Hide", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    // ================= TAB 1: INSTITUTES & DIRECTORY =================
                    if (activeTab == 1) {
                        item(key = "inst_hdr") {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Connected Sessions (${sessions.size})", color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                TextButton(onClick = { addInstitute = "Custom Institute" to "" }) {
                                    Text("+ Custom URL", fontWeight = FontWeight.Bold)
                                }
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
                                OutlinedButton(
                                    onClick = { doAction(if (active) "Disabled" else "Enabled", true) { Api.adminInstituteToggleSession(sid) } },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(if (active) "ON" else "OFF", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                TextButton(
                                    onClick = { doAction("Session deleted", true) { Api.adminInstituteDeleteSession(sid) } },
                                    enabled = !busy,
                                ) {
                                    Text("Delete", color = cs.error, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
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

                    // ================= TAB 2: SYNC & CACHE =================
                    if (activeTab == 2) {
                        item(key = "sync_tools") {
                            val shape = RoundedCornerShape(20.dp)
                            Column(Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Live Sync & Database Cache", color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                                Text(
                                    "Video URLs & AppX folders are cached in PostgreSQL so students never lose folders on back and AppX traffic stays minimal.",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                                Button(
                                    onClick = { doAction("Live & Today sync started!") { Api.adminInstituteSyncNow() } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("Sync Live Classes & Today's New Now", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { doAction("Folder DB cache refreshed!", true) { Api.adminInstituteClearCache(false, true) } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("Clear Saved Folder Cache (Keep Video URLs)", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { doAction("All video & folder caches cleared!", true) { Api.adminInstituteClearCache(true, true) } },
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("Purge All DB Video + Folder Caches", color = cs.error, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ================= EDIT LIVE BATCH DIALOG =================
        editBatch?.let { b ->
            val sid = Models.num(b, "session_id")
            val cid = Models.str(b, "course_id")
            val origName = Models.str(b, "original_name").ifEmpty { Models.str(b, "name") }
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
                        }) {
                            Text("Reset to Default", color = cs.error, fontSize = 12.sp)
                        }
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val saveName = if (customName.trim() == origName) "" else customName.trim()
                        val ord = sortStr.toIntOrNull() ?: 0
                        val pr = priceStr.toIntOrNull() ?: 0
                        editBatch = null
                        doAction("Batch updated!") {
                            Api.adminSaveInstituteBatchMeta(sid, cid, saveName, thumbUrl, category, hidden, ord, pr, isNew)
                        }
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { editBatch = null }) { Text("Cancel") }
                },
            )
        }

        // ================= ADD GLOBAL INSTITUTE DIALOG =================
        addInstitute?.let { (initName, initUrl) ->
            var instName by remember(initName) { mutableStateOf(initName) }
            var apiUrl by remember(initUrl) { mutableStateOf(initUrl) }
            var mode by remember { mutableStateOf(0) } // 0=Password, 1=OTP, 2=Token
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
                                doAction("Global institute connected!", true) {
                                    Api.adminInstituteLoginPassword(instName, apiUrl, email, pass)
                                }
                            }
                            1 -> {
                                if (!otpSent) {
                                    run(Api.Job { Api.adminInstituteLoginOtpSend(instName, apiUrl, mobile) }, object : Api.Callback<JsonObject> {
                                        override fun onSuccess(r: JsonObject) { otpSent = true; toast("OTP sent!") }
                                        override fun onError(e: Api.ApiException) { toast(e.message ?: "OTP send failed") }
                                    })
                                } else {
                                    addInstitute = null
                                    doAction("Global institute connected!", true) {
                                        Api.adminInstituteLoginOtpVerify(instName, apiUrl, mobile, otp)
                                    }
                                }
                            }
                            else -> {
                                addInstitute = null
                                doAction("Global institute connected!", true) {
                                    Api.adminInstituteLoginToken(instName, apiUrl, userid, token)
                                }
                            }
                        }
                    }) {
                        Text(if (mode == 1 && !otpSent) "Send OTP" else "Connect")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { addInstitute = null }) { Text("Cancel") }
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

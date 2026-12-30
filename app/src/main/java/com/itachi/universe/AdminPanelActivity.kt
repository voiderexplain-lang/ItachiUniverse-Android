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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.*
import kotlinx.coroutines.delay

class AdminPanelActivity : BaseActivity() {
    private var stats by mutableStateOf<Models.AdminStats?>(null)
    private var keys by mutableStateOf<List<Models.AdminKey>>(emptyList())
    private var devices by mutableStateOf<List<JsonObject>>(emptyList())
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var query by mutableStateOf("")
    private var createdKey by mutableStateOf<Models.AdminKey?>(null)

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
        load()
    }

    private fun toLogin() {
        startActivity(Intent(this, AdminLoginActivity::class.java))
        finish()
    }

    private fun load() {
        loading = true
        error = null
        val q = query.trim()
        run(Api.Job<Triple<Models.AdminStats, List<Models.AdminKey>, List<JsonObject>>> {
            val s = Api.adminStats()
            val k = Api.adminKeys(q)
            val dArr = try { Api.adminDevices() } catch (_: Exception) { JsonArray() }
            val dList = dArr.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
            Triple(s, k, dList)
        }, object : Api.Callback<Triple<Models.AdminStats, List<Models.AdminKey>, List<JsonObject>>> {
            override fun onSuccess(r: Triple<Models.AdminStats, List<Models.AdminKey>, List<JsonObject>>) {
                stats = r.first
                keys = r.second
                devices = r.third
                loading = false
            }
            override fun onError(e: Api.ApiException) {
                loading = false
                if (e.unauthorized) { toLogin(); return }
                error = e.message ?: "Could not load admin data."
            }
        })
    }

    private fun change(job: Api.Job<Any?>, done: String) {
        run(job, object : Api.Callback<Any?> {
            override fun onSuccess(r: Any?) { toast(done); load() }
            override fun onError(e: Api.ApiException) {
                if (e.unauthorized) toLogin() else toast(e.message ?: "Action failed.")
            }
        })
    }

    private fun date(iso: String?): String = if (iso != null && iso.length >= 10) iso.substring(0, 10) else (iso ?: "")

    @Composable
    private fun Root(glassOn: Boolean) {
        val cs = MaterialTheme.colorScheme
        var showCreate by remember { mutableStateOf(false) }
        var approveTarget by remember { mutableStateOf<String?>(null) }
        var showNotice by remember { mutableStateOf(false) }
        var confirmClearUrls by remember { mutableStateOf(false) }
        var changeDeviceFor by remember { mutableStateOf<Models.AdminKey?>(null) }
        var deleteKeyFor by remember { mutableStateOf<Models.AdminKey?>(null) }

        var firstSearch by remember { mutableStateOf(true) }
        LaunchedEffect(query) {
            if (firstSearch) { firstSearch = false; return@LaunchedEffect }
            delay(350)
            load()
        }

        Box(Modifier.fillMaxSize().background(cs.background)) {
            ScreenScaffold(glassOn, "Owner", "Admin Panel", { finish() }) { pad ->
                LazyColumn(
                    Modifier.fillMaxSize().imePadding(),
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp,
                        top = pad.calculateTopPadding(), bottom = 48.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 1. Minimalist Key Status Strip (NO Revenue / Orders)
                    item(key = "key_stats") {
                        val s = stats
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatPill("Active Keys", "${s?.active ?: 0}", Color(0xFF10B981), Modifier.weight(1f))
                            StatPill("Total Keys", "${s?.total ?: 0}", cs.primary, Modifier.weight(1f))
                            StatPill("Expired", "${s?.expired ?: 0}", Color(0xFFF59E0B), Modifier.weight(1f))
                        }
                    }

                    // 2. Content & Study Group
                    item(key = "grp_content") {
                        MenuGroup("CONTENT & STUDY") {
                            MenuRow("Content Manager", "Folders, direct files, order & NEW tags", R.drawable.m_folder_outline, Color(0xFFE53955)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminContentActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Live Institutes & AppX", "Thumbnails, rename, hide/unhide, order & sync", R.drawable.m_folder_multiple_outline, Color(0xFFDC2626)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminInstitutesActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Tests & VVI Bank", "Upload direct MCQ tests & VVI sets", R.drawable.m_book_open_variant_outline, Color(0xFF0EA5E9)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminStudyActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Sync Telegram Topics", "Manually pull latest videos on demand", R.drawable.m_download, Color(0xFF10B981)) {
                                toast("Syncing Telegram topics...")
                                run(Api.Job { Api.syncTgTopicsNow() }, object : Api.Callback<JsonObject> {
                                    override fun onSuccess(r: JsonObject) {
                                        toast("Synced: +${Models.num(r, "added")} added, -${Models.num(r, "removed")} removed")
                                    }
                                    override fun onError(e: Api.ApiException) { toast(e.message ?: "Sync failed.") }
                                })
                            }
                        }
                    }

                    // 3. App & Broadcast Group
                    item(key = "grp_app") {
                        MenuGroup("APP & BROADCAST") {
                            MenuRow("App Control Center", "Texts, toggles & live settings", R.drawable.m_cog_outline, Color(0xFF8B5CF6)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminAppControlActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Notice Banner", "Show announcement banner on Home", R.drawable.m_information_outline, Color(0xFFF59E0B)) {
                                showNotice = true
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("About Page", "Edit developer info & links", R.drawable.m_information_outline, Color(0xFF6366F1)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminAboutActivity::class.java))
                            }
                        }
                    }

                    // 4. System Tools Group
                    item(key = "grp_sys") {
                        MenuGroup("SYSTEM TOOLS") {
                            MenuRow("Live Console", "Server logs & commands", R.drawable.m_shield_account_outline, Color(0xFFEC4899)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminConsoleActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Cookies Vault", "Manage encrypted site cookies", R.drawable.m_shield_account_outline, Color(0xFF14B8A6)) {
                                startActivity(Intent(this@AdminPanelActivity, AdminCookiesActivity::class.java))
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(start = 60.dp))
                            MenuRow("Clear Stream Cache", "Reset temporary cached video links", R.drawable.m_cog_outline, Color(0xFFEF4444)) {
                                confirmClearUrls = true
                            }
                        }
                    }

                    // 4. New / Seen Devices (1-Tap Approve with Batch Picker)
                    if (devices.isNotEmpty()) {
                        item(key = "dev_hdr") {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Recent Devices (${devices.size})",
                                    color = cs.onSurface,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = DisplayFont,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        items(devices.take(15), key = { "dev_${Models.str(it, "device_id")}" }) { dev ->
                            val did = Models.str(dev, "device_id")
                            val mdl = Models.str(dev, "model").ifEmpty { "Android Device" }
                            val nm = Models.str(dev, "name")
                            val approved = Models.bool(dev, "approved")
                            val shape = RoundedCornerShape(20.dp)
                            Row(
                                Modifier.fillMaxWidth().clip(shape).cardSurface(shape).padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(did, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                                    Text(
                                        if (nm.isNotEmpty()) "$nm • $mdl" else mdl,
                                        color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Button(
                                    onClick = { approveTarget = did },
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (approved) Color(0xFF10B981) else cs.primary,
                                        contentColor = Color.White,
                                    ),
                                ) {
                                    Text(if (approved) "Approved ✓" else "Approve", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    // 5. Student Keys Section (inline + New Key button — zero overlap!)
                    item(key = "keys_hdr") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "Student Keys (${keys.size})",
                                color = cs.onSurface,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = DisplayFont,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { load() }) { Text("Refresh", fontSize = 13.sp) }
                            Button(
                                onClick = { showCreate = true },
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                            ) {
                                Text("+ New Key", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    item(key = "keys_search") {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search key, note or device...") },
                            singleLine = true,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (loading && keys.isEmpty()) {
                        item(key = "k_load") {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = cs.primary)
                            }
                        }
                    } else if (keys.isEmpty()) {
                        item(key = "k_empty") {
                            Text("No keys found.", color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(8.dp))
                        }
                    } else {
                        items(keys, key = { it.key }) { k ->
                            KeyCard(
                                k = k,
                                onChangeDevice = { changeDeviceFor = k },
                                onDelete = { deleteKeyFor = k },
                            )
                        }
                    }
                }
            }
        }

        if (showCreate || approveTarget != null) {
            val preDev = approveTarget ?: ""
            CreateKeyDialog(
                initialDeviceId = preDev,
                onDismiss = { showCreate = false; approveTarget = null },
                onCreated = { showCreate = false; approveTarget = null; toast("Approved & Premium activated!"); load() },
            )
        }
        if (showNotice) {
            NoticeDialog(onDismiss = { showNotice = false })
        }
        if (confirmClearUrls) {
            AlertDialog(
                onDismissRequest = { confirmClearUrls = false },
                title = { Text("Clear cached links?", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = { Text("Removes temporary cached stream links from the server.") },
                dismissButton = { TextButton(onClick = { confirmClearUrls = false }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            confirmClearUrls = false
                            run(Api.Job { Api.adminClearStreamUrls() }, object : Api.Callback<Int> {
                                override fun onSuccess(n: Int) { toast("Cleared $n cached links.") }
                                override fun onError(e: Api.ApiException) { toast(e.message ?: "Failed.") }
                            })
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Clear") }
                },
            )
        }
        changeDeviceFor?.let { k ->
            var dev by remember(k.key) { mutableStateOf(k.deviceId ?: "") }
            AlertDialog(
                onDismissRequest = { changeDeviceFor = null },
                title = { Text("Change device", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    OutlinedTextField(
                        value = dev, onValueChange = { dev = it },
                        label = { Text("New Device ID") }, singleLine = true,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                },
                dismissButton = { TextButton(onClick = { changeDeviceFor = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            val v = dev.trim()
                            changeDeviceFor = null
                            if (v.isNotEmpty()) change(Api.Job { Api.changeKeyDevice(k.key, v); null }, "Device changed.")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Save") }
                },
            )
        }
        deleteKeyFor?.let { k ->
            AlertDialog(
                onDismissRequest = { deleteKeyFor = null },
                title = { Text("Delete this key?", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = { Text("The student will lose access.") },
                dismissButton = { TextButton(onClick = { deleteKeyFor = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            deleteKeyFor = null
                            change(Api.Job { Api.deleteKey(k.key); null }, "Key deleted.")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Delete") }
                },
            )
        }
    }

    @Composable
    private fun StatPill(label: String, value: String, accent: Color, modifier: Modifier) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(20.dp)
        Column(
            modifier = modifier.clip(shape).cardSurface(shape).padding(vertical = 12.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value, color = accent, fontSize = 20.sp, fontWeight = FontWeight.Black, fontFamily = DisplayFont)
            Text(label, color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }

    @Composable
    private fun MenuGroup(header: String, content: @Composable ColumnScope.() -> Unit) {
        val cs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                header,
                color = cs.onSurfaceVariant,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(start = 6.dp),
            )
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).cardSurface(RoundedCornerShape(22.dp)),
                content = content,
            )
        }
    }

    @Composable
    private fun MenuRow(title: String, sub: String, iconRes: Int, accent: Color, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MIcon(iconRes, accent, 20.dp)
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = cs.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("›", color = cs.onSurfaceVariant, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
    }

    @Composable
    private fun DashCard(title: String, sub: String, iconRes: Int, accent: Color, modifier: Modifier, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(22.dp)
        Column(
            modifier = modifier
                .clip(shape)
                .cardSurface(shape)
                .clickable(onClick = onClick)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MIcon(iconRes, accent, 20.dp)
            }
            Column {
                Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = DisplayFont)
                Text(sub, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
            }
        }
    }

    @Composable
    private fun ActionChip(label: String, danger: Boolean = false, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(20.dp)
        Box(
            Modifier
                .clip(shape)
                .background(if (danger) cs.primaryContainer else cs.surfaceContainerHigh)
                .outlined(shape)
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(
                label,
                color = if (danger) cs.onPrimaryContainer else cs.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    @Composable
    private fun StatTile(label: String, value: Int, modifier: Modifier) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(20.dp)
        Column(
            modifier.cardSurface(shape).padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(value.toString(), color = cs.onSurface, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont)
            Text(label, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
        }
    }

    @Composable
    private fun KeyCard(k: Models.AdminKey, onChangeDevice: () -> Unit, onDelete: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(22.dp)
        var menuOpen by remember { mutableStateOf(false) }
        val revoked = "revoked" == k.status
        val statusColor = when (k.status) {
            "active" -> Color(0xFF34C77B)
            "revoked" -> Color(0xFFFF6B6B)
            else -> Color(0xFFFFB84D)
        }
        Column(Modifier.fillMaxWidth().cardSurface(shape).padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    k.key, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    k.status.uppercase(), color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(statusColor.copy(alpha = 0.18f), RoundedCornerShape(50))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        MIcon(R.drawable.ic_more, cs.onSurface, 22.dp)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("Copy key") }, onClick = { menuOpen = false; copyToClipboard(k.key, "Key copied.") })
                        DropdownMenuItem(text = { Text("Extend 30 days") }, onClick = {
                            menuOpen = false
                            change(Api.Job { Api.extendKey(k.key, 30); null }, "Extended by 30 days.")
                        })
                        DropdownMenuItem(text = { Text("Change device / log out phone") }, onClick = { menuOpen = false; onChangeDevice() })
                        DropdownMenuItem(text = { Text(if (revoked) "Restore" else "Revoke") }, onClick = {
                            menuOpen = false
                            if (revoked) change(Api.Job { Api.restoreKey(k.key); null }, "Key restored.")
                            else change(Api.Job { Api.revokeKey(k.key); null }, "Key revoked.")
                        })
                        DropdownMenuItem(text = { Text("Delete", color = cs.error) }, onClick = { menuOpen = false; onDelete() })
                    }
                }
            }
            val line = if ("active" == k.status) "${k.daysLeft} days left  \u2022  until ${date(k.expiresAt)}" else "Expires ${date(k.expiresAt)}"
            Text(line, color = cs.onSurfaceVariant, fontSize = 12.sp)
            Text("Device ${k.deviceId}", color = cs.onSurfaceVariant, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            if (!k.note.isNullOrEmpty()) {
                Text(k.note, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    @Composable
    private fun NoticeDialog(onDismiss: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        var text by remember { mutableStateOf("") }
        var link by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            run(Api.Job<JsonObject> { Api.announce() }, object : Api.Callback<JsonObject> {
                override fun onSuccess(d: JsonObject) {
                    text = Models.str(d, "text")
                    link = Models.str(d, "link")
                }
                override fun onError(e: Api.ApiException) {}
            })
        }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Home notice", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        label = { Text("Notice (empty hides it)") },
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = link, onValueChange = { link = it },
                        label = { Text("Link (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        val t = text.trim(); val l = link.trim()
                        onDismiss()
                        run(Api.Job<JsonObject> { Api.saveAnnounce(t, l) }, object : Api.Callback<JsonObject> {
                            override fun onSuccess(r: JsonObject) { toast("Saved.") }
                            override fun onError(e: Api.ApiException) { toast(e.message ?: "Failed.") }
                        })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                ) { Text("Save") }
            },
        )
    }

    @Composable
    private fun CreateKeyDialog(initialDeviceId: String = "", onDismiss: () -> Unit, onCreated: (Models.AdminKey) -> Unit) {
        val cs = MaterialTheme.colorScheme
        var device by remember(initialDeviceId) { mutableStateOf(initialDeviceId) }
        var days by remember { mutableStateOf("30") }
        var note by remember { mutableStateOf("") }
        val courseBatches = remember { Catalog.batches.filter { !it.isDirectRoot() } }
        val pickedBatches = remember { mutableStateListOf<Int>() }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("New key", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = device, onValueChange = { device = it.uppercase() },
                        label = { Text("Device ID (from student)") }, placeholder = { Text("A7F3-92KD-41QX") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(7, 30, 90, 180, 365).forEach { d ->
                            val sel = days == d.toString()
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) cs.primary else cs.surfaceContainerHighest)
                                    .clickable { days = d.toString() }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(d.toString(), color = if (sel) cs.onPrimary else cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    OutlinedTextField(
                        value = days, onValueChange = { days = it.filter { c -> c.isDigit() } },
                        label = { Text("Valid for (days)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = note, onValueChange = { note = it },
                        label = { Text("Student name or note (optional)") }, placeholder = { Text("Rahul, batch 1") },
                        singleLine = true, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    )
                    if (courseBatches.isNotEmpty()) {
                        Text("Allow Batches (blank = ALL Courses):", color = cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            courseBatches.forEach { cb ->
                                val sel = pickedBatches.contains(cb.id)
                                Box(
                                    Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (sel) cs.primary else cs.surfaceContainerHighest)
                                        .clickable { if (sel) pickedBatches.remove(cb.id) else pickedBatches.add(cb.id) }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        (if (sel) "✓  " else "") + cb.name + (if (cb.price > 0) " (₹${cb.price})" else ""),
                                        color = if (sel) cs.onPrimary else cs.onSurface,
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
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
            confirmButton = {
                Button(
                    onClick = {
                        val dev = device.trim()
                        val n = days.trim().toIntOrNull() ?: 0
                        if (dev.isEmpty() || n <= 0) { toast("Enter the Device ID and number of days."); return@Button }
                        run(Api.Job<Models.AdminKey> { Api.createKey(dev, n, note.trim()) }, object : Api.Callback<Models.AdminKey> {
                            override fun onSuccess(k: Models.AdminKey) { onCreated(k) }
                            override fun onError(e: Api.ApiException) {
                                if (e.unauthorized) toLogin() else toast(e.message ?: "Failed.")
                            }
                        })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                ) { Text("Generate key") }
            },
        )
    }
}

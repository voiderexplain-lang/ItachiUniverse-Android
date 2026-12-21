package com.itachi.universe

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.google.gson.JsonObject
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.MIcon
import com.itachi.universe.ui.SectionTitle

private data class TextFieldSpec(val key: String, val label: String, val fallback: String)

private val EDITABLE_TEXTS = listOf(
    TextFieldSpec("app_name", "App Header Name", "Itachi Universe"),
    TextFieldSpec("home_greeting", "Home Greeting", "Welcome back"),
    TextFieldSpec("home_search_hint", "Home Search Bar Hint", "Search lectures"),
    TextFieldSpec("home_batches_title", "Home Batches Section Title", "Your batches"),
    TextFieldSpec("home_demo_title", "Demo Card Title", "You are in Demo Mode"),
    TextFieldSpec("home_demo_subtitle", "Demo Card Subtitle", "Only free lectures are unlocked. Tap to enter your premium key."),
    TextFieldSpec("home_demo_login_btn", "Demo Login Button", "Log in with your password"),
    TextFieldSpec("badge_demo", "Demo Badge Text", "DEMO"),
    TextFieldSpec("badge_premium", "Premium Badge Text", "PREMIUM"),
    TextFieldSpec("tab_home", "Bottom Tab: Home", "Home"),
    TextFieldSpec("tab_library", "Bottom Tab: Library", "Library"),
    TextFieldSpec("tab_downloader", "Bottom Tab: Downloader", "Downloader"),
    TextFieldSpec("tab_settings", "Bottom Tab: Settings", "Settings"),
    TextFieldSpec("tab_about", "Bottom Tab: About", "About"),
    TextFieldSpec("tab_admin", "Bottom Tab: Admin", "Admin"),
    TextFieldSpec("library_title", "Library Screen Title", "Library"),
    TextFieldSpec("settings_title", "Settings Screen Title", "Settings"),
    TextFieldSpec("downloader_title", "Downloader Screen Title", "Downloader"),
    TextFieldSpec("downloader_subtitle", "Downloader Subtitle", "Paste any link or import a .txt list to stream, save, or download"),
    TextFieldSpec("downloader_hint", "Downloader URL Input Hint", "Paste video link or share text..."),
    TextFieldSpec("downloader_check_btn", "Downloader Check Button", "Check Link"),
    TextFieldSpec("player1_name", "Player 1 Title", "Player 1 • Standard"),
    TextFieldSpec("player1_sub", "Player 1 Subtitle", "Default built-in player (fast startup)"),
    TextFieldSpec("player2_name", "Player 2 Title", "Player 2 • HD Stream Player"),
    TextFieldSpec("player2_sub", "Player 2 Subtitle", "All qualities (144p–4K), up to 4x speed & auto-refresh"),
    TextFieldSpec("play_btn", "Lecture Play Button", "Play"),
    TextFieldSpec("open_pdf_btn", "Lecture Open PDF Button", "Open PDF"),
    TextFieldSpec("default_video_thumb_url", "Default Video Thumbnail URL (optional)", ""),
)

class AdminAppControlActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        setContent {
            ItachiTheme(dark) { ControlScreen() }
        }
    }

    @Composable
    private fun ControlScreen() {
        val cs = MaterialTheme.colorScheme

        var loading by remember { mutableStateOf(true) }
        var saving by remember { mutableStateOf(false) }
        var statusMsg by remember { mutableStateOf("") }
        var activeTab by remember { mutableIntStateOf(0) } // 0=Security/Player, 1=Downloads, 2=Texts, 3=Maintenance

        // Security & Player
        var blockGlobal by remember { mutableStateOf(false) }
        var blockPlayer by remember { mutableStateOf(true) }
        var showWatermark by remember { mutableStateOf(true) }
        var watermarkText by remember { mutableStateOf("") }
        var enablePlayer2 by remember { mutableStateOf(true) }
        var defaultPlayerMode by remember { mutableStateOf("ask") }
        var forcePlayerMode by remember { mutableStateOf(false) }
        var cfEncryptLectures by remember { mutableStateOf(true) }
        var cfEncryptDownloader by remember { mutableStateOf(true) }

        // Downloads & Features
        var enableDownloader by remember { mutableStateOf(true) }
        var enableLectureDl by remember { mutableStateOf(true) }
        var enableGallery by remember { mutableStateOf(true) }
        var enableTxtImport by remember { mutableStateOf(true) }
        var enableSavedTab by remember { mutableStateOf(true) }
        var enableCopyStream by remember { mutableStateOf(true) }
        var enableDemoMode by remember { mutableStateOf(true) }
        val catDlKeys = remember { listOf("courses" to "Courses", "tests" to "Tests", "syllabus" to "Syllabus", "notice" to "Notice", "study_material" to "Study Material", "pyq" to "PYQ Bank") }
        val dlAppMap = remember { mutableStateMapOf("courses" to true, "tests" to false, "syllabus" to true, "notice" to false, "study_material" to true, "pyq" to true) }
        val dlTgMap = remember { mutableStateMapOf("courses" to false, "tests" to false, "syllabus" to false, "notice" to false, "study_material" to false, "pyq" to false) }

        // Maintenance & Update
        var maintenanceMode by remember { mutableStateOf(false) }
        var maintenanceTitle by remember { mutableStateOf("App Under Maintenance") }
        var maintenanceMessage by remember { mutableStateOf("We are upgrading servers. Please check back shortly.") }
        var minVersionCode by remember { mutableStateOf("0") }
        var updateTitle by remember { mutableStateOf("Update Available") }
        var updateMessage by remember { mutableStateOf("A new version of the app is required to continue.") }
        var updateUrl by remember { mutableStateOf("") }
        var webShellEnabled by remember { mutableStateOf(false) }
        var webLecturePlayerEnabled by remember { mutableStateOf(false) }
        var overrideAllVideoThumbs by remember { mutableStateOf(false) }
        var webShellUrl by remember { mutableStateOf("") }

        // Links
        var adminTgUrl by remember { mutableStateOf(BaseActivity.ADMIN_TELEGRAM_URL) }
        var shopBot by remember { mutableStateOf(BaseActivity.SHOP_BOT) }

        // Texts
        val textMap = remember { mutableStateMapOf<String, String>() }
        var textSearch by remember { mutableStateOf("") }

        fun applyLoaded(d: JsonObject) {
            fun b(k: String, def: Boolean) = if (d.has(k) && !d.get(k).isJsonNull) d.get(k).asBoolean else def
            fun s(k: String, def: String) = if (d.has(k) && !d.get(k).isJsonNull) d.get(k).asString else def
            blockGlobal = b("block_screenshots_global", false)
            blockPlayer = b("block_player_screenshots", true)
            showWatermark = b("show_player_watermark", true)
            watermarkText = s("watermark_text", "")
            enablePlayer2 = b("enable_player2", true)
            defaultPlayerMode = s("default_player_mode", "ask")
            forcePlayerMode = b("force_player_mode", false)
            cfEncryptLectures = b("cf_encrypt_lectures", true)
            cfEncryptDownloader = b("cf_encrypt_downloader", true)

            enableDownloader = b("enable_downloader", true)
            enableLectureDl = b("enable_lecture_downloads", true)
            enableGallery = b("enable_gallery_export", true)
            enableTxtImport = b("enable_txt_import", true)
            enableSavedTab = b("enable_saved_tab", true)
            enableCopyStream = b("enable_copy_stream_url", true)
            enableDemoMode = b("enable_demo_mode", true)
            for ((ck, _) in catDlKeys) {
                val appDef = ck in listOf("courses", "syllabus", "study_material", "pyq")
                dlAppMap[ck] = b("dl_app_$ck", appDef)
                dlTgMap[ck] = b("dl_tg_$ck", !appDef)
            }

            maintenanceMode = b("maintenance_mode", false)
            maintenanceTitle = s("maintenance_title", "App Under Maintenance")
            maintenanceMessage = s("maintenance_message", "We are upgrading servers. Please check back shortly.")
            minVersionCode = (if (d.has("min_version_code") && !d.get("min_version_code").isJsonNull) d.get("min_version_code").asInt else 0).toString()
            updateTitle = s("update_title", "Update Available")
            updateMessage = s("update_message", "A new version of the app is required to continue.")
            updateUrl = s("update_url", "")
            webShellEnabled = b("web_shell_enabled", false)
            webLecturePlayerEnabled = b("web_lecture_player_enabled", false)
            overrideAllVideoThumbs = b("override_all_video_thumbs", false)
            webShellUrl = s("web_shell_url", "")

            adminTgUrl = s("admin_telegram_url", BaseActivity.ADMIN_TELEGRAM_URL)
            shopBot = s("shop_bot", BaseActivity.SHOP_BOT)

            val tObj = if (d.has("texts") && d.get("texts").isJsonObject) d.getAsJsonObject("texts") else JsonObject()
            textMap.clear()
            for (spec in EDITABLE_TEXTS) {
                val v = if (tObj.has(spec.key) && !tObj.get(spec.key).isJsonNull) tObj.get(spec.key).asString else spec.fallback
                textMap[spec.key] = v
            }
        }

        fun loadFromServer() {
            loading = true
            statusMsg = ""
            run(Api.Job<JsonObject> { Api.adminGetAppConfig() }, object : Api.Callback<JsonObject> {
                override fun onSuccess(r: JsonObject) {
                    applyLoaded(r)
                    RemoteConfig.applyJson(this@AdminAppControlActivity, r)
                    loading = false
                }
                override fun onError(e: Api.ApiException) {
                    applyLoaded(RemoteConfig.snapshot())
                    loading = false
                    statusMsg = e.message ?: "Loaded cached config (server unreachable)."
                }
            })
        }

        fun buildPayload(): JsonObject {
            val obj = JsonObject()
            obj.addProperty("block_screenshots_global", blockGlobal)
            obj.addProperty("block_player_screenshots", blockPlayer)
            obj.addProperty("show_player_watermark", showWatermark)
            obj.addProperty("watermark_text", watermarkText.trim())
            obj.addProperty("enable_player2", enablePlayer2)
            obj.addProperty("default_player_mode", defaultPlayerMode)
            obj.addProperty("force_player_mode", forcePlayerMode)
            obj.addProperty("cf_encrypt_lectures", cfEncryptLectures)
            obj.addProperty("cf_encrypt_downloader", cfEncryptDownloader)

            obj.addProperty("enable_downloader", enableDownloader)
            obj.addProperty("enable_lecture_downloads", enableLectureDl)
            obj.addProperty("enable_gallery_export", enableGallery)
            obj.addProperty("enable_txt_import", enableTxtImport)
            obj.addProperty("enable_saved_tab", enableSavedTab)
            obj.addProperty("enable_copy_stream_url", enableCopyStream)
            obj.addProperty("enable_demo_mode", enableDemoMode)
            for ((ck, _) in catDlKeys) {
                obj.addProperty("dl_app_$ck", dlAppMap[ck] ?: true)
                obj.addProperty("dl_tg_$ck", dlTgMap[ck] ?: false)
            }

            obj.addProperty("maintenance_mode", maintenanceMode)
            obj.addProperty("maintenance_title", maintenanceTitle.trim())
            obj.addProperty("maintenance_message", maintenanceMessage.trim())
            obj.addProperty("min_version_code", minVersionCode.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0)
            obj.addProperty("update_title", updateTitle.trim())
            obj.addProperty("update_message", updateMessage.trim())
            obj.addProperty("update_url", updateUrl.trim())
            obj.addProperty("web_shell_enabled", webShellEnabled)
            obj.addProperty("web_lecture_player_enabled", webLecturePlayerEnabled)
            obj.addProperty("override_all_video_thumbs", overrideAllVideoThumbs)
            obj.addProperty("web_shell_url", webShellUrl.trim())

            obj.addProperty("admin_telegram_url", adminTgUrl.trim())
            obj.addProperty("shop_bot", shopBot.trim())

            val tObj = JsonObject()
            for (spec in EDITABLE_TEXTS) {
                tObj.addProperty(spec.key, (textMap[spec.key] ?: spec.fallback).trim())
            }
            obj.add("texts", tObj)
            return obj
        }

        fun publishLive() {
            if (saving) return
            saving = true
            statusMsg = ""
            val payload = buildPayload()
            run(Api.Job<JsonObject> { Api.adminSaveAppConfig(payload) }, object : Api.Callback<JsonObject> {
                override fun onSuccess(r: JsonObject) {
                    applyLoaded(r)
                    RemoteConfig.applyJson(this@AdminAppControlActivity, r)
                    applyScreenshotPolicy()
                    saving = false
                    statusMsg = "Published live! All users will see changes on next open/refresh."
                    toast("Live config published!")
                }
                override fun onError(e: Api.ApiException) {
                    saving = false
                    statusMsg = e.message ?: "Save failed."
                    toast(statusMsg)
                }
            })
        }

        fun resetDefaults() {
            if (saving) return
            saving = true
            run(Api.Job<JsonObject> { Api.adminResetAppConfig() }, object : Api.Callback<JsonObject> {
                override fun onSuccess(r: JsonObject) {
                    applyLoaded(r)
                    RemoteConfig.applyJson(this@AdminAppControlActivity, r)
                    applyScreenshotPolicy()
                    saving = false
                    statusMsg = "Reset to default config."
                    toast("Defaults restored!")
                }
                override fun onError(e: Api.ApiException) {
                    saving = false
                    toast(e.message ?: "Reset failed.")
                }
            })
        }

        LaunchedEffect(Unit) { loadFromServer() }

        val currentVersionCode = remember {
            try {
                val pInfo = packageManager.getPackageInfo(packageName, 0)
                if (android.os.Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode.toInt() else @Suppress("DEPRECATION") pInfo.versionCode
            } catch (_: Exception) { 0 }
        }

        Column(
            Modifier
                .fillMaxSize()
                .background(cs.background)
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .imePadding(),
        ) {
            // Top bar
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { finish() }) {
                    MIcon(R.drawable.m_arrow_left, cs.onSurface, 22.dp)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "Live App Control",
                        color = cs.onSurface,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = DisplayFont,
                    )
                    Text(
                        "Control players, screenshots, downloads & texts without rebuilding APK",
                        color = cs.onSurfaceVariant,
                        fontSize = 11.5.sp,
                    )
                }
                TextButton(onClick = { loadFromServer() }, enabled = !loading && !saving) {
                    Text("Reload", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // Section selector tabs
            val tabs = listOf("Security & Player", "Downloads", "All Texts", "Maintenance")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tabs.forEachIndexed { idx, label ->
                    val sel = activeTab == idx
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (sel) cs.primary else cs.surfaceContainerHigh)
                            .clickable { activeTab = idx }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            label,
                            color = if (sel) cs.onPrimary else cs.onSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            if (statusMsg.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cs.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        statusMsg,
                        color = cs.onPrimaryContainer,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            if (loading) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (activeTab) {
                        0 -> {
                            item { SectionTitle("Screenshot & Screen-Recording Control") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "Block Screenshots (Entire App)",
                                        "Applies FLAG_SECURE on Home, Library, Downloader & all screens",
                                        blockGlobal,
                                    ) { blockGlobal = it }
                                    ToggleRow(
                                        "Block Player & PDF Screenshots",
                                        "Prevents screenshots/recording inside Video Player & PDF Viewer",
                                        blockPlayer,
                                    ) { blockPlayer = it }
                                    ToggleRow(
                                        "Show Player Watermark",
                                        "Displays floating watermark over video player",
                                        showWatermark,
                                    ) { showWatermark = it }
                                    OutlinedTextField(
                                        value = watermarkText,
                                        onValueChange = { watermarkText = it },
                                        label = { Text("Custom Watermark Text (blank = Device ID)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            item { SectionTitle("Cloudflare Link Encryption (AES-256-GCM)") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "Encrypt Lecture Video Links",
                                        "Routes lecture streams through Cloudflare Worker AES-256-GCM tokens (hides raw URLs)",
                                        cfEncryptLectures,
                                    ) { cfEncryptLectures = it }
                                    ToggleRow(
                                        "Encrypt Downloader Links (Play & Download)",
                                        "Wraps Downloader MP4/M4A stream & download links with Cloudflare AES-256-GCM tokens",
                                        cfEncryptDownloader,
                                    ) { cfEncryptDownloader = it }
                                }
                            }

                            item { SectionTitle("Video Player Control") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "Enable Player 2 (HD Stream)",
                                        "Turn OFF to completely hide Player 2 across the app",
                                        enablePlayer2,
                                    ) {
                                        enablePlayer2 = it
                                        if (!it && defaultPlayerMode == "stream") defaultPlayerMode = "default"
                                    }
                                    ToggleRow(
                                        "Force Default Player Globally",
                                        "Overrides users' local Settings player preference",
                                        forcePlayerMode,
                                    ) { forcePlayerMode = it }
                                    Text(
                                        "Default Player Mode",
                                        color = cs.onSurface,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    val modes = listOf(
                                        "ask" to "Ask Every Time",
                                        "default" to "Player 1 Only",
                                        "stream" to "Player 2 Only",
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        modes.forEach { (key, label) ->
                                            val enabled = key != "stream" || enablePlayer2
                                            val sel = defaultPlayerMode == key
                                            Box(
                                                Modifier
                                                    .weight(1f)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(
                                                        when {
                                                            !enabled -> cs.surfaceContainerLow
                                                            sel -> cs.primary
                                                            else -> cs.surfaceContainerHighest
                                                        },
                                                    )
                                                    .clickable(enabled = enabled) { defaultPlayerMode = key }
                                                    .padding(vertical = 10.dp, horizontal = 6.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    label,
                                                    color = if (sel && enabled) cs.onPrimary else cs.onSurface.copy(alpha = if (enabled) 1f else 0.4f),
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item { SectionTitle("Download & Feature Controls") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "Enable Downloader Tab",
                                        "Show or hide the Downloader tab in the bottom bar",
                                        enableDownloader,
                                    ) { enableDownloader = it }
                                    ToggleRow(
                                        "Enable Lecture Offline Downloads",
                                        "Allow users to download course lectures inside the app",
                                        enableLectureDl,
                                    ) { enableLectureDl = it }
                                    ToggleRow(
                                        "Enable Save to Gallery",
                                        "Allow exporting downloaded videos to phone Gallery",
                                        enableGallery,
                                    ) { enableGallery = it }
                                    ToggleRow(
                                        "Enable .txt Batch URL Import",
                                        "Show Import .txt button in Downloader",
                                        enableTxtImport,
                                    ) { enableTxtImport = it }
                                    ToggleRow(
                                        "Enable Saved Stream Playlist",
                                        "Show Saved tab & Save Stream URL button in Downloader",
                                        enableSavedTab,
                                    ) { enableSavedTab = it }
                                    ToggleRow(
                                        "Enable Copy Stream URL",
                                        "Show Stream URL copy button in Downloader",
                                        enableCopyStream,
                                    ) { enableCopyStream = it }
                                    ToggleRow(
                                        "Show Demo Mode Card",
                                        "Display Demo Mode card on Home screen for free users",
                                        enableDemoMode,
                                    ) { enableDemoMode = it }
                                }
                            }
                            item { SectionTitle("Per-Category Download Mode") }
                            item {
                                ControlCard {
                                    catDlKeys.forEach { (ck, cl) ->
                                        Text(cl, color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        ToggleRow(
                                            "$cl: Download in App",
                                            "Allow saving $cl videos directly inside the app",
                                            dlAppMap[ck] ?: true,
                                        ) { dlAppMap[ck] = it }
                                        ToggleRow(
                                            "$cl: Download by Telegram",
                                            "Send $cl files via your Telegram bot",
                                            dlTgMap[ck] ?: false,
                                        ) { dlTgMap[ck] = it }
                                    }
                                }
                            }
                        }

                        2 -> {
                            item { SectionTitle("Links & Support") }
                            item {
                                ControlCard {
                                    OutlinedTextField(
                                        value = adminTgUrl,
                                        onValueChange = { adminTgUrl = it },
                                        label = { Text("Admin Telegram Support URL") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = shopBot,
                                        onValueChange = { shopBot = it },
                                        label = { Text("Shop Bot Username (without @)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            item { SectionTitle("Every UI Text Override") }
                            item {
                                OutlinedTextField(
                                    value = textSearch,
                                    onValueChange = { textSearch = it },
                                    label = { Text("Filter text fields (e.g. Home, Player, Downloader)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            item {
                                val q = textSearch.trim().lowercase()
                                val filtered = EDITABLE_TEXTS.filter {
                                    q.isEmpty() || it.label.lowercase().contains(q) || it.key.lowercase().contains(q) ||
                                        (textMap[it.key] ?: "").lowercase().contains(q)
                                }
                                ControlCard {
                                    filtered.forEach { spec ->
                                        OutlinedTextField(
                                            value = textMap[spec.key] ?: spec.fallback,
                                            onValueChange = { textMap[spec.key] = it },
                                            label = { Text(spec.label) },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (filtered.isEmpty()) {
                                        Text("No matching text keys.", color = cs.onSurfaceVariant, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        else -> {
                            item { SectionTitle("Hybrid Live Web Shell (Zero-APK Updates)") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "WebView Lecture Player (Test)",
                                        "Opens HLS / stream lectures in a WebView player with browser controls & playlist below (Downloader stays native)",
                                        webLecturePlayerEnabled,
                                    ) { webLecturePlayerEnabled = it }
                                    ToggleRow(
                                        "Override ALL Video Thumbnails",
                                        "Force Default Video Thumbnail URL on every video (replaces YouTube & custom thumbnails)",
                                        overrideAllVideoThumbs,
                                    ) { overrideAllVideoThumbs = it }
                                    ToggleRow(
                                        "Enable Hybrid Live Web Shell",
                                        "Loads your Cloudflare Pages web UI inside the app while keeping native ExoPlayer & Private Downloads",
                                        webShellEnabled,
                                    ) { webShellEnabled = it }
                                    OutlinedTextField(
                                        value = webShellUrl,
                                        onValueChange = { webShellUrl = it },
                                        label = { Text("Web App URL (e.g. https://your-site.pages.dev)") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            item { SectionTitle("Maintenance Lock") }
                            item {
                                ControlCard {
                                    ToggleRow(
                                        "Maintenance Mode",
                                        "Blocks non-admin users with maintenance screen (Admins stay unlocked)",
                                        maintenanceMode,
                                    ) { maintenanceMode = it }
                                    OutlinedTextField(
                                        value = maintenanceTitle,
                                        onValueChange = { maintenanceTitle = it },
                                        label = { Text("Maintenance Title") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = maintenanceMessage,
                                        onValueChange = { maintenanceMessage = it },
                                        label = { Text("Maintenance Message") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }

                            item { SectionTitle("Force App Update") }
                            item {
                                ControlCard {
                                    Text(
                                        "Installed app versionCode: $currentVersionCode (set higher to force update, or 0 to disable)",
                                        color = cs.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                    OutlinedTextField(
                                        value = minVersionCode,
                                        onValueChange = { minVersionCode = it.filter { ch -> ch.isDigit() } },
                                        label = { Text("Minimum Required Version Code") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = updateTitle,
                                        onValueChange = { updateTitle = it },
                                        label = { Text("Update Dialog Title") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = updateMessage,
                                        onValueChange = { updateMessage = it },
                                        label = { Text("Update Dialog Message") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    OutlinedTextField(
                                        value = updateUrl,
                                        onValueChange = { updateUrl = it },
                                        label = { Text("Update APK / Telegram Link") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }

            // Bottom pinned Publish bar
            Surface(
                color = cs.surfaceContainerHigh,
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { resetDefaults() },
                        enabled = !loading && !saving,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text("Reset", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { publishLive() },
                        enabled = !loading && !saving,
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                        modifier = Modifier.weight(1f),
                    ) {
                        if (saving) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = cs.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Text("Save & Publish Live", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ControlCard(content: @Composable () -> Unit) {
        val cs = MaterialTheme.colorScheme
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = cs.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content()
            }
        }
    }

    @Composable
    private fun ToggleRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
    ) {
        val cs = MaterialTheme.colorScheme
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = cs.onSurfaceVariant, fontSize = 11.5.sp)
            }
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    }
}

package com.itachi.universe

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.google.gson.JsonObject
import com.itachi.universe.ui.AccentPresets
import com.itachi.universe.ui.accentForKey
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.FolderCard
import com.itachi.universe.ui.GlassNavBar
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.MIcon
import com.itachi.universe.ui.NavItem
import com.itachi.universe.ui.SectionTitle
import com.itachi.universe.ui.SettingsGroup
import com.itachi.universe.ui.SettingsRow
import com.itachi.universe.ui.backdropSource
import com.itachi.universe.ui.outlined
import com.itachi.universe.ui.rememberBackdrop
import kotlinx.coroutines.launch

/** Home screen in Jetpack Compose: Material 3 (solid red and black) with a floating glass bar. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
class HomeActivity : BaseActivity() {
    private var version by mutableIntStateOf(0)
    private var announce by mutableStateOf<Pair<String, String>?>(null)
    private var glassOn by mutableStateOf(true)
    private var aboutDoc by mutableStateOf<JsonObject?>(null)
    private var aboutError by mutableStateOf<String?>(null)
    private var selectedCategory by mutableStateOf<String?>(null)

    private fun refresh() { if (alive()) version++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        glassOn = LiquidFx.enabled(this)
        val admin = Api.hasAdminSession()
        RemoteConfig.refreshAsync(this, false) { applyScreenshotPolicy() }
        Catalog.load { refresh() }
        Thread { Api.registerDevice(applicationContext) }.start()
        loadAnnouncement()
        loadAbout()
        Updater.check(this, false)
        setContent { ItachiTheme(dark) { Root(dark, admin) } }
    }

    override fun onResume() {
        super.onResume()
        RemoteConfig.refreshAsync(this, false) { applyScreenshotPolicy() }
        if (Catalog.dirty) {
            Catalog.dirty = false
            Catalog.load { refresh() }
        } else {
            refresh()
        }
    }

    private fun loadAnnouncement() {
        run(Api.Job<JsonObject> { Api.announce() }, object : Api.Callback<JsonObject> {
            override fun onSuccess(d: JsonObject) {
                val text = Models.str(d, "text")
                val link = Models.str(d, "link")
                val prefs = getSharedPreferences("ui", MODE_PRIVATE)
                announce = if (text.isEmpty() || text.hashCode().toString() == prefs.getString("ann_dismissed", "")) null
                else Pair(text, link)
            }
            override fun onError(e: Api.ApiException) {}
        })
    }

    private fun loadAbout() {
        aboutError = null
        run(Api.Job<JsonObject> { Api.about() }, object : Api.Callback<JsonObject> {
            override fun onSuccess(d: JsonObject) { aboutDoc = d }
            override fun onError(e: Api.ApiException) { aboutError = e.message }
        })
    }

    private fun confirmLogout() {
        GlassDialog.Builder(this)
            .setTitle("Log out?")
            .setMessage("This removes premium from this phone. Your key stays valid, so you can enter it again on this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Log out") { _, _ ->
                Api.clearPremium()
                Access.premium = false
                val i = Intent(this, WelcomeActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                startActivity(i)
                finish()
            }.show()
    }

    private fun confirmAdminLogout() {
        GlassDialog.Builder(this)
            .setTitle("Log out of admin?")
            .setMessage("The Admin tab disappears until you enter the admin code again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Log out") { _, _ ->
                Api.adminLogout()
                val i = Intent(this, HomeActivity::class.java)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                startActivity(i)
            }.show()
    }

    private fun openBatch(index: Int) {
        val i = Intent(this, SubjectsActivity::class.java)
        i.putExtra("b", index)
        startActivity(i)
    }

    // ---------------------------------------------------------------- screen

    @Composable
    private fun Root(dark: Boolean, admin: Boolean) {
        val rcRev = RemoteConfig.revision
        val cs = MaterialTheme.colorScheme
        val installedCode = remember {
            try {
                val pInfo = packageManager.getPackageInfo(packageName, 0)
                if (android.os.Build.VERSION.SDK_INT >= 28) pInfo.longVersionCode.toInt() else @Suppress("DEPRECATION") pInfo.versionCode
            } catch (_: Exception) { 0 }
        }
        if (!admin && RemoteConfig.maintenanceMode()) {
            Box(Modifier.fillMaxSize().background(cs.background).padding(28.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(RemoteConfig.maintenanceTitle(), color = cs.onSurface, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, textAlign = TextAlign.Center)
                    Text(RemoteConfig.maintenanceMessage(), color = cs.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center)
                    Button(
                        onClick = { RemoteConfig.refreshAsync(this@HomeActivity, true) { applyScreenshotPolicy() } },
                        shape = RoundedCornerShape(16.dp),
                    ) { Text("Check Again") }
                }
            }
            return
        }
        val minVer = RemoteConfig.minVersionCode()
        if (!admin && minVer > 0 && installedCode > 0 && installedCode < minVer) {
            val updUrl = RemoteConfig.updateUrl()
            Box(Modifier.fillMaxSize().background(cs.background).padding(28.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(RemoteConfig.updateTitle(), color = cs.onSurface, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, textAlign = TextAlign.Center)
                    Text(RemoteConfig.updateMessage(), color = cs.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center)
                    if (updUrl.isNotEmpty()) {
                        Button(
                            onClick = {
                                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(updUrl))) } catch (_: Exception) { toast("Could not open update link.") }
                            },
                            shape = RoundedCornerShape(16.dp),
                        ) { Text("Update Now") }
                    }
                }
            }
            return
        }

        val showDownloader = admin && RemoteConfig.enableDownloader()
        val tabIds = remember(admin, showDownloader, rcRev) {
            buildList {
                add("home")
                add("library")
                if (showDownloader) add("downloader")
                add("settings")
                add("about")
                if (admin) add("admin")
            }
        }
        val backdrop = rememberBackdrop()
        val pager = rememberPagerState(pageCount = { tabIds.size })
        val scope = rememberCoroutineScope()
        val items = remember(tabIds, rcRev) {
            tabIds.map { id ->
                when (id) {
                    "home" -> NavItem(R.drawable.m_home, R.drawable.m_home_outline, RemoteConfig.text("tab_home", "Home"))
                    "library" -> NavItem(R.drawable.m_book_open_variant, R.drawable.m_book_open_variant_outline, RemoteConfig.text("tab_library", "Library"))
                    "downloader" -> NavItem(R.drawable.m_download, R.drawable.m_download, RemoteConfig.text("tab_downloader", "Downloader"))
                    "settings" -> NavItem(R.drawable.m_cog, R.drawable.m_cog_outline, RemoteConfig.text("tab_settings", "Settings"))
                    "about" -> NavItem(R.drawable.m_information_outline, R.drawable.m_information_outline, RemoteConfig.text("tab_about", "About"))
                    else -> NavItem(R.drawable.m_shield_account_outline, R.drawable.m_shield_account_outline, RemoteConfig.text("tab_admin", "Admin"))
                }
            }
        }
        Box(Modifier.fillMaxSize().background(cs.background)) {
            // everything that scrolls is the source of the glass
            Box(Modifier.fillMaxSize().backdropSource(backdrop).background(cs.background)) {
                HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                    when (tabIds.getOrNull(page)) {
                        "home" -> HomePage()
                        "library" -> LibraryPage()
                        "downloader" -> Page { DownloaderPage(this@HomeActivity) }
                        "settings" -> SettingsPage()
                        "about" -> AboutPage()
                        else -> AdminPage()
                    }
                }
            }
            GlassNavBar(
                items, pager.currentPage.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
                { i -> scope.launch { pager.animateScrollToPage(i) } },
                backdrop, glassOn,
                Modifier.align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
            )
        }
    }

    @Composable
    private fun pagePadding() = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 130.dp)

    @Composable
    private fun Page(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) { content() }
    }

    @Composable
    private fun Refreshable(content: @Composable () -> Unit) {
        val refreshing = Catalog.loading && Catalog.batches.isNotEmpty()
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { Catalog.load { refresh() } }, modifier = Modifier.fillMaxSize()) {
            content()
        }
    }

    private fun androidx.compose.foundation.lazy.LazyListScope.batches() {
        val v = version   // recompose when the catalog changes
        if (Catalog.loading && Catalog.batches.isEmpty()) {
            item(key = "load$v") {
                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        } else if (Catalog.error != null && Catalog.batches.isEmpty()) {
            item(key = "err$v") {
                Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(Catalog.error ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                        TextButton({ Catalog.load { refresh() } }) { Text("Try again") }
                    }
                }
            }
        } else {
            val libItems = Catalog.batches.mapIndexedNotNull { index, b ->
                if (!b.isDirectRoot() && (b.category.equals("courses", ignoreCase = true) || b.visibility.equals("admin", ignoreCase = true))) {
                    index to b
                } else null
            }
            if (libItems.isEmpty()) {
                item(key = "none$v") { Text("Nothing here yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                libItems.forEach { (index, b) ->
                    item(key = "b${b.id}") {
                        val libPills = buildList {
                            if (b.isNew) add("NEW")
                            if (b.price > 0) add("₹${b.price}")
                            if ("admin".equals(b.visibility, true)) add("PRIVATE")
                            add("${b.subjects.size} folders")
                            add("${b.lectures()} videos")
                        }
                        FolderCard(
                            title = b.name,
                            pills = libPills,
                            kind = "batch", id = b.id, thumbV = b.thumbV,
                            tint = Color(b.tint or 0xFF000000.toInt()),
                            icon = if (index % 2 == 0) R.drawable.m_book_open_variant_outline else R.drawable.m_folder_outline,
                            onClick = { openBatch(index) },
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun HomePage() {
        val cs = MaterialTheme.colorScheme
        Page {
            Refreshable {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val _rcH = RemoteConfig.revision
                                val uName = remember {
                                    val p = getSharedPreferences("itachi", MODE_PRIVATE)
                                    val n = p.getString("user_name", null)?.trim()
                                        ?: p.getString("name", null)?.trim()
                                        ?: ""
                                    if (n.isNotEmpty()) n else if (Api.hasAdminSession()) "Admin" else "Student"
                                }
                                Text("Hello, $uName", color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(RemoteConfig.text("app_name", "Itachi Universe"), color = cs.onSurface, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, letterSpacing = (-0.8).sp)
                            }
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color(0xFFE53935))
                                    .clickable { startActivity(Intent(this@HomeActivity, CategoryActivity::class.java).putExtra("cat", "live")) }
                                    .padding(horizontal = 13.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
                                Text("LIVE", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
                            }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = 16.dp)
                                .background(cs.surfaceContainerHigh, RoundedCornerShape(28.dp))
                                .outlined(RoundedCornerShape(28.dp))
                                .clickable { startActivity(Intent(this@HomeActivity, SearchActivity::class.java)) }
                                .padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MIcon(R.drawable.m_magnify, cs.onSurfaceVariant, 22.dp)
                            Text(run { val h = RemoteConfig.text("home_search_hint", "Search"); if (h.equals("Search lectures", ignoreCase = true)) "Search" else h }, color = cs.onSurfaceVariant, fontSize = 15.sp)
                        }
                    }
                    announce?.let { (text, link) ->
                        item(key = "ann") {
                            Column(
                                Modifier.fillMaxWidth().padding(bottom = 16.dp)
                                    .background(cs.primaryContainer, RoundedCornerShape(28.dp)).outlined(RoundedCornerShape(28.dp)).padding(16.dp),
                            ) {
                                Text(text, color = cs.onPrimaryContainer, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Row {
                                    if (link.isNotEmpty()) TextButton({
                                        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } catch (e: Exception) { toast("Could not open this link.") }
                                    }) { Text("Open") }
                                    TextButton({
                                        getSharedPreferences("ui", MODE_PRIVATE).edit().putString("ann_dismissed", text.hashCode().toString()).apply()
                                        announce = null
                                    }) { Text("Dismiss") }
                                }
                            }
                        }
                    }
                    if (Access.isDemo() && RemoteConfig.enableDemoMode()) {
                        item(key = "demo") {
                            Column(
                                Modifier.fillMaxWidth().padding(bottom = 16.dp)
                                    .background(cs.surfaceContainerHigh, RoundedCornerShape(28.dp))
                                    .outlined(RoundedCornerShape(28.dp))
                                    .clickable { startActivity(Intent(this@HomeActivity, KeyActivity::class.java)) }.padding(16.dp),
                            ) {
                                Text(RemoteConfig.text("home_demo_title", "You are in Demo Mode"), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(RemoteConfig.text("home_demo_subtitle", "Only free items are unlocked. Tap to enter your premium key."), color = cs.onSurfaceVariant, fontSize = 13.sp)
                                TextButton({ startActivity(Intent(this@HomeActivity, LoginActivity::class.java)) }) { Text(RemoteConfig.text("home_demo_login_btn", "Log in with your password")) }
                            }
                        }
                    }
                    if (selectedCategory == null) {
                        item(key = "sec_explore") {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 12.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Explore",
                                    color = cs.onSurface,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = DisplayFont,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "See All",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable { startActivity(Intent(this@HomeActivity, CategoryActivity::class.java).putExtra("cat", "all")) },
                                )
                            }
                        }
                        item(key = "hub_grid") {
                            val hubItems = listOf(
                                Triple("courses", "Paid Courses", "Batches"),
                                Triple("live", "Live", "Live Classes"),
                                Triple("tests", "Tests", "MCQ & Quiz"),
                                Triple("syllabus", "Syllabus", "Branch & Sem"),
                                Triple("notice", "Notice", "Updates"),
                                Triple("study_material", "Study Material", "Notes & PDFs"),
                                Triple("pyq", "PYQ Bank", "Past Papers"),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                hubItems.chunked(2).forEach { rowItems ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        rowItems.forEach { (key, title, badge) ->
                                            val count = remember(version, Catalog.batches.size) {
                                                val fCnt = Catalog.batches.count { !it.isDirectRoot() && it.category.equals(key, ignoreCase = true) }
                                                val dCnt = Catalog.batches.filter { it.isDirectRoot() && it.category.equals(key, ignoreCase = true) }.sumOf { it.direct.lectures.size }
                                                fCnt + dCnt
                                            }
                                            GlassHubCard(
                                                key = key,
                                                title = title,
                                                subtitle = if (count > 0 && key != "more") "$badge • $count" else badge,
                                                modifier = Modifier.weight(1f),
                                                onClick = { startActivity(Intent(this@HomeActivity, CategoryActivity::class.java).putExtra("cat", key)) },
                                            )
                                        }
                                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        val activeCat = selectedCategory ?: "all"
                        val catTitle = when (activeCat) {
                            "courses" -> "Courses"
                            "anime" -> "Anime"
                            "movies" -> "Movies"
                            "drama" -> "Drama"
                            "ebooks" -> "eBooks"
                            "more" -> "More"
                            else -> "All Collections"
                        }
                        item(key = "cat_hdr") {
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 12.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier.size(36.dp)
                                        .clip(CircleShape)
                                        .background(cs.surfaceContainerHigh)
                                        .outlined(CircleShape)
                                        .clickable { selectedCategory = null },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MIcon(R.drawable.m_arrow_left, cs.onSurface, 18.dp)
                                }
                                Text(
                                    catTitle,
                                    color = cs.onSurface,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = DisplayFont,
                                )
                            }
                        }
                        val filtered = Catalog.batches.mapIndexedNotNull { idx, b ->
                            if (activeCat == "all" || b.category.equals(activeCat, ignoreCase = true)) idx to b else null
                        }
                        if (Catalog.loading && Catalog.batches.isEmpty()) {
                            item(key = "cat_load") {
                                Box(Modifier.fillMaxWidth().padding(top = 36.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            }
                        } else if (filtered.isEmpty()) {
                            item(key = "cat_empty") {
                                Column(
                                    Modifier.fillMaxWidth().padding(top = 28.dp)
                                        .background(cs.surfaceContainerHigh.copy(alpha = 0.72f), RoundedCornerShape(24.dp))
                                        .outlined(RoundedCornerShape(24.dp))
                                        .padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        if (activeCat == "more") "Coming Soon" else "No $catTitle yet",
                                        color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp, fontFamily = DisplayFont,
                                    )
                                    Text(
                                        "New content added in Admin Panel under $catTitle will appear here.",
                                        color = cs.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        } else {
                            val isVisualPoster = activeCat in listOf("anime", "movies", "drama")
                            if (isVisualPoster) {
                                filtered.chunked(2).forEach { pair ->
                                    item(key = "p_${pair.first().second.id}") {
                                        Row(
                                            Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            pair.forEach { (idx, b) ->
                                                PosterBatchCard(
                                                    batch = b,
                                                    onClick = { openBatch(idx) },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else {
                                filtered.forEach { (idx, b) ->
                                    item(key = "cb_${b.id}") {
                                        FolderCard(
                                            title = b.name,
                                            pills = listOf("${b.subjects.size} folders", "${b.lectures()} videos"),
                                            kind = "batch", id = b.id, thumbV = b.thumbV,
                                            tint = Color(b.tint or 0xFF000000.toInt()),
                                            icon = if (activeCat == "ebooks") R.drawable.m_book_open_variant_outline else R.drawable.m_folder_outline,
                                            onClick = { openBatch(idx) },
                                            modifier = Modifier.padding(bottom = 12.dp),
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

    @Composable
    private fun GlassHubCard(
        key: String,
        title: String,
        subtitle: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val cs = MaterialTheme.colorScheme
        val isDark = UI.dark(this@HomeActivity)
        val isMore = false
        val accentGrad = when (key) {
            "courses" -> listOf(Color(0xFFE53955), Color(0xFFA81D3A))
            "live" -> listOf(Color(0xFFFF1744), Color(0xFFD50000))
            "tests" -> listOf(Color(0xFF0EA5E9), Color(0xFF2563EB))
            "syllabus" -> listOf(Color(0xFF10B981), Color(0xFF047857))
            "notice" -> listOf(Color(0xFFF59E0B), Color(0xFFD97706))
            "study_material" -> listOf(Color(0xFF8B5CF6), Color(0xFF6D28D9))
            else -> listOf(Color(0xFFEC4899), Color(0xFFBE185D))
        }
        val glowColor = accentGrad.first().copy(alpha = if (isDark) 0.16f else 0.10f)
        val glassBg = if (isDark) {
            listOf(Color(0xFF23222A).copy(alpha = 0.86f), Color(0xFF19181F).copy(alpha = 0.90f))
        } else {
            listOf(Color.White.copy(alpha = 0.88f), Color(0xFFFDF7F8).copy(alpha = 0.72f))
        }
        val rimBrush = Brush.linearGradient(
            if (isDark) listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.06f))
            else listOf(Color.White.copy(alpha = 0.96f), accentGrad.first().copy(alpha = 0.16f))
        )
        val iconRes = when (key) {
            "courses" -> R.drawable.m_play
            "live" -> R.drawable.m_play
            "tests" -> R.drawable.m_shield_account_outline
            "syllabus" -> R.drawable.m_book_open_variant_outline
            "notice" -> R.drawable.m_information_outline
            "study_material" -> R.drawable.m_folder_outline
            else -> R.drawable.m_book_open_variant
        }
        val shape = RoundedCornerShape(26.dp)
        Box(
            modifier = modifier
                .aspectRatio(0.96f)
                .clip(shape)
                .background(Brush.linearGradient(glassBg))
                .border(width = 1.2.dp, brush = rimBrush, shape = shape)
                .clickable(onClick = onClick),
        ) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(colors = listOf(glowColor, Color.Transparent), radius = 320f)
                )
            )
            Box(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().height(42.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = if (isDark) 0.10f else 0.55f), Color.Transparent)
                        )
                    )
            )
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isMore) Brush.linearGradient(listOf(cs.surfaceContainerHighest, cs.surfaceContainer))
                            else Brush.linearGradient(accentGrad)
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.48f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isMore) {
                        Text("+", color = cs.onSurfaceVariant, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                    } else {
                        MIcon(iconRes, Color.White, 25.dp)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        title,
                        color = cs.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = DisplayFont,
                    )
                    Text(
                        subtitle,
                        color = cs.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(
                                if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.05f),
                                RoundedCornerShape(50),
                            )
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun PosterBatchCard(
        batch: Models.Batch,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val ctx = LocalContext.current
        var bmp by remember(batch.id, batch.thumbV) { mutableStateOf<Bitmap?>(null) }
        LaunchedEffect(batch.id, batch.thumbV) {
            if (batch.thumbV.isNotEmpty()) {
                Thumbs.loadFolderBitmap(ctx, "batch", batch.id, batch.thumbV) { bmp = it }
            }
        }
        val shape = RoundedCornerShape(22.dp)
        Box(
            modifier = modifier
                .aspectRatio(0.76f)
                .clip(shape)
                .background(Color(batch.tint or 0xFF000000.toInt()))
                .border(1.dp, Color.White.copy(alpha = 0.24f), shape)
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
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))
                )
            )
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
                )
                Text(
                    "${batch.lectures()} videos",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 11.sp,
                )
            }
        }
    }

    @Composable
    private fun LibraryPage() {
        val cs = MaterialTheme.colorScheme
        Page {
            Refreshable {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
                    item { val _rcL = RemoteConfig.revision; Text(RemoteConfig.text("library_title", "Library"), color = cs.onSurface, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, letterSpacing = (-0.8).sp, modifier = Modifier.padding(bottom = 16.dp)) }
                    batches()
                }
            }
        }
    }

    private fun cacheSizeText(): String {
        fun dirSize(f: java.io.File?): Long {
            if (f == null || !f.exists()) return 0L
            if (f.isFile) return f.length()
            var total = 0L
            f.listFiles()?.forEach { total += dirSize(it) }
            return total
        }
        val bytes = dirSize(cacheDir)
        return when {
            bytes < 1024L -> "${bytes} B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f))
        }
    }

    private fun clearAppCache() {
        fun wipe(f: java.io.File?) {
            if (f == null || !f.exists()) return
            if (f.isDirectory) f.listFiles()?.forEach { wipe(it) }
            f.delete()
        }
        cacheDir?.listFiles()?.forEach { wipe(it) }
    }

    @Composable
    private fun SettingsPage() {
        val cs = MaterialTheme.colorScheme
        var dark by remember { mutableStateOf(UI.dark(this@HomeActivity)) }
        var fx by remember { mutableStateOf(LiquidFx.enabled(this@HomeActivity)) }
        var accentKey by remember { mutableStateOf(UI.themeAccent(this@HomeActivity)) }
        var scaleVal by remember { mutableStateOf(UI.screenScale(this@HomeActivity)) }
        var playerPref by remember { mutableStateOf(UI.defaultPlayerMode(this@HomeActivity)) }
        var autoNext by remember {
            mutableStateOf(getSharedPreferences("player", MODE_PRIVATE).getBoolean("autonext", true))
        }
        var cacheLabel by remember { mutableStateOf(cacheSizeText()) }

        val scaleOptions = listOf(
            "Compact (85%)" to 0.85f,
            "Small (92%)" to 0.92f,
            "Default (100%)" to 1.00f,
            "Large (110%)" to 1.10f,
            "Extra Large (120%)" to 1.20f,
        )
        val scaleName = scaleOptions.minByOrNull { kotlin.math.abs(it.second - scaleVal) }?.first ?: "Default (100%)"
        val allowP2 = RemoteConfig.enablePlayer2()
        val p1Label = RemoteConfig.text("player1_name", "Player 1 • Standard")
        val p2Label = RemoteConfig.text("player2_name", "Default HD Video Player")
        val playerName = when {
            !allowP2 -> "$p1Label (Managed by Admin)"
            playerPref == "default" -> p1Label
            playerPref == "stream" -> p2Label
            else -> "Ask every time"
        }

        Page {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
                item { val _rcS = RemoteConfig.revision; Text(RemoteConfig.text("settings_title", "Settings"), color = cs.onSurface, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, letterSpacing = (-0.8).sp) }

                item { SectionTitle("Appearance & Display") }
                item {
                    SettingsGroup {
                        SettingsRow(R.drawable.m_weather_night, "Dark mode", if (dark) "On" else "Off", null, trailing = {
                            Switch(dark, { dark = it; if (it != UI.dark(this@HomeActivity)) UI.toggleTheme(this@HomeActivity) })
                        })
                        SettingsRow(R.drawable.m_palette_outline, "Color theme", accentForKey(accentKey).name, {
                            val names = AccentPresets.map { it.name }.toTypedArray()
                            val subs = AccentPresets.map { "Material 3 solid ${it.name.lowercase()} theme" }.toTypedArray()
                            val curIdx = AccentPresets.indexOfFirst { it.key == accentKey }.coerceAtLeast(0)
                            GlassDialog.menu(this@HomeActivity, "Color Theme", names, subs, curIdx) { idx ->
                                val picked = AccentPresets[idx].key
                                UI.setThemeAccent(this@HomeActivity, picked)
                                accentKey = picked
                                recreate()
                            }
                        })
                        SettingsRow(R.drawable.ic_fit, "App screen size", scaleName, {
                            val names = scaleOptions.map { it.first }.toTypedArray()
                            val subs = arrayOf("Fit more content on screen", "Slightly smaller UI", "Recommended standard size", "Bigger text & buttons", "Maximum readability")
                            val curIdx = scaleOptions.indexOfFirst { kotlin.math.abs(it.second - scaleVal) < 0.03f }.coerceAtLeast(2)
                            GlassDialog.menu(this@HomeActivity, "App Screen Size", names, subs, curIdx) { idx ->
                                val picked = scaleOptions[idx].second
                                UI.setScreenScale(this@HomeActivity, picked)
                                scaleVal = picked
                                recreate()
                            }
                        })
                        if (LiquidFx.supported()) SettingsRow(R.drawable.m_water_outline, "Liquid & blur effects", "Real glass that blurs what is behind it", null, trailing = {
                            Switch(fx, { fx = it; LiquidFx.set(this@HomeActivity, it); glassOn = it })
                        })
                    }
                }

                item { SectionTitle("Playback & Storage") }
                item {
                    SettingsGroup {
                        if (allowP2 && !RemoteConfig.forcePlayerMode()) {
                            SettingsRow(R.drawable.m_play, "Default video player", playerName, {
                                val names = arrayOf("Ask every time", p1Label, p2Label)
                                val subs = arrayOf("Show player chooser when tapping Play", RemoteConfig.text("player1_sub", "Default built-in player (fast startup)"), RemoteConfig.text("player2_sub", "All qualities (144p–4K), up to 4x speed & auto-refresh"))
                                val keys = arrayOf("ask", "default", "stream")
                                val curIdx = keys.indexOf(playerPref).coerceAtLeast(0)
                                GlassDialog.menu(this@HomeActivity, "Default Video Player", names, subs, curIdx) { idx ->
                                    playerPref = keys[idx]
                                    UI.setDefaultPlayerMode(this@HomeActivity, playerPref)
                                }
                            })
                        }
                        SettingsRow(R.drawable.ic_skip_next, "Auto-play next lecture", if (autoNext) "Starts next lecture automatically" else "Stops at end of lecture", null, trailing = {
                            Switch(autoNext, {
                                autoNext = it
                                getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean("autonext", it).apply()
                            })
                        })
                        SettingsRow(R.drawable.ic_trash, "Clear app cache", "Using $cacheLabel (downloads stay safe)", {
                            clearAppCache()
                            cacheLabel = cacheSizeText()
                            toast("App cache cleared.")
                        })
                    }
                }

                item { SectionTitle("Account & Security") }
                item {
                    SettingsGroup {
                        if (!Access.isDemo()) SettingsRow(R.drawable.m_download, "Downloads", "Lectures saved for offline watching", {
                            startActivity(Intent(this@HomeActivity, DownloadsActivity::class.java))
                        })
                        if (!Access.isDemo()) SettingsRow(R.drawable.m_key_variant, "Account & password", "Reset password, change phone or email", {
                            startActivity(Intent(this@HomeActivity, AccountActivity::class.java))
                        })
                        SettingsRow(R.drawable.m_fingerprint, "Device ID", DeviceId.get(this@HomeActivity), {
                            copyToClipboard(DeviceId.get(this@HomeActivity), "Device ID copied.")
                        })
                    }
                }

                item { SectionTitle("App") }
                item {
                    SettingsGroup {
                        SettingsRow(R.drawable.m_update, "Check for updates", "Current version ${BuildConfig.VERSION_NAME}", {
                            Updater.check(this@HomeActivity, true)
                        })
                        SettingsRow(R.drawable.m_logout, "Log out from this device", null, { confirmLogout() })
                    }
                }
                item {
                    Text(
                        "Itachi Universe  v${BuildConfig.VERSION_NAME}", color = cs.onSurfaceVariant, fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(top = 24.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }
    }

    private fun decodeAboutPhoto(dataUri: String): Bitmap? {
        if (!dataUri.startsWith("data:")) return null
        return try {
            val comma = dataUri.indexOf(',')
            if (comma < 0) return null
            val raw = Base64.decode(dataUri.substring(comma + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        } catch (_: Exception) {
            null
        }
    }

    @Composable
    private fun AboutPage() {
        val cs = MaterialTheme.colorScheme
        Page {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(
                        "About Developer", color = cs.onSurface, fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont,
                        letterSpacing = (-0.8).sp, modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
                val doc = aboutDoc
                val err = aboutError
                when {
                    doc != null -> {
                        val name = Models.str(doc, "name")
                        val tagline = Models.str(doc, "tagline")
                        val photo = Models.str(doc, "photo")
                        val sections = if (doc.has("sections") && doc.get("sections").isJsonArray) {
                            doc.getAsJsonArray("sections").map { it.asJsonObject }
                        } else emptyList()

                        if (name.isNotEmpty() || tagline.isNotEmpty() || photo.isNotEmpty()) {
                            item(key = "about-head") {
                                val bmp = remember(photo) { decodeAboutPhoto(photo) }
                                val shape = RoundedCornerShape(26.dp)
                                Column(
                                    Modifier.fillMaxWidth().cardSurface(shape).padding(20.dp),
                                    horizontalAlignment = if (bmp != null) Alignment.CenterHorizontally else Alignment.Start,
                                ) {
                                    if (bmp != null) {
                                        Image(
                                            bmp.asImageBitmap(), null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.size(108.dp).clip(CircleShape).border(2.dp, cs.primary, CircleShape),
                                        )
                                        Spacer(Modifier.height(14.dp))
                                    }
                                    if (name.isNotEmpty()) {
                                        Text(
                                            name, color = cs.onSurface, fontSize = 22.sp,
                                            fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont,
                                            textAlign = if (bmp != null) TextAlign.Center else TextAlign.Start,
                                        )
                                    }
                                    if (tagline.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            tagline, color = cs.onSurfaceVariant, fontSize = 15.sp,
                                            textAlign = if (bmp != null) TextAlign.Center else TextAlign.Start,
                                        )
                                    }
                                }
                            }
                        }

                        if (sections.isEmpty() && name.isEmpty() && tagline.isEmpty() && photo.isEmpty()) {
                            item(key = "about-empty") {
                                Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                                    Text("Nothing here yet.", color = cs.onSurfaceVariant, fontSize = 14.sp)
                                }
                            }
                        }

                        sections.forEachIndexed { idx, s ->
                            item(key = "about-sec-$idx") {
                                val heading = Models.str(s, "heading")
                                val body = Models.str(s, "body")
                                val links = if (s.has("links") && s.get("links").isJsonArray) {
                                    s.getAsJsonArray("links").map { it.asJsonObject }
                                } else emptyList()
                                val shape = RoundedCornerShape(24.dp)
                                Column(Modifier.fillMaxWidth().cardSurface(shape).padding(18.dp)) {
                                    if (heading.isNotEmpty()) {
                                        Text(heading, color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont)
                                    }
                                    if (body.isNotEmpty()) {
                                        if (heading.isNotEmpty()) Spacer(Modifier.height(8.dp))
                                        SelectionContainer {
                                            Text(body, color = cs.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp)
                                        }
                                    }
                                    links.forEach { l ->
                                        val url = Models.str(l, "url")
                                        val label = Models.str(l, "label")
                                        Spacer(Modifier.height(10.dp))
                                        Button(
                                            onClick = {
                                                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                                catch (_: Exception) { toast("Could not open this link.") }
                                            },
                                            shape = RoundedCornerShape(22.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                                            modifier = Modifier.fillMaxWidth().height(46.dp),
                                        ) {
                                            Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    err != null -> item(key = "about-err") {
                        Column {
                            Text(err, color = cs.onSurfaceVariant, fontSize = 14.sp)
                            TextButton({ loadAbout() }) { Text("Try again") }
                        }
                    }
                    else -> item(key = "about-load") {
                        Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = cs.primary)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun AdminPage() {
        val cs = MaterialTheme.colorScheme
        Page {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding()) {
                item { Text("Admin", color = cs.onSurface, fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont, letterSpacing = (-0.8).sp) }
                item { Text("Manage keys, content and the announcement banner.", color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)) }
                item {
                    SettingsGroup {
                        SettingsRow(R.drawable.m_shield_account_outline, "Open admin panel", "Keys, content, banner", {
                            startActivity(Intent(this@HomeActivity, AdminPanelActivity::class.java))
                        })
                        SettingsRow(R.drawable.m_logout, "Log out of admin", null, { confirmAdminLogout() })
                    }
                }
            }
        }
    }
}

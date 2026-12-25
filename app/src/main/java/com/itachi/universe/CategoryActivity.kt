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
                            if (filtered.isEmpty() && filteredDirect.isEmpty() && filteredTests.isEmpty()) {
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
                            } else if (isPoster) {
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
                                        val fPills = buildList {
                                            if (b.isNew) add("NEW")
                                            if (b.price > 0) add("₹${b.price}")
                                            if ("admin".equals(b.visibility, true)) add("PRIVATE")
                                            add("${b.subjects.size} folders")
                                            add("${b.lectures()} files")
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

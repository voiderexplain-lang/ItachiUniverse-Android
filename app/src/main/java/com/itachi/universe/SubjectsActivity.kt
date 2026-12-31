package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.itachi.universe.ui.FolderCard
import com.itachi.universe.ui.MIcon
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.ScreenScaffold
import com.itachi.universe.ui.SectionTitle

/** Inside a batch: its subjects as 16:9 cards, and any lectures added straight into the batch. */
class SubjectsActivity : BaseActivity() {
    private var cards: LectureCards? = null
    private val dl = DlTick()
    private var resumed by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bi = intent.getIntExtra("b", 0)
        if (bi >= Catalog.batches.size) { finish(); return }
        val batch = Catalog.batches[bi]
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (batch.direct.lectures.isNotEmpty()) {
            val holder = Models.Subject().apply { name = batch.name }
            cards = LectureCards(this, holder, batch.direct, batch.direct)
        }
        val glassOn = LiquidFx.enabled(this)
        setContent {
            ItachiTheme(dark) {
                ScreenScaffold(glassOn, batch.category.replaceFirstChar { it.uppercase() }, batch.name, { finish() }) { pad ->
                    val study = rememberStudyFolderData(batchId = batch.id, reloadKey = resumed)
                    var linkedLive by remember(batch.id) { mutableStateOf<List<JsonObject>>(emptyList()) }
                    LaunchedEffect(batch.id, resumed) {
                        run(Api.Job {
                            val obj = Api.liveBatches(false)
                            val arr = if (obj.has("admin_batches") && obj.get("admin_batches").isJsonArray) obj.getAsJsonArray("admin_batches") else JsonArray()
                            arr.mapNotNull { el ->
                                if (!el.isJsonObject) return@mapNotNull null
                                val lb = el.asJsonObject
                                var match = Models.num(lb, "parent_batch_id") == batch.id
                                if (!match && lb.has("parent_batch_ids") && lb.get("parent_batch_ids").isJsonArray) {
                                    for (pidEl in lb.getAsJsonArray("parent_batch_ids")) {
                                        if (runCatching { pidEl.asInt }.getOrNull() == batch.id) { match = true; break }
                                    }
                                }
                                if (match) lb else null
                            }.sortedWith(compareBy({ Models.num(it, "sort_order") }, { Models.str(it, "name").lowercase() }))
                        }, object : Api.Callback<List<JsonObject>> {
                            override fun onSuccess(r: List<JsonObject>) { linkedLive = r }
                            override fun onError(e: Api.ApiException) {}
                        })
                    }
                    LazyColumn(androidx.compose.ui.Modifier, contentPadding = pad) {
                        if (linkedLive.isNotEmpty()) {
                            item(key = "sec_linked_live") { SectionTitle("Courses & Batches") }
                            linkedLive.forEach { lb ->
                                val sid = Models.num(lb, "session_id")
                                val cid = Models.str(lb, "course_id")
                                val nm = Models.str(lb, "name")
                                val inst = Models.str(lb, "institute_name")
                                val extCnt = Models.num(lb, "extracted_count")
                                val fw = Models.str(lb, "folder_wise_course").ifEmpty { "1" }
                                item(key = "lb_${sid}_$cid") {
                                    val cs = MaterialTheme.colorScheme
                                    val shape = RoundedCornerShape(22.dp)
                                    Row(
                                        Modifier.fillMaxWidth().padding(bottom = 12.dp).clip(shape).cardSurface(shape)
                                            .clickable {
                                                startActivity(
                                                    Intent(this@SubjectsActivity, LiveBatchActivity::class.java)
                                                        .putExtra("session_id", sid)
                                                        .putExtra("course_id", cid)
                                                        .putExtra("course_name", nm)
                                                        .putExtra("institute_name", inst)
                                                        .putExtra("fw_hint", fw)
                                                )
                                            }
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Box(
                                            Modifier.size(width = 4.dp, height = 40.dp).clip(RoundedCornerShape(50)).background(cs.primary)
                                        )
                                        Box(
                                            Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(
                                                if (cs.background.red > 0.5f) Color(0xFFEEF0F6) else cs.primary.copy(alpha = 0.18f)
                                            ),
                                            contentAlignment = Alignment.Center,
                                        ) { MIcon(R.drawable.m_folder_outline, cs.primary, 22.dp) }
                                        Column(Modifier.weight(1f)) {
                                            Text(nm, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                inst + (if (extCnt > 0) " • $extCnt videos" else " • Live Auto-Sync"),
                                                color = cs.primary,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text("›", color = cs.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        if (batch.subjects.isNotEmpty()) item { SectionTitle("Folders") }
                        batch.subjects.forEachIndexed { si, s ->
                            item(key = "s${s.id}") {
                                FolderCard(
                                    title = s.name,
                                    pills = listOf("${s.units.size} subfolders", "${s.lectures()} videos"),
                                    kind = "subject", id = s.id, thumbV = s.thumbV,
                                    tint = Color(s.tint or 0xFF000000.toInt()),
                                    icon = if (si % 2 == 0) R.drawable.m_book_open_variant_outline else R.drawable.m_folder_outline,
                                    onClick = {
                                        startActivity(Intent(this@SubjectsActivity, UnitsActivity::class.java).putExtra("b", bi).putExtra("s", si))
                                    },
                                    modifier = Modifier.padding(bottom = 12.dp),
                                )
                            }
                        }
                        if (batch.direct.lectures.isNotEmpty()) {
                            if (batch.subjects.isNotEmpty()) item { SectionTitle("Videos") }
                            batch.direct.lectures.forEach { l ->
                                item(key = "l${l.id}") {
                                    LectureRowCard(l, cards!!, dl.value, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (study.tests.isNotEmpty()) {
                            item(key = "sec_tests") { SectionTitle("Objective Tests") }
                            study.tests.forEach { t ->
                                item(key = "test_${t.id}") {
                                    StudyTestCard(t, batch.name, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (study.vviSets.isNotEmpty()) {
                            item(key = "sec_vvi") { SectionTitle("VVI Questions (AI)") }
                            study.vviSets.forEach { v ->
                                item(key = "vvi_${v.id}") {
                                    StudyVviCard(v, batch.name, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() { super.onStart(); dl.start() }
    override fun onStop() { super.onStop(); dl.stop() }
    override fun onResume() { super.onResume(); resumed++ }
}

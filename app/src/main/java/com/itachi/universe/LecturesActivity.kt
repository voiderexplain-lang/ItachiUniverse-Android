package com.itachi.universe

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.ScreenScaffold
import com.itachi.universe.ui.SectionTitle
import kotlinx.coroutines.launch

/** Every lecture of one folder: All / Video / PDF tabs (swipe or tap), each lecture a card with Play, PDF and Download. */
class LecturesActivity : BaseActivity() {
    private lateinit var subject: Models.Subject
    private lateinit var unit: Models.UnitItem
    private var batchDirect: Models.UnitItem? = null
    private lateinit var cards: LectureCards
    private val dl = DlTick()
    private var resumed by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bi = intent.getIntExtra("b", 0)
        val si = intent.getIntExtra("s", 0)
        val ui = intent.getIntExtra("u", 0)
        try {
            val batch = Catalog.batches[bi]
            if (si < 0) {
                subject = Models.Subject().apply { name = batch.name }
                unit = batch.direct
                batchDirect = batch.direct
            } else {
                subject = batch.subjects[si]
                unit = if (ui < 0) subject.direct else subject.units[ui]
            }
        } catch (e: Exception) {
            finish(); return
        }
        cards = LectureCards(this, subject, unit, batchDirect)
        val caption = if (si < 0) Catalog.batches[bi].category.replaceFirstChar { it.uppercase() } else if (ui < 0) subject.name else subject.name + " / Subfolder " + (ui + 1)
        val title = if (si < 0) subject.name else if (ui < 0) "Videos" else unit.name
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val glassOn = LiquidFx.enabled(this)
        setContent {
            ItachiTheme(dark) {
                ScreenScaffold(glassOn, caption, title, { finish() }) { pad -> Body(pad) }
            }
        }
    }

    override fun onStart() { super.onStart(); dl.start() }
    override fun onStop() { super.onStop(); dl.stop() }
    override fun onResume() { super.onResume(); resumed++ }

    @Composable
    private fun Body(pad: PaddingValues) {
        val cs = MaterialTheme.colorScheme
        val pager = rememberPagerState(pageCount = { 3 })
        val scope = rememberCoroutineScope()
        val tick = dl.value + resumed
        val study = if (unit.id > 0) rememberStudyFolderData(unitId = unit.id, reloadKey = resumed) else StudyFolderData()
        val allCount = unit.lectures.size + study.tests.size + study.vviSets.size
        val labels = listOf("All ($allCount)", "Video (${unit.videos()})", "PDF (${unit.pdfs()})")
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            com.itachi.universe.SegmentTabs(
                labels, pager.currentPage, { i -> scope.launch { pager.animateScrollToPage(i) } },
                Modifier.padding(horizontal = 18.dp),
            )
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                val list = unit.lectures.filter { page == 0 || (page == 1 && it.hasVideo) || (page == 2 && it.hasPdf) }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 40.dp)) {
                    val hasStudy = page == 0 && (study.tests.isNotEmpty() || study.vviSets.isNotEmpty())
                    if (list.isEmpty() && !hasStudy) item {
                        Box(Modifier.fillMaxWidth().padding(top = 40.dp), contentAlignment = Alignment.Center) {
                            Text("Nothing here yet.", color = cs.onSurfaceVariant)
                        }
                    }
                    if (page == 0 && study.tests.isNotEmpty()) {
                        item(key = "u_sec_tests") { SectionTitle("Objective Tests") }
                        study.tests.forEach { t ->
                            item(key = "u_test_${t.id}") {
                                StudyTestCard(t, unit.name, Modifier.padding(bottom = 12.dp))
                            }
                        }
                    }
                    if (page == 0 && study.vviSets.isNotEmpty()) {
                        item(key = "u_sec_vvi") { SectionTitle("VVI Questions (AI)") }
                        study.vviSets.forEach { v ->
                            item(key = "u_vvi_${v.id}") {
                                StudyVviCard(v, unit.name, Modifier.padding(bottom = 12.dp))
                            }
                        }
                    }
                    if (page == 0 && hasStudy && list.isNotEmpty()) {
                        item(key = "u_sec_lecs") { SectionTitle("Videos") }
                    }
                    items(list, key = { "$page-${it.id}" }) { l ->
                        if (page == 2) PdfRowCard(l, cards, tick, Modifier.padding(bottom = 12.dp))
                        else LectureRowCard(l, cards, tick, Modifier.padding(bottom = 12.dp))
                    }
                }
            }
        }
    }
}

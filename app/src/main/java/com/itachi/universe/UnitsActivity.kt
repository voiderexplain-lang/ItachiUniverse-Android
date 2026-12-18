package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.itachi.universe.ui.FolderCard
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.ScreenScaffold
import com.itachi.universe.ui.SectionTitle

/** Inside a subject: its units as 16:9 cards, and any lectures added straight into the subject. */
class UnitsActivity : BaseActivity() {
    private var cards: LectureCards? = null
    private val dl = DlTick()
    private var resumed by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bi = intent.getIntExtra("b", 0)
        val si = intent.getIntExtra("s", 0)
        if (bi >= Catalog.batches.size || si >= Catalog.batches[bi].subjects.size) { finish(); return }
        val batch = Catalog.batches[bi]
        val subject = batch.subjects[si]
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        if (subject.direct.lectures.isNotEmpty()) cards = LectureCards(this, subject, subject.direct, null)
        val glassOn = LiquidFx.enabled(this)
        val demo = Access.isDemo()
        setContent {
            ItachiTheme(dark) {
                ScreenScaffold(glassOn, batch.name, subject.name, { finish() }) { pad ->
                    val study = rememberStudyFolderData(subjectId = subject.id, reloadKey = resumed)
                    LazyColumn(Modifier, contentPadding = pad) {
                        subject.units.forEachIndexed { ui, unit ->
                            item(key = "u${unit.id}") {
                                val badge = when {
                                    demo && unit.freeCount() > 0 -> "${unit.freeCount()} FREE"
                                    demo -> "Locked"
                                    else -> null
                                }
                                FolderCard(
                                    title = unit.name,
                                    pills = listOf("${unit.videos()} videos", "${unit.pdfs()} PDFs"),
                                    flag = badge, leadingText = "${ui + 1}", kind = "unit", id = unit.id, thumbV = unit.thumbV,
                                    tint = Color(subject.tint or 0xFF000000.toInt()),
                                    icon = R.drawable.m_folder_outline,
                                    onClick = {
                                        startActivity(Intent(this@UnitsActivity, LecturesActivity::class.java)
                                            .putExtra("b", bi).putExtra("s", si).putExtra("u", ui))
                                    },
                                    modifier = Modifier.padding(bottom = 12.dp),
                                )
                            }
                        }
                        if (subject.direct.lectures.isNotEmpty()) {
                            if (subject.units.isNotEmpty()) item { SectionTitle("Videos") }
                            subject.direct.lectures.forEach { l ->
                                item(key = "l${l.id}") {
                                    LectureRowCard(l, cards!!, dl.value, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (study.tests.isNotEmpty()) {
                            item(key = "sec_tests") { SectionTitle("Objective Tests") }
                            study.tests.forEach { t ->
                                item(key = "test_${t.id}") {
                                    StudyTestCard(t, subject.name, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (study.vviSets.isNotEmpty()) {
                            item(key = "sec_vvi") { SectionTitle("VVI Questions (AI)") }
                            study.vviSets.forEach { v ->
                                item(key = "vvi_${v.id}") {
                                    StudyVviCard(v, subject.name, Modifier.padding(bottom = 12.dp))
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

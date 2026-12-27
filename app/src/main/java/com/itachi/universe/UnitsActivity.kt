package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.itachi.universe.ui.FolderCard
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.ScreenScaffold
import com.itachi.universe.ui.SectionTitle

/** Inside a subject: real nested folders (splitting `A › B` paths), direct lectures, tests, and VVI. */
class UnitsActivity : BaseActivity() {
    private var cards: LectureCards? = null
    private val dl = DlTick()
    private var resumed by mutableIntStateOf(0)

    private sealed class UnitNode {
        data class Group(
            val name: String,
            val folderCount: Int,
            val videos: Int,
            val pdfs: Int,
            val freeCount: Int,
            val firstUnitId: Int,
            val firstThumbV: String,
        ) : UnitNode()

        data class Leaf(
            val displayName: String,
            val unitIndex: Int,
            val unit: Models.UnitItem,
        ) : UnitNode()
    }

    private fun splitPath(raw: String): List<String> =
        raw.split(Regex("""\s*[›>]\s*""")).map { it.trim() }.filter { it.isNotEmpty() }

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
                var subPath by remember { mutableStateOf<List<String>>(emptyList()) }
                val goBack = {
                    if (subPath.isNotEmpty()) subPath = subPath.dropLast(1)
                    else finish()
                }
                BackHandler(enabled = subPath.isNotEmpty()) { subPath = subPath.dropLast(1) }

                val nodes = remember(subject.units, subPath) {
                    val out = mutableListOf<UnitNode>()
                    val groupOrder = mutableListOf<String>()
                    val groupUnits = linkedMapOf<String, MutableList<Pair<Int, Models.UnitItem>>>()
                    val leaves = mutableListOf<UnitNode.Leaf>()

                    subject.units.forEachIndexed { ui, unit ->
                        val parts = splitPath(unit.name)
                        if (parts.size <= subPath.size) return@forEachIndexed
                        var matches = true
                        for (i in subPath.indices) {
                            if (!parts[i].equals(subPath[i], ignoreCase = true)) {
                                matches = false
                                break
                            }
                        }
                        if (!matches) return@forEachIndexed

                        if (parts.size == subPath.size + 1) {
                            leaves.add(UnitNode.Leaf(parts.last(), ui, unit))
                        } else {
                            val gName = parts[subPath.size]
                            val gKey = gName.lowercase()
                            if (!groupUnits.containsKey(gKey)) {
                                groupOrder.add(gKey)
                                groupUnits[gKey] = mutableListOf()
                            }
                            groupUnits[gKey]!!.add(ui to unit)
                        }
                    }

                    for (gKey in groupOrder) {
                        val list = groupUnits[gKey] ?: continue
                        val firstParts = splitPath(list.first().second.name)
                        val displayName = firstParts.getOrNull(subPath.size) ?: gKey
                        val subNames = list.mapNotNull { splitPath(it.second.name).getOrNull(subPath.size + 1)?.lowercase() }.toSet()
                        var vids = 0
                        var pdfs = 0
                        var frees = 0
                        for ((_, u) in list) {
                            vids += u.videos()
                            pdfs += u.pdfs()
                            frees += u.freeCount()
                        }
                        out.add(
                            UnitNode.Group(
                                name = displayName,
                                folderCount = maxOf(1, subNames.size),
                                videos = vids,
                                pdfs = pdfs,
                                freeCount = frees,
                                firstUnitId = list.first().second.id,
                                firstThumbV = list.first().second.thumbV,
                            )
                        )
                    }
                    out.addAll(leaves)
                    out
                }

                val caption = if (subPath.isEmpty()) batch.name else subject.name
                val screenTitle = subPath.lastOrNull() ?: subject.name

                ScreenScaffold(glassOn, caption, screenTitle, goBack) { pad ->
                    val study = rememberStudyFolderData(subjectId = subject.id, reloadKey = resumed)
                    LazyColumn(Modifier, contentPadding = pad) {
                        nodes.forEachIndexed { idx, node ->
                            when (node) {
                                is UnitNode.Group -> {
                                    item(key = "grp_${subPath.size}_${node.name}") {
                                        val badge = when {
                                            demo && node.freeCount > 0 -> "${node.freeCount} FREE"
                                            demo -> "Locked"
                                            else -> null
                                        }
                                        val pills = buildList {
                                            add("${node.folderCount} folders")
                                            add("${node.videos} videos")
                                            if (node.pdfs > 0) add("${node.pdfs} PDFs")
                                        }
                                        FolderCard(
                                            title = node.name,
                                            pills = pills,
                                            flag = badge,
                                            leadingText = "${idx + 1}",
                                            kind = "unit",
                                            id = node.firstUnitId,
                                            thumbV = node.firstThumbV,
                                            tint = Color(subject.tint or 0xFF000000.toInt()),
                                            icon = R.drawable.m_folder_outline,
                                            onClick = { subPath = subPath + node.name },
                                            modifier = Modifier.padding(bottom = 12.dp),
                                        )
                                    }
                                }
                                is UnitNode.Leaf -> {
                                    val unit = node.unit
                                    item(key = "u${unit.id}") {
                                        val badge = when {
                                            demo && unit.freeCount() > 0 -> "${unit.freeCount()} FREE"
                                            demo -> "Locked"
                                            else -> null
                                        }
                                        FolderCard(
                                            title = node.displayName,
                                            pills = listOf("${unit.videos()} videos", "${unit.pdfs()} PDFs"),
                                            flag = badge,
                                            leadingText = "${idx + 1}",
                                            kind = "unit",
                                            id = unit.id,
                                            thumbV = unit.thumbV,
                                            tint = Color(subject.tint or 0xFF000000.toInt()),
                                            icon = R.drawable.m_folder_outline,
                                            onClick = {
                                                startActivity(
                                                    Intent(this@UnitsActivity, LecturesActivity::class.java)
                                                        .putExtra("b", bi)
                                                        .putExtra("s", si)
                                                        .putExtra("u", node.unitIndex)
                                                )
                                            },
                                            modifier = Modifier.padding(bottom = 12.dp),
                                        )
                                    }
                                }
                            }
                        }

                        if (subPath.isEmpty() && subject.direct.lectures.isNotEmpty()) {
                            if (nodes.isNotEmpty()) item { SectionTitle("Videos") }
                            subject.direct.lectures.forEach { l ->
                                item(key = "l${l.id}") {
                                    LectureRowCard(l, cards!!, dl.value, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (subPath.isEmpty() && study.tests.isNotEmpty()) {
                            item(key = "sec_tests") { SectionTitle("Objective Tests") }
                            study.tests.forEach { t ->
                                item(key = "test_${t.id}") {
                                    StudyTestCard(t, subject.name, Modifier.padding(bottom = 12.dp))
                                }
                            }
                        }
                        if (subPath.isEmpty() && study.vviSets.isNotEmpty()) {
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

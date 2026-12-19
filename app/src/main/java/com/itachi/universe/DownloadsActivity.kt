package com.itachi.universe

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itachi.universe.ui.*
import java.util.Locale

/** Lectures saved on this phone. They play without internet and are invisible to other apps. */
class DownloadsActivity : BaseActivity() {
    private val dl = DlTick()
    private var resumed by mutableIntStateOf(0)

    override fun secure(): Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val dark = UI.dark(this)
        edgeToEdge(dark)
        val glassOn = LiquidFx.enabled(this)
        val openFolder = intent.getStringExtra("folder")
        setContent {
            ItachiTheme(dark) {
                ScreenScaffold(
                    glassOn,
                    if (openFolder == null) "Offline" else "Downloads",
                    openFolder ?: "Downloads",
                    { finish() },
                ) { pad -> Body(pad, openFolder) }
            }
        }
    }

    override fun onStart() { super.onStart(); dl.start() }
    override fun onStop() { super.onStop(); dl.stop() }
    override fun onResume() { super.onResume(); resumed++ }

    private fun mb(bytes: Long): String {
        val m = bytes / 1048576.0
        return if (m >= 1024) String.format(Locale.US, "%.2f GB", m / 1024)
        else String.format(Locale.US, "%.0f MB", m)
    }

    private fun folderOf(it: Downloads.Item): String =
        if (it.subtitle == null || it.subtitle.trim().isEmpty()) "Other" else it.subtitle.trim()

    private data class FolderSummary(val name: String, val videos: Int, val pdfs: Int, val bytes: Long)

    @Composable
    private fun Body(pad: PaddingValues, folder: String?) {
        val cs = MaterialTheme.colorScheme
        val tick = dl.value + resumed
        var confirmRemove by remember { mutableStateOf<Pair<Downloads.Item, Boolean>?>(null) }

        val activeList = remember(tick) { Downloads.activeItems() }
        val items = remember(tick) { Downloads.list(this) }
        val pdfs = remember(tick) { Downloads.listPdfs(this) }
        val total = items.size + pdfs.size + activeList.size
        val pdfBytes = remember(pdfs) { pdfs.sumOf { it.size } }
        val totalBytes = remember(tick, pdfBytes) { Downloads.totalBytes(this) + pdfBytes }

        confirmRemove?.let { (item, isVideo) ->
            AlertDialog(
                onDismissRequest = { confirmRemove = null },
                title = { Text(if (isVideo) "Remove this download?" else "Remove this PDF?", fontFamily = DisplayFont, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        if (isVideo) "The video and its PDF are removed from this phone. You can download them again any time."
                        else "You can save it again any time.",
                    )
                },
                dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
                confirmButton = {
                    Button(
                        onClick = {
                            if (isVideo) {
                                Downloads.delete(this@DownloadsActivity, item.id)
                                Downloads.deletePdf(this@DownloadsActivity, item.id)
                            } else {
                                Downloads.deletePdf(this@DownloadsActivity, item.id)
                            }
                            confirmRemove = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    ) { Text("Remove") }
                },
            )
        }

        if (total == 0) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text(
                    "Nothing downloaded yet.\nOpen a lecture and tap Download to watch it offline.",
                    color = cs.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center, lineHeight = 21.sp,
                )
            }
            return
        }

        if (folder == null) {
            val folders = remember(items, pdfs) {
                val map = LinkedHashMap<String, Triple<Int, Int, Long>>()
                for (it in items) {
                    val k = folderOf(it)
                    val cur = map[k] ?: Triple(0, 0, 0L)
                    map[k] = Triple(cur.first + 1, cur.second, cur.third + it.size)
                }
                for (it in pdfs) {
                    val k = folderOf(it)
                    val cur = map[k] ?: Triple(0, 0, 0L)
                    map[k] = Triple(cur.first, cur.second + 1, cur.third + it.size)
                }
                map.entries.map { FolderSummary(it.key, it.value.first, it.value.second, it.value.third) }
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = pad,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (activeList.isNotEmpty()) {
                    item(key = "active_hdr") { SectionTitle("Downloading (${activeList.size})") }
                    items(activeList, key = { "act_${it.id}" }) { act ->
                        val shape = RoundedCornerShape(20.dp)
                        val spd = if (act.bytesPerSec > 0) String.format(Locale.US, "%.1f MB/s", act.bytesPerSec / 1048576.0) else "Connecting..."
                        val sizeInfo = if (act.totalBytes > 0) "${mb(act.doneBytes)} / ${mb(act.totalBytes)}" else "${act.progress}%"
                        Column(
                            Modifier.fillMaxWidth().cardSurface(shape).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(act.title, color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$sizeInfo  •  $spd  •  ${act.progress}%", color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                TextButton(onClick = { Downloads.cancel(act.id) }) {
                                    Text("Cancel", color = cs.error, fontSize = 12.sp)
                                }
                            }
                            LinearProgressIndicator(
                                progress = { (act.progress.coerceIn(0, 100)) / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                                color = cs.primary,
                            )
                        }
                    }
                }
                item(key = "summary") {
                    val vWord = if (items.size == 1) "video" else "videos"
                    val pWord = if (pdfs.size == 1) "PDF" else "PDFs"
                    Text(
                        "${items.size} $vWord, ${pdfs.size} $pWord \u00B7 ${mb(totalBytes)} on this phone",
                        color = cs.onSurfaceVariant, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                    )
                }
                items(folders, key = { it.name }) { f ->
                    val shape = RoundedCornerShape(26.dp)
                    val vWord = if (f.videos == 1) "video" else "videos"
                    val pWord = if (f.pdfs == 1) "PDF" else "PDFs"
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .cardSurface(shape)
                            .clickable {
                                val i = Intent(this@DownloadsActivity, DownloadsActivity::class.java)
                                i.putExtra("folder", f.name)
                                startActivity(i)
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(18.dp))
                                .background(Brush.linearGradient(listOf(cs.primary, Color(0xFF4A0D16)))),
                            contentAlignment = Alignment.Center,
                        ) {
                            MIcon(R.drawable.m_folder_outline, Color.White, 26.dp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                f.name, color = cs.onSurface, fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold, fontFamily = DisplayFont,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (f.videos > 0) InfoPill("${f.videos} $vWord")
                                if (f.pdfs > 0) InfoPill("${f.pdfs} $pWord")
                                InfoPill(mb(f.bytes))
                            }
                        }
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(cs.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            MIcon(R.drawable.m_chevron_right, cs.onPrimary, 22.dp)
                        }
                    }
                }
            }
            return
        }

        // Inside a folder: each lecture shows its video and its PDF together
        val folderVideos = remember(items, folder) { items.filter { folderOf(it) == folder } }
        val videoIds = remember(folderVideos) { folderVideos.map { it.id }.toSet() }
        val pdfOnly = remember(pdfs, folder, videoIds) { pdfs.filter { folderOf(it) == folder && it.id !in videoIds } }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = pad,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (folderVideos.isEmpty() && pdfOnly.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        Text("Nothing left in this folder.", color = cs.onSurfaceVariant, fontSize = 14.sp)
                    }
                }
            }
            items(folderVideos, key = { "v-${it.id}" }) { it ->
                val hasPdf = Downloads.hasPdf(this@DownloadsActivity, it.id)
                val size = it.size + if (hasPdf) Downloads.pdfFile(this@DownloadsActivity, it.id).length() else 0L
                val shape = RoundedCornerShape(26.dp)
                Column(Modifier.fillMaxWidth().cardSurface(shape).padding(16.dp)) {
                    Text(
                        it.title, color = cs.onSurface, fontSize = 16.sp,
                        fontWeight = FontWeight.Bold, fontFamily = DisplayFont,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InfoPill(if (hasPdf) "Video + PDF" else "Video")
                        InfoPill(mb(size))
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(21.dp))
                                .background(cs.primary)
                                .clickable {
                                    val i = Intent(this@DownloadsActivity, PlayerActivity::class.java)
                                    i.putExtra("id", it.id)
                                    i.putExtra("title", it.title)
                                    i.putExtra("subtitle", it.subtitle)
                                    i.putExtra("pdf", Downloads.hasPdf(this@DownloadsActivity, it.id))
                                    startActivity(i)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            MIcon(R.drawable.m_play, cs.onPrimary, 18.dp)
                            Text("Play", color = cs.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                        }
                        if (hasPdf) {
                            Box(
                                Modifier.size(42.dp).clip(CircleShape).background(cs.surfaceContainerHighest)
                                    .clickable {
                                        val i = Intent(this@DownloadsActivity, PdfActivity::class.java)
                                        i.putExtra("id", it.id)
                                        i.putExtra("title", it.title)
                                        i.putExtra("subtitle", it.subtitle)
                                        startActivity(i)
                                    },
                                contentAlignment = Alignment.Center,
                            ) { MIcon(R.drawable.m_file_pdf_box, cs.onSurface, 20.dp) }
                        }
                        Box(
                            Modifier.size(42.dp).clip(CircleShape).background(cs.surfaceContainerHighest)
                                .clickable { confirmRemove = it to true },
                            contentAlignment = Alignment.Center,
                        ) { MIcon(R.drawable.ic_trash, cs.primary, 19.dp) }
                    }
                }
            }
            items(pdfOnly, key = { "p-${it.id}" }) { it ->
                val shape = RoundedCornerShape(26.dp)
                Column(Modifier.fillMaxWidth().cardSurface(shape).padding(16.dp)) {
                    Text(
                        it.title, color = cs.onSurface, fontSize = 16.sp,
                        fontWeight = FontWeight.Bold, fontFamily = DisplayFont,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InfoPill("PDF notes", strong = true)
                        InfoPill(mb(it.size))
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(21.dp))
                                .background(cs.primary)
                                .clickable {
                                    val i = Intent(this@DownloadsActivity, PdfActivity::class.java)
                                    i.putExtra("id", it.id)
                                    i.putExtra("title", it.title)
                                    i.putExtra("subtitle", it.subtitle)
                                    startActivity(i)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            MIcon(R.drawable.m_file_pdf_box, cs.onPrimary, 18.dp)
                            Text("Open PDF", color = cs.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
                        }
                        Box(
                            Modifier.size(42.dp).clip(CircleShape).background(cs.surfaceContainerHighest)
                                .clickable { confirmRemove = it to false },
                            contentAlignment = Alignment.Center,
                        ) { MIcon(R.drawable.ic_trash, cs.primary, 19.dp) }
                    }
                }
            }
        }
    }
}

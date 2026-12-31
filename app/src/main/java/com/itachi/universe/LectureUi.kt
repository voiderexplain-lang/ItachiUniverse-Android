package com.itachi.universe

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.MIcon
import androidx.compose.animation.animateColorAsState
import com.itachi.universe.ui.outlined
import com.itachi.universe.ui.springClick

/** Bumps whenever a download changes, so the cards redraw their ring. Call start/stop from onStart/onStop. */
class DlTick {
    var value by mutableIntStateOf(0)
    private val listener = Runnable { value++ }
    fun start() = Downloads.addListener(listener)
    fun stop() = Downloads.removeListener(listener)
}

@Composable
private fun LectureThumb(l: Models.Lecture, locked: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(l.id, l.thumbV) { mutableStateOf<Bitmap?>(null) }
    val pdfOnly = !l.hasVideo
    LaunchedEffect(l.id, l.thumbV) {
        if (l.hasVideo || l.thumbV.isNotEmpty()) Thumbs.loadLectureBitmap(ctx, l.id, l.thumbV) { bmp = it }
    }
    Box(
        modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)).background(
            Brush.linearGradient(listOf(if (pdfOnly) Color(0xFFB3263E) else Color(0xFF3B2A6B), Color(0xFF1A0C10)))
        )
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Color(0x26000000)))
        Box(Modifier.align(Alignment.Center).size(38.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
            MIcon(
                if (locked) R.drawable.ic_lock else if (pdfOnly) R.drawable.m_file_pdf_box else R.drawable.m_play,
                Color.White, 20.dp,
            )
        }
        val len = if (l.hasVideo) Progress.length(ctx, l.id, l.duration) else 0
        if (len > 0) {
            Text(
                Progress.clock(len.toFloat()), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun RoundAction(onClick: () -> Unit, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(42.dp).springClick(onClick).clip(CircleShape).background(cs.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun PlayButton(text: String, icon: Int, onClick: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.height(42.dp).springClick(onClick).clip(RoundedCornerShape(21.dp)).background(cs.primary),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        MIcon(icon, cs.onPrimary, 18.dp)
        Text(text, color = cs.onPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** A video lecture: picture with its length, the name, and Play / PDF / Download in one row. [dl] only forces a redraw. */
@Composable
fun LectureRowCard(l: Models.Lecture, cards: LectureCards, dl: Int, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val act = ctx as BaseActivity
    val shape = RoundedCornerShape(26.dp)
    val locked = Access.isDemo() && !l.free
    val pdfOnly = !l.hasVideo
    val canDl = l.hasVideo && !Access.isDemo()
    val progress = Downloads.progress(l.id)
    val saved = Downloads.has(ctx, l.id)
    val open: () -> Unit = {
        if (locked) Access.showPremiumRequired(act) else if (pdfOnly) cards.openPdf(l) else cards.play(l)
    }
    Column(
        modifier.fillMaxWidth().cardSurface(shape).padding(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LectureThumb(l, locked, Modifier.weight(0.4f).clickable(onClick = open))
            Column(Modifier.weight(0.6f).padding(start = 12.dp)) {
                Text(l.title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = DisplayFont,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                Text(cards.folderLabel(), color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlayButton(
                        if (pdfOnly) "Open PDF" else "Play",
                        if (locked) R.drawable.ic_lock else if (pdfOnly) R.drawable.m_file_pdf_box else R.drawable.m_play,
                        open, Modifier.weight(1f),
                    )
                    if (l.hasVideo && l.hasPdf) RoundAction({ if (locked) Access.showPremiumRequired(act) else cards.openPdf(l) }) {
                        MIcon(if (locked) R.drawable.ic_lock else R.drawable.m_file_pdf_box, cs.onSurface, 22.dp)
                    }
                    if (canDl) RoundAction({ if (locked) Access.showPremiumRequired(act) else cards.onDlTap(l) }) {
                        if (progress >= 0) {
                            CircularProgressIndicator(
                                progress = { (progress / 100f).coerceIn(0.03f, 1f) }, modifier = Modifier.size(38.dp),
                                strokeWidth = 3.dp, color = cs.primary, trackColor = cs.outlineVariant,
                            )
                            MIcon(R.drawable.ic_close, cs.onSurface, 16.dp)
                        } else if (saved) MIcon(R.drawable.ic_check, cs.primary, 22.dp)
                        else MIcon(R.drawable.m_download, cs.onSurface, 22.dp)
                    }
                }
            }
        }
        if (canDl) {
            AndroidView(
                factory = { DownloadPanel(act, l.id) },
                update = { val t = dl; it.refresh() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A PDF document: page tile, name, and one Open button. */
@Composable
fun PdfRowCard(l: Models.Lecture, cards: LectureCards, dl: Int, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val act = ctx as BaseActivity
    val shape = RoundedCornerShape(26.dp)
    val locked = Access.isDemo() && !l.free
    val offline = Downloads.hasPdf(ctx, l.id)
    val open: () -> Unit = { if (locked) Access.showPremiumRequired(act) else cards.openPdf(l) }
    Row(
        modifier.fillMaxWidth().cardSurface(shape).clickable(onClick = open).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 62.dp, height = 82.dp).clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(cs.primary, Color(0xFF4A0D16)))),
            contentAlignment = Alignment.Center,
        ) {
            MIcon(if (locked) R.drawable.ic_lock else R.drawable.m_file_pdf_box, Color.White, 30.dp)
            Text("PDF", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(l.title, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = DisplayFont,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
            Text(cards.folderLabel(), color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            Text(
                if (offline) "Saved offline" else if (l.hasVideo) "Notes of a video lecture" else "Study material",
                color = if (offline) cs.primary else cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
            PlayButton("Open PDF", if (locked) R.drawable.ic_lock else R.drawable.m_file_pdf_box, open, Modifier.padding(top = 10.dp).fillMaxWidth(0.62f))
        }
    }
}

/** The surface every card sits on: solid, outlined, soft shadow in light mode. */
@Composable
fun Modifier.cardSurface(shape: androidx.compose.ui.graphics.Shape): Modifier {
    val cs = MaterialTheme.colorScheme
    val light = cs.background.red > 0.5f
    return this
        .then(if (light) Modifier.shadow(9.dp, shape, ambientColor = Color(0x3A96A0B8), spotColor = Color(0x3A96A0B8)) else Modifier)
        .clip(shape)
        .background(
            if (light) Brush.linearGradient(listOf(Color.White, Color(0xFFFAFBFD)))
            else Brush.linearGradient(listOf(cs.surfaceContainerHigh, cs.surfaceContainerHigh))
        )
        .border(
            width = 1.2.dp,
            brush = if (light) Brush.linearGradient(listOf(Color.White, Color(0xFFE3E7F2)))
            else Brush.linearGradient(listOf(cs.outlineVariant.copy(alpha = 0.6f), cs.outlineVariant.copy(alpha = 0.25f))),
            shape = shape,
        )
}

/** Three-way switch such as All / Video / PDF. */
@Composable
fun SegmentTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(cs.surfaceContainerHigh).outlined(shape).padding(5.dp)) {
        labels.forEachIndexed { i, t ->
            val sel = i == selected
            val bg by animateColorAsState(if (sel) cs.primary else Color.Transparent, label = "segBg")
            val fg by animateColorAsState(if (sel) cs.onPrimary else cs.onSurfaceVariant, label = "segFg")
            Box(
                Modifier.weight(1f).height(40.dp).springClick { onSelect(i) }.clip(RoundedCornerShape(20.dp)).background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Text(t, color = fg, fontSize = 13.sp,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

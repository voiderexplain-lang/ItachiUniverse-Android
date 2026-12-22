package com.itachi.universe

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.itachi.universe.ui.DisplayFont
import com.itachi.universe.ui.ItachiTheme
import com.itachi.universe.ui.ScreenScaffold

data class AdminStudyRow(
    val id: Int,
    val title: String,
    val questionCount: Int,
    val location: String,
)

/**
 * Admin Panel for Tests (.txt), VVI Questions (.txt), and Google AI Studio (Gemini) API Key.
 * Includes Copy + Download for sample_test.txt & sample_vvi.txt, file picker, and Batch/Subject/Unit selector.
 */
class AdminStudyActivity : BaseActivity() {
    private var tab by mutableIntStateOf(0) // 0 = Tests, 1 = VVI, 2 = AI Key
    private var loading by mutableStateOf(true)
    private var busy by mutableStateOf(false)

    private var tests by mutableStateOf<List<AdminStudyRow>>(emptyList())
    private var vvis by mutableStateOf<List<AdminStudyRow>>(emptyList())

    // Catalog hierarchy for target folder picker
    private var batches by mutableStateOf<List<Models.Batch>>(emptyList())
    private var selBatchIdx by mutableIntStateOf(-1)
    private var selSubjectIdx by mutableIntStateOf(-1)
    private var selUnitIdx by mutableIntStateOf(-1)

    // Upload form state
    private var titleInput by mutableStateOf("")
    private var txtInput by mutableStateOf("")
    private var pickedFileName by mutableStateOf("")

    // AI Config state
    private var aiConfigured by mutableStateOf(false)
    private var aiMaskedKey by mutableStateOf("")
    private var aiKeyInput by mutableStateOf("")
    private var aiModelInput by mutableStateOf("gemini-2.5-flash")

    // Delete confirm state
    private var pendingDeleteId by mutableIntStateOf(-1)
    private var pendingDeleteTitle by mutableStateOf("")
    private var pendingDeleteIsVvi by mutableStateOf(false)

    private val pickTxtLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) readTxtFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val dark = UI.dark(this)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val glassOn = LiquidFx.enabled(this)
        setContent {
            ItachiTheme(dark) {
                ScreenScaffold(glassOn, "Admin", "Tests & VVI", { finish() }) { pad ->
                    Body(pad)
                }
            }
        }
        loadAll()
    }

    private fun loadAll() {
        loading = true
        run(Api.Job {
            if (Catalog.batches.isEmpty()) {
                try {
                    Catalog.batches = Models.parseCatalog(Api.catalogJson())
                } catch (_: Exception) {
                }
            }
            val tArr = Api.adminListTests()
            val vArr = Api.adminListVvi()
            val aiCfg = Api.adminGetAiConfig()
            Triple(tArr, vArr, aiCfg)
        }, object : Api.Callback<Triple<com.google.gson.JsonArray, com.google.gson.JsonArray, com.google.gson.JsonObject>> {
            override fun onSuccess(r: Triple<com.google.gson.JsonArray, com.google.gson.JsonArray, com.google.gson.JsonObject>) {
                batches = Catalog.batches.filter { !it.isDirectRoot() }
                val directMode = intent.getBooleanExtra("direct_mode", false)
                if (!directMode && selBatchIdx < 0 && batches.isNotEmpty()) selBatchIdx = -1
                tests = parseAdminRows(r.first)
                vvis = parseAdminRows(r.second)
                val cfg = r.third
                aiConfigured = cfg.has("configured") && !cfg.get("configured").isJsonNull && cfg.get("configured").asBoolean
                aiMaskedKey = Models.str(cfg, "masked_key")
                aiModelInput = Models.str(cfg, "model").ifEmpty { "gemini-2.5-flash" }
                loading = false
            }

            override fun onError(e: Api.ApiException) {
                loading = false
                toast(e.message ?: "Load failed.")
            }
        })
    }

    private fun parseAdminRows(arr: com.google.gson.JsonArray): List<AdminStudyRow> {
        val out = ArrayList<AdminStudyRow>()
        for (el in arr) {
            if (!el.isJsonObject) continue
            val o = el.asJsonObject
            out.add(
                AdminStudyRow(
                    id = Models.num(o, "id"),
                    title = Models.str(o, "title"),
                    questionCount = Models.num(o, "question_count"),
                    location = Models.str(o, "location"),
                )
            )
        }
        return out
    }

    private fun readTxtFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (text.isBlank()) {
                toast("File khali hai.")
                return
            }
            txtInput = text
            pickedFileName = uri.lastPathSegment?.substringAfterLast('/') ?: "selected.txt"
            if (titleInput.isBlank()) {
                titleInput = pickedFileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' ').trim()
            }
            toast("File load ho gayi (${text.length} chars)")
        } catch (e: Exception) {
            toast("File read error: ${e.message}")
        }
    }

    private fun handleSample(isVvi: Boolean, saveFile: Boolean) {
        busy = true
        run(
            Api.Job { if (isVvi) Api.studySampleVviTxt() else Api.studySampleTestTxt() },
            object : Api.Callback<String> {
                override fun onSuccess(content: String) {
                    busy = false
                    if (saveFile) {
                        try {
                            val name = if (isVvi) "sample_vvi" else "sample_test"
                            val path = SubtitleExtractor.saveToDownloads(this@AdminStudyActivity, name, "txt", content)
                            toast("Saved: $path")
                        } catch (e: Exception) {
                            toast("Save failed: ${e.message}")
                        }
                    } else {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Sample TXT", content))
                        toast(if (isVvi) "sample_vvi.txt copy ho gaya!" else "sample_test.txt copy ho gaya!")
                    }
                }

                override fun onError(e: Api.ApiException) {
                    busy = false
                    toast(e.message ?: "Sample download failed.")
                }
            }
        )
    }

    private fun selectedIds(): Triple<Int?, Int?, Int?> {
        val batch = batches.getOrNull(selBatchIdx) ?: return Triple(null, null, null)
        val subj = batch.subjects.getOrNull(selSubjectIdx)
        val unit = subj?.units?.getOrNull(selUnitIdx)
        return Triple(batch.id, subj?.id, unit?.id)
    }

    private fun uploadCurrent(isVvi: Boolean) {
        val title = titleInput.trim()
        val content = txtInput.trim()
        if (title.isEmpty()) {
            toast(if (isVvi) "VVI set ka naam likho." else "Test ka naam likho.")
            return
        }
        if (content.length < 10) {
            toast("Pehle .txt file select karo ya paste karo.")
            return
        }
        val (bId, sId, uId) = selectedIds()
        busy = true
        run(
            Api.Job {
                if (isVvi) Api.adminCreateVvi(title, content, bId, sId, uId)
                else Api.adminCreateTest(title, content, bId, sId, uId)
            },
            object : Api.Callback<com.google.gson.JsonObject> {
                override fun onSuccess(r: com.google.gson.JsonObject) {
                    busy = false
                    val count = Models.num(r, "question_count")
                    val loc = Models.str(r, "location")
                    toast("Added ($count Qs) -> $loc")
                    titleInput = ""
                    txtInput = ""
                    pickedFileName = ""
                    loadAll()
                }

                override fun onError(e: Api.ApiException) {
                    busy = false
                    toast(e.message ?: "Upload failed.")
                }
            }
        )
    }

    private fun confirmDelete() {
        val id = pendingDeleteId
        val isVvi = pendingDeleteIsVvi
        pendingDeleteId = -1
        if (id <= 0) return
        busy = true
        run(
            Api.Job {
                if (isVvi) Api.adminDeleteVvi(id) else Api.adminDeleteTest(id)
                true
            },
            object : Api.Callback<Boolean> {
                override fun onSuccess(r: Boolean) {
                    busy = false
                    toast("Deleted.")
                    loadAll()
                }

                override fun onError(e: Api.ApiException) {
                    busy = false
                    toast(e.message ?: "Delete failed.")
                }
            }
        )
    }

    private fun saveAiConfig() {
        val key = aiKeyInput.trim()
        val model = aiModelInput.trim().ifEmpty { "gemini-2.5-flash" }
        if (key.isEmpty() && !aiConfigured) {
            toast("Google AI Studio API Key paste karo.")
            return
        }
        busy = true
        run(
            Api.Job { Api.adminSaveAiConfig(key, model) },
            object : Api.Callback<com.google.gson.JsonObject> {
                override fun onSuccess(r: com.google.gson.JsonObject) {
                    busy = false
                    aiConfigured = r.has("configured") && !r.get("configured").isJsonNull && r.get("configured").asBoolean
                    aiMaskedKey = Models.str(r, "masked_key")
                    aiModelInput = Models.str(r, "model").ifEmpty { model }
                    aiKeyInput = ""
                    toast("Gemini AI config save ho gaya!")
                }

                override fun onError(e: Api.ApiException) {
                    busy = false
                    toast(e.message ?: "Save failed.")
                }
            }
        )
    }

    @Composable
    private fun Body(pad: PaddingValues) {
        val cs = MaterialTheme.colorScheme
        if (pendingDeleteId > 0) {
            AlertDialog(
                onDismissRequest = { pendingDeleteId = -1 },
                title = { Text("Delete item?") },
                text = { Text("Delete \"$pendingDeleteTitle\"? Ye wapas nahi aayega.") },
                confirmButton = {
                    TextButton(onClick = { confirmDelete() }) {
                        Text("Delete", color = cs.error, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteId = -1 }) { Text("Cancel") }
                },
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().imePadding(),
            contentPadding = pad,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "tabs") {
                com.itachi.universe.SegmentTabs(
                    labels = listOf("Tests (${tests.size})", "VVI (${vvis.size})", "AI Key"),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }

            if (loading) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = cs.primary)
                    }
                }
            } else if (tab == 2) {
                item(key = "ai_cfg") { AiConfigSection() }
            } else {
                val isVvi = tab == 1
                item(key = "sample_$tab") { SampleTemplateCard(isVvi) }
                item(key = "upload_$tab") { UploadFormCard(isVvi) }
                val rows = if (isVvi) vvis else tests
                item(key = "list_hdr_$tab") {
                    Text(
                        text = if (isVvi) "Uploaded VVI Sets (${rows.size})" else "Uploaded Tests (${rows.size})",
                        color = cs.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = DisplayFont,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (rows.isEmpty()) {
                    item(key = "empty_$tab") {
                        Text(
                            text = if (isVvi) "Abhi koi VVI set upload nahi hai." else "Abhi koi Test upload nahi hai.",
                            color = cs.onSurfaceVariant,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    items(rows, key = { "${tab}_${it.id}" }) { row ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .cardSurface(RoundedCornerShape(20.dp))
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(row.title, color = cs.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                                Text("${row.questionCount} Qs • ${row.location}", color = cs.onSurfaceVariant, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = {
                                    pendingDeleteId = row.id
                                    pendingDeleteTitle = row.title
                                    pendingDeleteIsVvi = isVvi
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Delete", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SampleTemplateCard(isVvi: Boolean) {
        val cs = MaterialTheme.colorScheme
        Column(
            Modifier
                .fillMaxWidth()
                .cardSurface(RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = if (isVvi) "Sample VVI Format (sample_vvi.txt)" else "Sample Test Format (sample_test.txt)",
                color = cs.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFont,
            )
            Text(
                text = if (isVvi) {
                    "Ye sample_vvi.txt kisi bhi AI (Gemini/ChatGPT) ko apni PDF/syllabus ke saath do — AI exact isi format me VVI questions de dega."
                } else {
                    "Ye sample_test.txt kisi bhi AI (Gemini/ChatGPT) ko apni PDF/notes ke saath do — AI exact isi format me MCQ + Answer + Explanation bana dega."
                },
                color = cs.onSurfaceVariant,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { handleSample(isVvi, false) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Copy Sample", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { handleSample(isVvi, true) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Download .txt", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    @Composable
    private fun UploadFormCard(isVvi: Boolean) {
        val cs = MaterialTheme.colorScheme
        val selBatch = batches.getOrNull(selBatchIdx)
        val selSubj = selBatch?.subjects?.getOrNull(selSubjectIdx)

        Column(
            Modifier
                .fillMaxWidth()
                .cardSurface(RoundedCornerShape(24.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (isVvi) "Upload New VVI Questions (.txt)" else "Upload New Objective Test (.txt)",
                color = cs.onSurface,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFont,
            )

            OutlinedTextField(
                value = titleInput,
                onValueChange = { titleInput = it },
                label = { Text(if (isVvi) "VVI Set Name (e.g. Applied Chemistry VVI)" else "Test Name (e.g. Chemistry Unit 1 Quiz)") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            // Batch Picker (or Direct in Tests Card)
            Text("1. Kahan add karna hai:", color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FolderChip("Direct in Tests Card", selBatchIdx == -1) {
                    selBatchIdx = -1
                    selSubjectIdx = -1
                    selUnitIdx = -1
                }
                batches.forEachIndexed { idx, b ->
                    FolderChip(b.name, selBatchIdx == idx) {
                        selBatchIdx = idx
                        selSubjectIdx = -1
                        selUnitIdx = -1
                    }
                }
            }

            // Subject Picker (optional)
            if (selBatch != null && selBatch.subjects.isNotEmpty()) {
                Text("2. Subject chunein (optional):", color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FolderChip("Direct in Batch", selSubjectIdx == -1) {
                        selSubjectIdx = -1
                        selUnitIdx = -1
                    }
                    selBatch.subjects.forEachIndexed { idx, s ->
                        FolderChip(s.name, selSubjectIdx == idx) {
                            selSubjectIdx = idx
                            selUnitIdx = -1
                        }
                    }
                }
            }

            // Unit / Folder Picker (optional)
            if (selSubj != null && selSubj.units.isNotEmpty()) {
                Text("3. Unit / Folder chunein (optional):", color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FolderChip("Direct in Subject", selUnitIdx == -1) {
                        selUnitIdx = -1
                    }
                    selSubj.units.forEachIndexed { idx, u ->
                        FolderChip(u.name, selUnitIdx == idx) {
                            selUnitIdx = idx
                        }
                    }
                }
            }

            // File Picker + Paste Box
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { pickTxtLauncher.launch(arrayOf("text/plain", "text/*", "*/*")) },
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = if (pickedFileName.isEmpty()) "Choose .txt File" else "File: $pickedFileName",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                if (txtInput.isNotEmpty()) {
                    TextButton(onClick = { txtInput = ""; pickedFileName = "" }) {
                        Text("Clear", color = cs.error, fontSize = 12.sp)
                    }
                }
            }

            OutlinedTextField(
                value = txtInput,
                onValueChange = { txtInput = it },
                label = { Text("Ya yahan .txt content paste karein") },
                minLines = 5,
                maxLines = 10,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = { uploadCurrent(isVvi) },
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                contentPadding = PaddingValues(vertical = 13.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (busy) "Uploading..." else if (isVvi) "Upload VVI Questions" else "Upload Test",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }

    @Composable
    private fun AiConfigSection() {
        val cs = MaterialTheme.colorScheme
        val green = Color(0xFF22C55E)
        val models = listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-pro")

        Column(
            Modifier
                .fillMaxWidth()
                .cardSurface(RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StudyPill(
                    if (aiConfigured) "Connected" else "Not Configured",
                    if (aiConfigured) green.copy(alpha = 0.16f) else cs.error.copy(alpha = 0.14f),
                    if (aiConfigured) green else cs.error,
                )
                if (aiMaskedKey.isNotEmpty()) {
                    Text(aiMaskedKey, color = cs.onSurfaceVariant, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
            Text(
                text = "Google AI Studio (Gemini API)",
                color = cs.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFont,
            )
            Text(
                text = "aistudio.google.com se apni free Gemini API key bana kar yahan save karein. Key server database me safe rehti hai aur APK me kabhi leak nahi hoti.",
                color = cs.onSurfaceVariant,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
            OutlinedTextField(
                value = aiKeyInput,
                onValueChange = { aiKeyInput = it },
                label = { Text(if (aiConfigured) "New API Key (blank chhodein agar same rakhni ho)" else "Paste Gemini API Key (AIza...)") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Gemini Model:", color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                models.forEach { m ->
                    FolderChip(m, aiModelInput == m) { aiModelInput = m }
                }
            }
            Spacer(Modifier.height(2.dp))
            Button(
                onClick = { saveAiConfig() },
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                contentPadding = PaddingValues(vertical = 13.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "Saving..." else "Save Google AI Studio Key", fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }

    @Composable
    private fun FolderChip(label: String, selected: Boolean, onClick: () -> Unit) {
        val cs = MaterialTheme.colorScheme
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (selected) cs.primary else cs.surfaceVariant.copy(alpha = 0.72f))
                .clickable(onClick = onClick)
                .padding(horizontal = 13.dp, vertical = 7.dp)
        ) {
            Text(
                text = label,
                color = if (selected) cs.onPrimary else cs.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

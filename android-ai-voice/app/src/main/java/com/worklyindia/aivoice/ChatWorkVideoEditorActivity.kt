package com.worklyindia.aivoice

import android.content.Intent
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import android.graphics.Color as AndroidColor
import android.text.style.ForegroundColorSpan
import android.text.SpannableString
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.OverlayEffect
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.text.style.BackgroundColorSpan
import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Effects
import androidx.media3.effect.Contrast
import androidx.media3.effect.RgbFilter
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import android.os.Handler
import android.os.Looper
import android.content.ContentValues
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.media.MediaCodec
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.UUID
import java.net.URL
import java.net.HttpURLConnection
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.Whisper
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.lifecycleScope

private data class CaptionCue(val startMs: Long, val endMs: Long, val text: String)

private data class AutoEditPlan(
    val sourceClipId: String,
    val keepRangesMs: List<Pair<Long, Long>>,
    val removedDurationMs: Long
)

private data class EditorSnapshot(
    val clips: List<EditorClip>,
    val selectedClipId: String?,
    val speed: Float,
    val volume: Float,
    val title: String,
    val filter: String,
    val rotation: Int,
    val exportHeight: Int,
    val cropToFill: Boolean,
    val outputRatio: String,
    val musicUri: String?,
    val musicVolume: Float,
    val captions: List<CaptionCue>,
    val captionStyle: String
)

private data class EditorClip(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val name: String,
    val durationMs: Long,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMs
) {
    val selectedDurationMs: Long get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

/**
 * Local-first mult clip editing workspace. Source media remains in Android's
 * content provider; only persisted URI grants and edit decisions are retained.
 */
class ChatWorkVideoEditorActivity : ComponentActivity() {
    private var importedClips by mutableStateOf<List<EditorClip>>(emptyList())
    private var selectedClipId by mutableStateOf<String?>(null)
    private var playbackRate by mutableFloatStateOf(1f)
    private var audioVolume by mutableFloatStateOf(1f)
    private var titleOverlay by mutableStateOf("")
    private var filterStyle by mutableStateOf("Original")
    private var rotationDegrees by mutableIntStateOf(0)
    private var exportHeight by mutableIntStateOf(720)
    private var cropToFill by mutableStateOf(false)
    private var outputRatio by mutableStateOf("Source")
    private var musicUri by mutableStateOf<Uri?>(null)
    private var musicVolume by mutableFloatStateOf(0.13f)
    private var captionCues by mutableStateOf<List<CaptionCue>>(emptyList())
    private var captionStyle by mutableStateOf("Classic")
    private var captionDraft by mutableStateOf("")
    private var captionStart by mutableStateOf("0")
    private var captionEnd by mutableStateOf("3")
    private var captionLanguage by mutableStateOf("auto")
    private var isTranscribing by mutableStateOf(false)
    private var isAutoCutting by mutableStateOf(false)
    private var pendingAutoEditPlan by mutableStateOf<AutoEditPlan?>(null)
    private var whisperDownloadProgress by mutableFloatStateOf(0f)
    private lateinit var projectPrefs: SharedPreferences
    private var isExporting by mutableStateOf(false)
    private var exportStatus by mutableStateOf("")
    private var activeTransformer: Transformer? = null
    private val undoHistory = mutableListOf<EditorSnapshot>()
    private val redoHistory = mutableListOf<EditorSnapshot>()

    private val openVideos = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val additions = uris.mapNotNull { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val retriever = MediaMetadataRetriever()
                val duration = try {
                    retriever.setDataSource(this, uri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } finally {
                    retriever.release()
                }
                val name = contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                    ?: "Video ${importedClips.size + 1}"
                if (duration > 0L) EditorClip(uri = uri, name = name, durationMs = duration) else null
            }.getOrNull()
        }
        importedClips = importedClips + additions
        if (selectedClipId == null) selectedClipId = additions.firstOrNull()?.id
    }

    private val openMusic = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            musicUri = uri
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        projectPrefs = getSharedPreferences("chatwork_video_editor_project", MODE_PRIVATE)
        importedClips = restoreProject()
        selectedClipId = projectPrefs.getString("selected", null)?.takeIf { id -> importedClips.any { it.id == id } } ?: importedClips.firstOrNull()?.id
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        setContent {
            LaunchedEffect(importedClips, selectedClipId, playbackRate, audioVolume, titleOverlay, filterStyle, rotationDegrees, exportHeight, cropToFill, outputRatio, musicUri, musicVolume, captionCues, captionStyle) { saveProject() }
            val bg = if (dark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
            val surface = if (dark) Color(0xFF191D23) else Color.White
            val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
            val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF65665F)
            val accent = Color(0xFFE4572E)
            val clip = importedClips.firstOrNull { it.id == selectedClipId }
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = accent, background = bg, surface = surface)
                else lightColorScheme(primary = accent, background = bg, surface = surface)) {
                Column(Modifier.fillMaxSize().background(bg).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { finish() }) { Text("‹ Back", color = ink) }
                        Text("AWK Studio", color = ink, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        Text("${importedClips.size} clips", color = muted, style = MaterialTheme.typography.labelMedium)
                    }

                    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), shape = RoundedCornerShape(18.dp)) {
                        Box(Modifier.fillMaxWidth().height(210.dp), contentAlignment = Alignment.Center) {
                            if (clip == null) {
                                Text("Import videos to start", color = Color.White)
                            } else {
                                key(clip.id) {
                                    AndroidView(
                                        factory = { context ->
                                            VideoView(context).apply {
                                                setVideoURI(clip.uri)
                                                setOnPreparedListener { player ->
                                                    player.isLooping = true
                                                    player.seekTo(clip.trimStartMs.toInt())
                                                    start()
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                if (captionCues.isNotEmpty()) {
                                    Text(
                                        captionCues.firstOrNull()?.text.orEmpty(),
                                        color = Color.White,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                                    )
                                }
                                if (titleOverlay.isNotBlank()) {
                                    Text(
                                        titleOverlay,
                                        color = Color.White,
                                        style = MaterialTheme.typography.headlineSmall,
                                        modifier = Modifier.align(Alignment.TopCenter).padding(12.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { undoEdit() }, enabled = undoHistory.isNotEmpty()) { Text("↶ Undo") }
                        OutlinedButton(onClick = { redoEdit() }, enabled = redoHistory.isNotEmpty()) { Text("↷ Redo") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { openVideos.launch(arrayOf("video/*")) }, modifier = Modifier.weight(1f)) {
                            Text(if (importedClips.isEmpty()) "＋ Add videos" else "＋ Add clips")
                        }
                        OutlinedButton(onClick = { splitSelectedClip() }, enabled = clip != null && clip.selectedDurationMs >= 500L) { Text("Split") }
                        OutlinedButton(onClick = {
                            clip?.let {
                                val index = importedClips.indexOf(it)
                                if (index > 0) {
                                    recordUndo()
                                    val reordered = importedClips.toMutableList()
                                    reordered.removeAt(index)
                                    reordered.add(index - 1, it)
                                    importedClips = reordered
                                }
                            }
                        }, enabled = clip != null) { Text("←") }
                    }

                    OutlinedButton(
                        onClick = { createAutoEditPlan() },
                        enabled = clip != null && !isAutoCutting && !isTranscribing && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isAutoCutting) "Analyzing clips…" else "✨ Create AI Auto Edit plan") }
                    pendingAutoEditPlan?.let { plan ->
                        val source = importedClips.firstOrNull { it.id == plan.sourceClipId }
                        if (source != null) {
                            Card(colors = CardDefaults.cardColors(containerColor = surface), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("AUTO EDIT · REVIEW BEFORE APPLY", color = ink, style = MaterialTheme.typography.labelMedium)
                                    Text("${plan.keepRangesMs.size} keep sections · ${formatTime(plan.keepRangesMs.sumOf { it.second - it.first })} kept · ${formatTime(plan.removedDurationMs)} removed", color = muted, style = MaterialTheme.typography.bodySmall)
                                    Text("Cuts are based on local audio-energy analysis. Review the timeline after applying; captions may need regeneration.", color = muted, style = MaterialTheme.typography.bodySmall)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = { applyAutoEditPlan(plan) }, modifier = Modifier.weight(1f)) { Text("Apply to timeline") }
                                        TextButton(onClick = { pendingAutoEditPlan = null }) { Text("Discard") }
                                    }
                                }
                            }
                        } else pendingAutoEditPlan = null
                    }
                    Text("TIMELINE", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 10.dp, bottom = 5.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        importedClips.forEachIndexed { index, item ->
                            Surface(
                                color = if (item.id == selectedClipId) accent.copy(alpha = 0.22f) else surface,
                                shape = RoundedCornerShape(12.dp),
                                border = if (item.id == selectedClipId) androidx.compose.foundation.BorderStroke(1.dp, accent) else null,
                                modifier = Modifier.width(142.dp).clickable { selectedClipId = item.id }
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text("${index + 1}. ${item.name}", color = ink, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                                    Text(formatTime(item.selectedDurationMs), color = muted, style = MaterialTheme.typography.labelSmall)
                                    TextButton(onClick = {
                                        recordUndo()
                                        importedClips = importedClips.filterNot { it.id == item.id }
                                        if (selectedClipId == item.id) selectedClipId = importedClips.firstOrNull()?.id
                                    }, contentPadding = PaddingValues(0.dp)) { Text("Remove", color = accent) }
                                }
                            }
                        }
                    }

                    if (clip != null) {
                        Spacer(Modifier.height(8.dp))
                        Text("TRIM · ${clip.name}", color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text("Start: ${formatTime(clip.trimStartMs)}", color = muted, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = clip.trimStartMs.toFloat(),
                            onValueChange = { value ->
                                val start = value.toLong().coerceAtMost(clip.trimEndMs - 250L).coerceAtLeast(0L)
                                importedClips = importedClips.map { if (it.id == clip.id) it.copy(trimStartMs = start) else it }
                            },
                            valueRange = 0f..clip.durationMs.toFloat().coerceAtLeast(1f)
                        )
                        Text("End: ${formatTime(clip.trimEndMs)} · Original: ${formatTime(clip.durationMs)}", color = muted, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = clip.trimEndMs.toFloat(),
                            onValueChange = { value ->
                                val end = value.toLong().coerceAtLeast(clip.trimStartMs + 250L).coerceAtMost(clip.durationMs)
                                importedClips = importedClips.map { if (it.id == clip.id) it.copy(trimEndMs = end) else it }
                            },
                            valueRange = 1f..clip.durationMs.toFloat().coerceAtLeast(1f)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Speed", color = ink, modifier = Modifier.width(60.dp))
                        listOf(0.5f, 1f, 1.5f, 2f).forEach { speed ->
                            FilterChip(selected = playbackRate == speed, onClick = { playbackRate = speed }, label = { Text("${speed}x") })
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Volume", color = ink, modifier = Modifier.width(60.dp))
                        Slider(value = audioVolume, onValueChange = { audioVolume = it }, modifier = Modifier.weight(1f))
                        Text("${(audioVolume * 100).toInt()}%", color = muted, style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Rotate", color = ink, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { rotationDegrees = (rotationDegrees + 90) % 360 }) { Text("↻ 90° · ${rotationDegrees}°") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Export resolution", color = ink, modifier = Modifier.weight(1f))
                        listOf(480, 720, 1080).forEach { height ->
                            FilterChip(selected = exportHeight == height, onClick = { exportHeight = height }, label = { Text("${height}p") })
                            Spacer(Modifier.width(4.dp))
                        }
                    }
                    Text("REFRAME", color = muted, style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("Source", "9:16", "1:1", "4:5", "16:9").forEach { ratio ->
                            FilterChip(selected = outputRatio == ratio, onClick = { outputRatio = ratio }, label = { Text(ratio) })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Frame fit · Crop to fill", color = ink, modifier = Modifier.weight(1f))
                        Switch(checked = cropToFill, onCheckedChange = { cropToFill = it })
                    }
                    Text("MUSIC BED", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { openMusic.launch(arrayOf("audio/*")) }) { Text(if (musicUri == null) "＋ Add music" else "Change music") }
                        Text(if (musicUri == null) "No track" else (musicUri?.lastPathSegment ?: "Track added").take(22), color = muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1)
                        if (musicUri != null) TextButton(onClick = { musicUri = null }) { Text("Remove") }
                    }
                    if (musicUri != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Music level", color = ink, modifier = Modifier.width(90.dp))
                            Slider(value = musicVolume, onValueChange = { musicVolume = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                            Text("${(musicVolume * 100).toInt()}%", color = muted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text("FILTERS", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Original", "Contrast", "B&W", "Negative").forEach { filter ->
                            FilterChip(selected = filterStyle == filter, onClick = { filterStyle = filter }, label = { Text(filter) })
                        }
                    }
                    OutlinedButton(
                        onClick = { removeLongSilencesFromSelectedClip() },
                        enabled = clip != null && !isAutoCutting && !isTranscribing && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isAutoCutting) "Analyzing speech and silence…" else "✂ Remove long silences (local)") }
                    Text("Auto-cut uses audio energy and keeps a short breath around speech.", color = muted, style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(
                        onClick = { removeDetectedFillerWords() },
                        enabled = clip != null && captionCues.isNotEmpty() && !isAutoCutting && !isTranscribing && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("✂ Cut detected filler words from captions") }
                    Text("Uses caption timestamps for a conservative filler-word list (um, uh, hmm, matlab). Review the timeline; Undo restores cuts. Repeated-take detection remains separate.", color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("WHISPER AUTO CAPTIONS · ON-DEVICE", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("auto" to "Auto", "hi" to "Hindi", "en" to "English", "gu" to "Gujarati").forEach { (code, label) ->
                            FilterChip(selected = captionLanguage == code, onClick = { captionLanguage = code }, label = { Text(label) })
                        }
                    }
                    Button(
                        onClick = { generateWhisperCaptions() },
                        enabled = clip != null && !isTranscribing && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(when {
                            isTranscribing && whisperDownloadProgress > 0f -> "Downloading Whisper model ${(whisperDownloadProgress * 100).toInt()}%"
                            isTranscribing -> "Transcribing selected clip…"
                            else -> "✨ Generate captions from speech"
                        })
                    }
                    if (isTranscribing && whisperDownloadProgress > 0f) {
                        LinearProgressIndicator(progress = { whisperDownloadProgress }, modifier = Modifier.fillMaxWidth())
                    }
                    Text("Offline model download is about 142 MB. Word timing is estimated inside Whisper speech segments; exact forced alignment is a separate pending step.", color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("CAPTION STYLE", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Classic", "Creator", "Minimal").forEach { style ->
                            FilterChip(selected = captionStyle == style, onClick = { captionStyle = style }, label = { Text(style) })
                        }
                    }
                    Text("TIMED CAPTIONS", color = muted, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = captionStart, onValueChange = { captionStart = it.filter(Char::isDigit).take(5) }, label = { Text("Start s") }, modifier = Modifier.weight(0.7f), singleLine = true)
                        OutlinedTextField(value = captionEnd, onValueChange = { captionEnd = it.filter(Char::isDigit).take(5) }, label = { Text("End s") }, modifier = Modifier.weight(0.7f), singleLine = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = captionDraft, onValueChange = { captionDraft = it }, label = { Text("Hindi / Hinglish caption") }, modifier = Modifier.weight(1f), singleLine = true)
                        Button(onClick = {
                            val s = captionStart.toLongOrNull() ?: 0L
                            val e = captionEnd.toLongOrNull() ?: 0L
                            if (captionDraft.isNotBlank() && e > s) {
                                recordUndo()
                                captionCues = captionCues + CaptionCue(s * 1000L, e * 1000L, captionDraft.trim())
                                captionDraft = ""
                            }
                        }, enabled = captionDraft.isNotBlank() && (captionEnd.toLongOrNull() ?: 0L) > (captionStart.toLongOrNull() ?: 0L)) { Text("Add") }
                    }
                    captionCues.forEachIndexed { index, cue ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${cue.startMs / 1000}s–${cue.endMs / 1000}s  ${cue.text}", color = ink, maxLines = 1, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                            TextButton(onClick = { recordUndo(); captionCues = captionCues.filterIndexed { i, _ -> i != index } }) { Text("×") }
                        }
                    }
                    OutlinedTextField(
                        value = titleOverlay,
                        onValueChange = { titleOverlay = it },
                        label = { Text("Text overlay") },
                        placeholder = { Text("Add a title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { if (importedClips.isNotEmpty()) exportTimeline(importedClips) },
                        enabled = importedClips.isNotEmpty() && !isExporting,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isExporting) "Rendering…" else "Export full timeline · MP4") }
                    if (exportStatus.isNotBlank()) Text(exportStatus, color = muted, style = MaterialTheme.typography.labelSmall)
                    Text("Local edit workspace · source videos stay on this device", color = muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp, bottom = 4.dp))
                }
            }
        }
    }

    /**
     * Builds a non-destructive edit decision list from local speech-region analysis.
     * No timeline changes occur until the user explicitly applies the reviewed plan.
     */
    private fun createAutoEditPlan() {
        val clip = importedClips.firstOrNull { it.id == selectedClipId } ?: return
        if (isAutoCutting) return
        isAutoCutting = true
        pendingAutoEditPlan = null
        exportStatus = "Analyzing audio and preparing an editable cut plan…"
        lifecycleScope.launch {
            val wav = File(cacheDir, "awk-auto-edit-${UUID.randomUUID()}.wav")
            try {
                val regions = withContext(Dispatchers.IO) {
                    AwkAudioTranscoder.videoAudioToWhisperWav(this@ChatWorkVideoEditorActivity, clip.uri, clip.trimStartMs, clip.trimEndMs, wav)
                    AwkAudioTranscoder.detectSpeechRegions(wav, thresholdDb = -42f)
                }
                val ranges = regions.mapNotNull { region ->
                    val start = region.first.coerceIn(0L, clip.selectedDurationMs)
                    val end = region.second.coerceIn(0L, clip.selectedDurationMs)
                    if (end - start >= 250L) start to end else null
                }.sortedBy { it.first }
                val merged = mutableListOf<Pair<Long, Long>>()
                ranges.forEach { range ->
                    val previous = merged.lastOrNull()
                    if (previous != null && range.first <= previous.second + 120L) {
                        merged[merged.lastIndex] = previous.first to maxOf(previous.second, range.second)
                    } else merged.add(range)
                }
                val keptMs = merged.sumOf { it.second - it.first }
                if (merged.isEmpty() || keptMs < 250L) {
                    exportStatus = "No reliable speech sections found. No edits were made."
                } else {
                    pendingAutoEditPlan = AutoEditPlan(
                        sourceClipId = clip.id,
                        keepRangesMs = merged,
                        removedDurationMs = (clip.selectedDurationMs - keptMs).coerceAtLeast(0L)
                    )
                    exportStatus = "Auto Edit plan is ready. Review the proposed cuts before applying."
                }
            } catch (failure: Throwable) {
                exportStatus = "Auto Edit analysis failed: " + (failure.message ?: "unknown audio error")
            } finally {
                wav.delete()
                isAutoCutting = false
            }
        }
    }

    private fun applyAutoEditPlan(plan: AutoEditPlan) {
        val clipIndex = importedClips.indexOfFirst { it.id == plan.sourceClipId }
        if (clipIndex < 0) {
            pendingAutoEditPlan = null
            exportStatus = "The source clip is no longer on the timeline. Plan discarded."
            return
        }
        val source = importedClips[clipIndex]
        val pieces = plan.keepRangesMs.mapIndexedNotNull { index, range ->
            val start = (source.trimStartMs + range.first).coerceIn(source.trimStartMs, source.trimEndMs)
            val end = (source.trimStartMs + range.second).coerceIn(start, source.trimEndMs)
            if (end - start < 250L) null else source.copy(
                id = UUID.randomUUID().toString(),
                name = "${source.name} · Auto ${index + 1}",
                trimStartMs = start,
                trimEndMs = end
            )
        }
        if (pieces.isEmpty()) {
            pendingAutoEditPlan = null
            exportStatus = "The proposed sections were too short. Timeline unchanged."
            return
        }
        recordUndo()
        importedClips = importedClips.toMutableList().apply {
            removeAt(clipIndex)
            addAll(clipIndex, pieces)
        }
        selectedClipId = pieces.first().id
        pendingAutoEditPlan = null
        exportStatus = "Applied ${pieces.size} Auto Edit sections. Undo is available; regenerate captions if needed."
    }

    private fun removeLongSilencesFromSelectedClip() {
        val clip = importedClips.firstOrNull { it.id == selectedClipId } ?: return
        if (isAutoCutting) return
        isAutoCutting = true
        exportStatus = "Analyzing selected clip audio locally…"
        lifecycleScope.launch {
            val wav = File(cacheDir, "awk-autocut-${UUID.randomUUID()}.wav")
            try {
                val regions = withContext(Dispatchers.IO) {
                    AwkAudioTranscoder.videoAudioToWhisperWav(this@ChatWorkVideoEditorActivity, clip.uri, clip.trimStartMs, clip.trimEndMs, wav)
                    AwkAudioTranscoder.detectSpeechRegions(wav, thresholdDb = -42f)
                }
                if (regions.isEmpty()) {
                    exportStatus = "No clear speech regions found. Try a quieter threshold or check the clip audio."
                } else {
                    val pieces = regions.mapIndexedNotNull { index, region ->
                        val start = (clip.trimStartMs + region.first).coerceAtMost(clip.trimEndMs)
                        val end = (clip.trimStartMs + region.second).coerceAtMost(clip.trimEndMs)
                        if (end - start < 250L) null else clip.copy(
                            id = UUID.randomUUID().toString(),
                            name = if (regions.size == 1) clip.name else "${clip.name} · ${index + 1}",
                            trimStartMs = start,
                            trimEndMs = end
                        )
                    }
                    if (pieces.isEmpty()) {
                        exportStatus = "Speech sections were too short to keep safely."
                    } else {
                        val index = importedClips.indexOfFirst { it.id == clip.id }
                        recordUndo()
                        importedClips = importedClips.toMutableList().apply {
                            removeAt(index)
                            addAll(index, pieces)
                        }
                        selectedClipId = pieces.first().id
                        exportStatus = "Auto-cut kept ${pieces.size} speech section(s). Review the timeline; re-generate captions after cutting."
                    }
                }
            } catch (failure: Throwable) {
                exportStatus = "Auto-cut failed: " + (failure.message ?: "unknown audio error")
            } finally {
                wav.delete()
                isAutoCutting = false
            }
        }
    }

    /**
     * Removes only conservative filler tokens already present in the caption track.
     * Caption word times are estimated; this edit is reversible and must be reviewed.
     */
    private fun removeDetectedFillerWords() {
        val clip = importedClips.firstOrNull { it.id == selectedClipId } ?: return
        val clipIndex = importedClips.indexOfFirst { it.id == clip.id }
        if (clipIndex < 0) return
        val timelineOffset = importedClips.take(clipIndex).sumOf { it.selectedDurationMs }
        val fillers = setOf("um", "uh", "erm", "hmm", "umm", "uhh", "मतलब", "matlab")
        val cuts = captionCues.mapNotNull { cue ->
            val token = cue.text.lowercase().trim().trim(',', '.', '!', '?', ':', ';', '"', '(', ')', '[', ']')
            if (token !in fillers) null else {
                val localStart = (cue.startMs - timelineOffset - 90L).coerceAtLeast(0L)
                val localEnd = (cue.endMs - timelineOffset + 90L).coerceAtMost(clip.selectedDurationMs)
                if (localEnd > localStart) localStart to localEnd else null
            }
        }.sortedBy { it.first }
        if (cuts.isEmpty()) {
            exportStatus = "No supported filler words found in this clip's captions."
            return
        }
        val merged = mutableListOf<Pair<Long, Long>>()
        cuts.forEach { cut ->
            val last = merged.lastOrNull()
            if (last != null && cut.first <= last.second + 80L) {
                merged[merged.lastIndex] = last.first to maxOf(last.second, cut.second)
            } else merged.add(cut)
        }
        val kept = mutableListOf<Pair<Long, Long>>()
        var cursor = 0L
        merged.forEach { cut ->
            if (cut.first - cursor >= 180L) kept.add(cursor to cut.first)
            cursor = maxOf(cursor, cut.second)
        }
        if (clip.selectedDurationMs - cursor >= 180L) kept.add(cursor to clip.selectedDurationMs)
        val pieces = kept.mapIndexed { index, range ->
            clip.copy(
                id = UUID.randomUUID().toString(),
                name = if (kept.size == 1) clip.name else "\${clip.name} · keep \${index + 1}",
                trimStartMs = (clip.trimStartMs + range.first).coerceAtMost(clip.trimEndMs),
                trimEndMs = (clip.trimStartMs + range.second).coerceAtMost(clip.trimEndMs)
            )
        }.filter { it.selectedDurationMs >= 180L }
        if (pieces.isEmpty()) {
            exportStatus = "Filler cuts would remove too much of this clip; nothing changed."
            return
        }
        recordUndo()
        importedClips = importedClips.toMutableList().apply {
            removeAt(clipIndex)
            addAll(clipIndex, pieces)
        }
        selectedClipId = pieces.first().id
        exportStatus = "Cut \${merged.size} filler interval(s). Review the timeline; Undo is available."
    }

    private fun whisperModelFile(): File {
        val directory = getExternalFilesDir("models") ?: File(filesDir, "models")
        return File(directory, "ggml-base.bin")
    }

    private fun generateWhisperCaptions() {
        val clip = importedClips.firstOrNull { it.id == selectedClipId } ?: return
        if (isTranscribing) return
        isTranscribing = true
        whisperDownloadProgress = 0f
        exportStatus = "Preparing offline Whisper transcription…"
        lifecycleScope.launch {
            val wav = File(cacheDir, "awk-whisper-${UUID.randomUUID()}.wav")
            var loadedModel: dev.ffmpegkit.whisper.WhisperModel? = null
            try {
                val modelFile = whisperModelFile()
                if (!modelFile.isFile || modelFile.length() < 100_000_000L) {
                    exportStatus = "Downloading multilingual Whisper base model…"
                    withContext(Dispatchers.IO) {
                        modelFile.parentFile?.mkdirs()
                        val partial = File(modelFile.parentFile, modelFile.name + ".part")
                        partial.delete()
                        val connection = (URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 30_000
                            readTimeout = 180_000
                            instanceFollowRedirects = true
                        }
                        try {
                            connection.inputStream.use { input ->
                                partial.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(256 * 1024)
                                    var total = 0L
                                    val expected = connection.contentLengthLong
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        output.write(buffer, 0, count)
                                        total += count
                                        if (expected > 0L) {
                                            val progress = (total.toFloat() / expected).coerceIn(0f, 1f)
                                            withContext(Dispatchers.Main) { whisperDownloadProgress = progress }
                                        }
                                    }
                                }
                            }
                            check(partial.length() >= 100_000_000L) { "Whisper model download is incomplete." }
                            if (modelFile.exists()) modelFile.delete()
                            check(partial.renameTo(modelFile)) { "Could not install Whisper model file." }
                        } catch (failure: Throwable) {
                            partial.delete()
                            throw failure
                        } finally {
                            connection.disconnect()
                        }
                    }
                }
                whisperDownloadProgress = 0f
                exportStatus = "Extracting audio from ${clip.name}…"
                withContext(Dispatchers.IO) {
                    AwkAudioTranscoder.videoAudioToWhisperWav(this@ChatWorkVideoEditorActivity, clip.uri, clip.trimStartMs, clip.trimEndMs, wav)
                }
                exportStatus = "Whisper is transcribing locally…"
                val model = Whisper.loadModel(this@ChatWorkVideoEditorActivity, modelFile.absolutePath)
                loadedModel = model
                val result = Whisper.transcribe(
                    model,
                    wav.absolutePath,
                    WhisperConfig(language = captionLanguage, threads = 2, printTimestamps = true)
                )
                val clipIndex = importedClips.indexOfFirst { it.id == clip.id }.coerceAtLeast(0)
                val timelineOffset = importedClips.take(clipIndex).sumOf { it.selectedDurationMs }
                val generated = result.segments.flatMap { segment ->
                    val words = segment.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    if (words.isEmpty()) emptyList() else {
                        val duration = (segment.endMs - segment.startMs).coerceAtLeast(words.size.toLong())
                        val totalWeight = words.sumOf { it.length.coerceAtLeast(1) }.toFloat()
                        var cursor = segment.startMs
                        var consumedWeight = 0f
                        words.mapIndexed { index, word ->
                            val start = cursor
                            consumedWeight += word.length.coerceAtLeast(1)
                            val end = if (index == words.lastIndex) segment.endMs else
                                segment.startMs + (duration * consumedWeight / totalWeight).toLong()
                            cursor = end
                            CaptionCue(timelineOffset + start, timelineOffset + end.coerceAtLeast(start + 1L), word)
                        }
                    }
                }
                if (generated.isNotEmpty()) {
                    recordUndo()
                    captionCues = captionCues + generated
                    exportStatus = "Added ${generated.size} timed caption words · Whisper ${result.processingTimeMs} ms · review timing before export."
                } else {
                    exportStatus = "Whisper returned no speech segments for this clip."
                }
            } catch (failure: Throwable) {
                exportStatus = "Auto captions failed: " + (failure.message ?: "unknown error")
            } finally {
                loadedModel?.let { runCatching { Whisper.releaseModel(it) } }
                wav.delete()
                isTranscribing = false
                whisperDownloadProgress = 0f
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun exportTimeline(clips: List<EditorClip>) {
        if (isExporting || clips.isEmpty()) return
        isExporting = true
        exportStatus = "Preparing " + clips.size + "-clip timeline render…"
        val output = File(cacheDir, "chatwork-render-" + UUID.randomUUID() + ".mp4")
        val editedItems = clips.map { clip ->
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(clip.trimStartMs)
                .setEndPositionMs(clip.trimEndMs)
                .build()
            val mediaItem = MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(clipping).build()
            val speedProvider = object : SpeedProvider {
                override fun getSpeed(timeUs: Long): Float = playbackRate
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            }
            val sourceAudioGain = ChannelMixingAudioProcessor().apply {
                putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(audioVolume)))
                putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(audioVolume, 0f, 0f, audioVolume)))
            }
            EditedMediaItem.Builder(mediaItem)
                .setSpeed(speedProvider)
                .setEffects(Effects(listOf(sourceAudioGain), emptyList()))
                .build()
        }
        val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(editedItems)
        val compositionSequences = mutableListOf(sequence)
        musicUri?.let { trackUri ->
            val totalTimelineMs = clips.sumOf { it.selectedDurationMs }.coerceAtLeast(1000L)
            val musicClip = MediaItem.Builder().setUri(trackUri)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(totalTimelineMs).build())
                .build()
            val musicProcessor = ChannelMixingAudioProcessor().apply {
                putChannelMixingMatrix(ChannelMixingMatrix(1, 1, floatArrayOf(musicVolume)))
                putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(musicVolume, 0f, 0f, musicVolume)))
            }
            val musicItem = EditedMediaItem.Builder(musicClip)
                .setEffects(Effects(listOf(musicProcessor), emptyList()))
                .build()
            compositionSequences.add(
                EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
                    .addItem(musicItem)
                    .setIsLooping(true)
                    .build()
            )
        }
        val videoEffects = when (filterStyle) {
            "Contrast" -> listOf(Contrast(0.25f))
            "B&W" -> listOf(RgbFilter.createGrayscaleFilter())
            "Negative" -> listOf(RgbFilter.createInvertedFilter())
            else -> emptyList()
        }.toMutableList<androidx.media3.common.Effect>()
        val targetRatio = when (outputRatio) {
            "9:16" -> 9f / 16f
            "1:1" -> 1f
            "4:5" -> 4f / 5f
            "16:9" -> 16f / 9f
            else -> 0f
        }
        if (targetRatio > 0f) {
            videoEffects.add(Presentation.createForAspectRatio(
                targetRatio,
                if (cropToFill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT
            ))
        } else {
            videoEffects.add(Presentation.createForHeight(exportHeight))
        }
        if (rotationDegrees != 0) {
            videoEffects.add(ScaleAndRotateTransformation.Builder().setRotationDegrees(rotationDegrees.toFloat()).build())
        }
        if (captionCues.isNotEmpty()) {
            val timedCaptionOverlay = object : TextOverlay() {
                override fun getText(presentationTimeUs: Long): SpannableString {
                    val timeMs = presentationTimeUs / 1000L
                    val active = captionCues.firstOrNull { timeMs >= it.startMs && timeMs < it.endMs }?.text ?: " "
                    return SpannableString(active).apply {
                        if (isNotEmpty() && isNotBlank()) {
                            when (captionStyle) {
                                "Creator" -> {
                                    setSpan(ForegroundColorSpan(AndroidColor.BLACK), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    setSpan(BackgroundColorSpan(AndroidColor.rgb(255, 224, 70)), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                                "Minimal" -> setSpan(ForegroundColorSpan(AndroidColor.WHITE), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                else -> {
                                    setSpan(ForegroundColorSpan(AndroidColor.WHITE), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                    setSpan(BackgroundColorSpan(AndroidColor.argb(190, 0, 0, 0)), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                }
                            }
                            setSpan(StyleSpan(Typeface.BOLD), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
            }
            videoEffects.add(OverlayEffect(listOf(timedCaptionOverlay)))
        }
        if (titleOverlay.isNotBlank()) {
            val styledTitle = SpannableString(titleOverlay).apply {
                setSpan(ForegroundColorSpan(AndroidColor.WHITE), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            videoEffects.add(OverlayEffect(listOf(TextOverlay.createStaticTextOverlay(styledTitle))))
        }
        val composition = Composition.Builder(compositionSequences)
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, result: ExportResult) {
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Video.Media.DISPLAY_NAME, "ChatWork_Edit_" + System.currentTimeMillis() + ".mp4")
                        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                        if (Build.VERSION.SDK_INT >= 29) {
                            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ChatWork")
                            put(MediaStore.Video.Media.IS_PENDING, 1)
                        }
                    }
                    val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    val savedUri = contentResolver.insert(collection, values) ?: error("Could not create Gallery file")
                    try {
                        contentResolver.openOutputStream(savedUri)?.use { outputStream -> output.inputStream().use { input -> input.copyTo(outputStream) } } ?: error("Could not write Gallery file")
                        if (Build.VERSION.SDK_INT >= 29) contentResolver.update(savedUri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                    } catch (failure: Throwable) {
                        contentResolver.delete(savedUri, null, null)
                        throw failure
                    }
                    exportStatus = "Full timeline rendered · Movies/ChatWork"
                } catch (failure: Throwable) {
                    exportStatus = "Gallery save failed: " + (failure.message ?: "unknown error")
                } finally {
                    output.delete(); activeTransformer = null; isExporting = false
                }
            }
            override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                exportStatus = "Render failed: " + (exception.message ?: "unsupported media or codec error")
                output.delete(); activeTransformer = null; isExporting = false
            }
        }
        try {
            val transformer = Transformer.Builder(this).addListener(listener).build()
            activeTransformer = transformer
            transformer.start(composition, output.absolutePath)
        } catch (failure: Throwable) {
            output.delete(); activeTransformer = null; isExporting = false
            exportStatus = "Could not start render: " + (failure.message ?: "unknown error")
        }
    }
    private fun splitSelectedClip() {
        val clip = importedClips.firstOrNull { it.id == selectedClipId } ?: return
        val midpoint = clip.trimStartMs + clip.selectedDurationMs / 2L
        if (midpoint - clip.trimStartMs < 250L || clip.trimEndMs - midpoint < 250L) return
        recordUndo()
        val first = clip.copy(trimEndMs = midpoint)
        val second = clip.copy(id = UUID.randomUUID().toString(), name = clip.name + " (2)", trimStartMs = midpoint)
        val index = importedClips.indexOf(clip)
        importedClips = importedClips.toMutableList().apply { this[index] = first; add(index + 1, second) }
        selectedClipId = second.id
    }


    private fun currentSnapshot() = EditorSnapshot(
        importedClips.toList(), selectedClipId, playbackRate, audioVolume, titleOverlay,
        filterStyle, rotationDegrees, exportHeight, cropToFill, outputRatio, musicUri?.toString(), musicVolume, captionCues.toList(), captionStyle
    )

    private fun recordUndo() {
        undoHistory.add(currentSnapshot())
        if (undoHistory.size > 30) undoHistory.removeAt(0)
        redoHistory.clear()
    }

    private fun applySnapshot(snapshot: EditorSnapshot) {
        importedClips = snapshot.clips
        selectedClipId = snapshot.selectedClipId
        playbackRate = snapshot.speed
        audioVolume = snapshot.volume
        titleOverlay = snapshot.title
        filterStyle = snapshot.filter
        rotationDegrees = snapshot.rotation
        exportHeight = snapshot.exportHeight
        cropToFill = snapshot.cropToFill
        outputRatio = snapshot.outputRatio
        musicUri = snapshot.musicUri?.let(Uri::parse)
        musicVolume = snapshot.musicVolume
        captionCues = snapshot.captions
        captionStyle = snapshot.captionStyle
    }

    private fun undoEdit() {
        if (undoHistory.isEmpty()) return
        redoHistory.add(currentSnapshot())
        applySnapshot(undoHistory.removeAt(undoHistory.lastIndex))
    }

    private fun redoEdit() {
        if (redoHistory.isEmpty()) return
        undoHistory.add(currentSnapshot())
        applySnapshot(redoHistory.removeAt(redoHistory.lastIndex))
    }

    private fun saveProject() {
        if (!::projectPrefs.isInitialized) return
        val clips = JSONArray()
        importedClips.forEach { clip -> clips.put(JSONObject().apply {
            put("id", clip.id); put("uri", clip.uri.toString()); put("name", clip.name)
            put("duration", clip.durationMs); put("start", clip.trimStartMs); put("end", clip.trimEndMs)
        }) }
        projectPrefs.edit().putString("clips", clips.toString()).putString("selected", selectedClipId)
            .putFloat("speed", playbackRate).putFloat("volume", audioVolume).putString("overlay", titleOverlay).putString("filter", filterStyle).putInt("rotation", rotationDegrees).putInt("exportHeight", exportHeight).putBoolean("cropToFill", cropToFill).putString("outputRatio", outputRatio).putString("musicUri", musicUri?.toString()).putFloat("musicVolume", musicVolume).putString("captions", JSONArray().apply { captionCues.forEach { put(JSONObject().put("start", it.startMs).put("end", it.endMs).put("text", it.text)) } }.toString())
            .putString("captionStyle", captionStyle).apply()
    }

    private fun restoreProject(): List<EditorClip> = runCatching {
        val clips = JSONArray(projectPrefs.getString("clips", "[]"))
        buildList { for (index in 0 until clips.length()) {
            val item = clips.getJSONObject(index)
            add(EditorClip(id = item.getString("id"), uri = Uri.parse(item.getString("uri")),
                name = item.getString("name"), durationMs = item.getLong("duration"),
                trimStartMs = item.getLong("start"), trimEndMs = item.getLong("end")))
        } }
    }.getOrDefault(emptyList()).also {
        playbackRate = projectPrefs.getFloat("speed", 1f)
        audioVolume = projectPrefs.getFloat("volume", 1f)
        titleOverlay = projectPrefs.getString("overlay", "") ?: ""
        filterStyle = projectPrefs.getString("filter", "Original") ?: "Original"
        rotationDegrees = projectPrefs.getInt("rotation", 0)
        exportHeight = projectPrefs.getInt("exportHeight", 720)
        cropToFill = projectPrefs.getBoolean("cropToFill", false)
        outputRatio = projectPrefs.getString("outputRatio", "Source") ?: "Source"
        musicUri = projectPrefs.getString("musicUri", null)?.let(Uri::parse)
        musicVolume = projectPrefs.getFloat("musicVolume", 0.13f)
        captionCues = runCatching { val arr = JSONArray(projectPrefs.getString("captions", "[]")); buildList { for (i in 0 until arr.length()) { val cue = arr.getJSONObject(i); add(CaptionCue(cue.getLong("start"), cue.getLong("end"), cue.getString("text"))) } } }.getOrDefault(emptyList())
        captionStyle = projectPrefs.getString("captionStyle", "Classic") ?: "Classic"
    }
    private fun formatTime(ms: Long): String {
        val seconds = (ms / 1000L).coerceAtLeast(0L)
        return "%d:%02d".format(seconds / 60L, seconds % 60L)
    }
}

package com.worklyindia.aivoice

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * ChatWork mobile video editor entry point.
 * First milestone: local media import and preview. Editing/export tools are added
 * incrementally so the editor never advertises actions that are not implemented.
 */
class ChatWorkVideoEditorActivity : ComponentActivity() {
    private var selectedVideo by mutableStateOf<Uri?>(null)
    private val openVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            runCatching { contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            selectedVideo = it
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)
        setContent {
            val bg = if (dark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
            val surface = if (dark) Color(0xFF171A1F) else Color.White
            val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
            val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF65665F)
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Color(0xFFE4572E), background = bg, surface = surface)
                else lightColorScheme(primary = Color(0xFFE4572E), background = bg, surface = surface)) {
                Column(Modifier.fillMaxSize().background(bg).padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { finish() }) { Text("‹ Back", color = ink) }
                        Text("Video Editor", color = ink, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { }) { Text("Export", color = muted) }
                    }
                    Spacer(Modifier.height(12.dp))
                    Card(colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                        Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                            val video = selectedVideo
                            if (video == null) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("▶", color = muted, style = MaterialTheme.typography.displayMedium)
                                    Text("Import a video to start editing", color = ink)
                                    Text("Your media stays on this device", color = muted, style = MaterialTheme.typography.bodySmall)
                                }
                            } else {
                                AndroidView(
                                    factory = { context -> VideoView(context).apply { setVideoURI(video); setOnPreparedListener { it.isLooping = true; start() } } },
                                    update = { it.setVideoURI(video) },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = { openVideo.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (selectedVideo == null) "Import video" else "Replace video")
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("EDITING TOOLS", color = muted, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.height(8.dp))
                    listOf("Trim & split", "Auto captions", "Audio & volume", "Text & stickers", "Transitions & effects", "Crop & aspect ratio").forEach { tool ->
                        Card(colors = CardDefaults.cardColors(containerColor = surface), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(tool, color = ink, modifier = Modifier.weight(1f))
                                Text("Coming next", color = muted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Mobile editor · Local media import preview", color = muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

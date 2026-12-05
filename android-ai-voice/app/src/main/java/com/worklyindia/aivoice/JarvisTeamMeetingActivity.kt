package com.worklyindia.aivoice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale

class JarvisTeamMeetingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val dark = androidx.compose.foundation.isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                TeamMeetingScreen(onBack = { finish() })
            }
        }
    }
}

@Composable
private fun TeamMeetingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val main = remember { Handler(Looper.getMainLooper()) }
    val providers = remember { JarvisApiStore.entries(context) }
    val config = remember { JarvisSettingsStore.read(context) }
    val ttsReady = remember { mutableStateOf(false) }
    val tts = remember {
        TextToSpeech(context) { status ->
            ttsReady.value = status == TextToSpeech.SUCCESS
            if (status == TextToSpeech.SUCCESS) {
                val locale = when (config.primaryLanguage) {
                    "gu" -> Locale("gu", "IN")
                    "en" -> Locale.US
                    else -> Locale("hi", "IN")
                }
                // Keep the system's closest installed voice; never silently claim a missing voice.
                runCatching { ttsLanguageResult = ttsLanguageResult }
                main.post { }
            }
        }
    }
    var inRoom by remember { mutableStateOf(false) }
    var topic by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Ready. Connect AI providers in JARVIS API Manager.") }
    var transcript by remember { mutableStateOf("") }
    var speaking by remember { mutableStateOf("") }
    var replies by remember { mutableStateOf(listOf<String>()) }
    var micPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        if (spoken.isNotBlank()) topic = spoken
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micPermission = granted
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, when (config.primaryLanguage) {
                    "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "hi-IN"
                })
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to your AI team")
            }
            runCatching { speechLauncher.launch(intent) }.onFailure { status = "Speech recognition is unavailable on this device." }
        }
    }
    val engine = remember(providers) {
        JarvisTeamMeetingEngine(providers, object : JarvisTeamMeetingEngine.Listener {
            override fun onStatus(message: String) { main.post { status = message; speaking = "" } }
            override fun onAgentStarted(agent: JarvisTeamMeetingEngine.Agent, providerLabel: String, model: String) {
                main.post { speaking = agent.name; status = agent.name + " is preparing its turn." }
            }
            override fun onAgentReply(agent: JarvisTeamMeetingEngine.Agent, providerLabel: String, model: String, reply: String) {
                main.post {
                    val line = agent.name + " (" + providerLabel + " · " + model + "): " + reply
                    transcript = (transcript + "\n" + line).takeLast(9000)
                    replies = (replies + line).takeLast(20)
                    speaking = agent.name
                    if (ttsReady.value) tts.speak(agent.name + ". " + reply, TextToSpeech.QUEUE_ADD, null, "meeting-" + agent.id + "-" + System.currentTimeMillis())
                }
            }
            override fun onAgentError(agent: JarvisTeamMeetingEngine.Agent, message: String) {
                main.post { replies = (replies + (agent.name + " unavailable: " + message)).takeLast(20); speaking = "" }
            }
            override fun onRoundFinished(completed: Int, total: Int) {
                main.post { speaking = ""; status = "Round finished: " + completed + " of " + total + " AI turns completed." }
            }
        })
    }
    DisposableEffect(engine, tts) {
        onDispose { engine.close(); tts.stop(); tts.shutdown() }
    }
    val roles = engine.agents
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") }
                Column(Modifier.weight(1f)) {
                    Text("Team audio meeting", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("JARVIS moderator · private room", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { inRoom = false; engine.stop(); tts.stop() }) { Icon(Icons.Default.CallEnd, contentDescription = "Leave meeting", tint = Color(0xFFE53935)) }
            }
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text(if (providers.isEmpty()) "NO AI PROVIDERS CONNECTED" else providers.take(6).size.toString() + " AI PROVIDER(S) AVAILABLE", color = Color(0xFF1A73E8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text(status, modifier = Modifier.padding(top = 6.dp), fontSize = 13.sp)
                    if (speaking.isNotBlank()) Text("🔊 " + speaking + " speaking", color = Color(0xFF188038), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Text("AI participants", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                item {
                    MeetingSeat("JARVIS", "Moderator · manages speaking turns", true, speaking == "JARVIS")
                }
                items(roles) { agent ->
                    val index = roles.indexOf(agent)
                    val connected = index < providers.size
                    MeetingSeat(agent.name, agent.role + if (connected) " · " + providers[index].provider.label else " · Add API provider", connected, speaking == agent.name)
                }
                item {
                    if (replies.isNotEmpty()) {
                        Text("Live transcript", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
                        replies.forEach { line ->
                            Text(line, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                            HorizontalDivider()
                        }
                    }
                }
            }
            OutlinedTextField(
                value = topic, onValueChange = { topic = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Say or type your message to the team") }, minLines = 1, maxLines = 3,
                trailingIcon = {
                    IconButton(onClick = {
                        if (micPermission) {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE, when (config.primaryLanguage) { "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "hi-IN" })
                            }
                            runCatching { speechLauncher.launch(intent) }.onFailure { status = "Speech recognition is unavailable." }
                        } else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }) { Icon(Icons.Default.Mic, contentDescription = "Speak") }
                }
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        try {
                            engine.startRound(topic, transcript)
                            transcript = (transcript + "\nYou: " + topic).takeLast(9000)
                            topic = ""
                            inRoom = true
                        } catch (error: Exception) { status = error.message ?: "Could not start the AI round." }
                    },
                    enabled = providers.isNotEmpty() && topic.isNotBlank() && speaking.isBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("Start AI discussion") }
                OutlinedButton(onClick = { engine.stop(); tts.stop(); speaking = "" }) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop")
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }
            Text("AI turns use the saved provider entries in order. Each response is spoken in sequence; unconfigured seats remain disconnected.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

@Composable
private fun MeetingSeat(name: String, role: String, connected: Boolean, speaking: Boolean) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(
        containerColor = if (speaking) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
    )) {
        Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(if (connected) Color(0xFF1A73E8) else Color.Gray, CircleShape), contentAlignment = Alignment.Center) {
                Text(name.take(1), color = Color.White, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(role, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (speaking) "Speaking" else if (connected) "Ready" else "Offline", fontSize = 11.sp,
                color = if (speaking) Color(0xFF188038) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

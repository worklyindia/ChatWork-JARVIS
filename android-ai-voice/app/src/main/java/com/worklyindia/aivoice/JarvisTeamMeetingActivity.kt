package com.worklyindia.aivoice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

private val RoomBg = Color(0xFF101116)
private val RoomTile = Color(0xFF252A36)
private val RoomBlue = Color(0xFF1769F5)
private val RoomGreen = Color(0xFF20C997)
private val RoomMuted = Color(0xFF9BA3B4)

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
    val main = remember { Handler(Looper.getMainLooper()) }
    val providers = remember { JarvisApiStore.entries(context) }
    val config = remember { JarvisSettingsStore.read(context) }
    val ttsReady = remember { mutableStateOf(false) }
    val tts = remember { TextToSpeech(context) { ttsReady.value = it == TextToSpeech.SUCCESS } }
    var topic by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Room is ready. Start a topic to bring your AI team in.") }
    var transcript by remember { mutableStateOf("") }
    var speaking by remember { mutableStateOf("") }
    var replies by remember { mutableStateOf(listOf<String>()) }
    var meetingStartedAt by remember { mutableStateOf<Long?>(null) }
    var elapsedSeconds by remember { mutableStateOf(0L) }
    var showInvite by remember { mutableStateOf(false) }
    var showPeople by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }
    var showTopicEntry by remember { mutableStateOf(false) }
    var micPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    LaunchedEffect(meetingStartedAt) {
        val startedAt = meetingStartedAt
        if (startedAt == null) {
            elapsedSeconds = 0L
        } else {
            while (true) {
                elapsedSeconds = ((SystemClock.elapsedRealtime() - startedAt) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { if (it.isNotBlank()) topic = it }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micPermission = granted
        if (granted) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, when (config.primaryLanguage) { "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "hi-IN" })
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to your AI team")
            }
            runCatching { speechLauncher.launch(intent) }.onFailure { status = "Speech recognition is unavailable." }
        }
    }
    val engine = remember(providers) {
        JarvisTeamMeetingEngine(providers, object : JarvisTeamMeetingEngine.Listener {
            override fun onStatus(message: String) { main.post { status = message; speaking = "" } }
            override fun onAgentStarted(agent: JarvisTeamMeetingEngine.Agent, providerLabel: String, model: String) {
                main.post { speaking = agent.name; status = agent.name + " is taking the floor." }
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
                main.post { speaking = ""; status = "Discussion round complete · " + completed + "/" + total + " AI turns." }
            }
        })
    }
    DisposableEffect(engine, tts) { onDispose { engine.close(); tts.stop(); tts.shutdown() } }

    val people = listOf(RoomPerson("JARVIS", "Room host · AI moderator", true, true)) +
        engine.agents.mapIndexed { index, agent ->
            RoomPerson(agent.name, agent.role, index < providers.size, index < providers.size)
        }
    val connected = people.count { it.online }

    Surface(Modifier.fillMaxSize(), color = RoomBg) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("AI Audio Room", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("JARVIS · private team room", color = RoomMuted, fontSize = 11.sp)
                }
                Row(Modifier.clip(CircleShape).background(Color(0xFF202A2B)).padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(RoomGreen, CircleShape))
                    Text(if (meetingStartedAt == null) "  READY" else "  LIVE  %02d:%02d".format(elapsedSeconds / 60L, elapsedSeconds % 60L), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { engine.stop(); tts.stop(); meetingStartedAt = null; onBack() }, modifier = Modifier.size(40.dp).background(Color(0xFFE44848), CircleShape)) {
                    Icon(Icons.Default.CallEnd, contentDescription = "Leave room", tint = Color.White)
                }
            }

            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF1B202B)).padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                RoomAvatar("AI", Color(0xFF8C65D9), 54)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("Startup Club", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Pitch Practice with AI specialists 🚀", color = RoomMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(connected.toString() + " connected · " + providers.size.coerceAtMost(6) + " AI provider(s)", color = RoomGreen, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
                IconButton(onClick = { showInvite = true }) { Icon(Icons.Default.PersonAdd, contentDescription = "Invite", tint = Color.White) }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("People in this room", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(connected.toString() + " people", color = RoomMuted, fontSize = 11.sp)
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                items(people) { person ->
                    AudioRoomPersonCard(person, speaking == person.name) { showPeople = true }
                }
            }

            if (speaking.isNotBlank() || replies.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B202B)).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(RoomGreen, CircleShape))
                    Text(if (speaking.isNotBlank()) "  " + speaking + " is speaking" else "  " + replies.size + " turns completed", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showChat = true }) { Text("Transcript", color = Color(0xFF78A9FF), fontSize = 11.sp) }
                }
            } else {
                Text(status, color = RoomMuted, fontSize = 11.sp, maxLines = 2, modifier = Modifier.padding(vertical = 8.dp))
            }

            if (showTopicEntry) {
                OutlinedTextField(
                    value = topic, onValueChange = { topic = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Give your AI team a topic…", color = RoomMuted) }, minLines = 1, maxLines = 3,
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = RoomBlue, unfocusedBorderColor = Color(0xFF444957), cursorColor = RoomBlue),
                    trailingIcon = {
                        IconButton(onClick = {
                            if (micPermission) {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, when (config.primaryLanguage) { "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "hi-IN" })
                                }
                                runCatching { speechLauncher.launch(intent) }.onFailure { status = "Speech recognition is unavailable." }
                            } else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }) { Icon(Icons.Default.Mic, contentDescription = "Speak topic", tint = Color.White) }
                    }
                )
                Button(
                    onClick = {
                        try {
                            engine.startRound(topic, transcript)
                            if (meetingStartedAt == null) meetingStartedAt = SystemClock.elapsedRealtime()
                            transcript = (transcript + "\nYou: " + topic).takeLast(9000)
                            topic = ""
                            showTopicEntry = false
                        } catch (error: Exception) { status = error.message ?: "Could not start discussion." }
                    },
                    enabled = providers.isNotEmpty() && topic.isNotBlank() && speaking.isBlank(),
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = RoomBlue)
                ) { Text("Start AI discussion") }
            }

            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                RoomControl(Icons.Default.Mic, "Speak", false) { showTopicEntry = true }
                RoomControl(Icons.Default.Group, "People", false) { showPeople = true }
                RoomControl(Icons.Default.PersonAdd, "Invite", false) { showInvite = true }
                RoomControl(Icons.Default.ChatBubbleOutline, "Chat", false) { showChat = true }
                RoomControl(Icons.Default.MoreHoriz, "More", false) { showTopicEntry = !showTopicEntry }
                IconButton(onClick = { engine.stop(); tts.stop(); speaking = ""; meetingStartedAt = null; status = "AI discussion stopped." }, modifier = Modifier.size(46.dp).background(Color(0xFFE44848), CircleShape)) {
                    Icon(Icons.Default.CallEnd, contentDescription = "End discussion", tint = Color.White)
                }
            }
        }
    }

    if (showInvite) {
        AlertDialog(
            onDismissRequest = { showInvite = false }, containerColor = RoomTile,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Add people to the audio room", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showInvite = false }) { Icon(Icons.Default.Close, contentDescription = "Close", tint = RoomMuted) }
                }
            },
            text = { Column {
                Text("AI specialists join using providers configured in JARVIS API Manager.", color = RoomMuted, fontSize = 13.sp)
                Text(providers.size.coerceAtMost(6).toString() + " of 6 provider seats configured", color = RoomGreen, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            } },
            confirmButton = { Button(onClick = { showInvite = false; showTopicEntry = true }, colors = ButtonDefaults.buttonColors(containerColor = RoomBlue)) {
                Icon(Icons.Default.PersonAdd, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("Start a team topic")
            } }
        )
    }

    if (showPeople) {
        AlertDialog(
            onDismissRequest = { showPeople = false }, containerColor = RoomTile,
            title = { Text("People in this room", color = Color.White) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                people.forEach { person ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RoomAvatar(person.name.take(1).uppercase(), roomColor(person.name), 36)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(person.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(person.role, color = RoomMuted, fontSize = 10.sp)
                        }
                        Text(if (person.online) "Joined" else "Offline", color = if (person.online) RoomGreen else RoomMuted, fontSize = 10.sp)
                    }
                }
            } },
            confirmButton = { TextButton(onClick = { showPeople = false }) { Text("Close") } }
        )
    }

    if (showChat) {
        AlertDialog(
            onDismissRequest = { showChat = false }, containerColor = RoomTile,
            title = { Text("Room conversation", color = Color.White) },
            text = { Column(Modifier.heightIn(max = 360.dp)) {
                Text(status, color = RoomMuted, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                if (replies.isEmpty()) Text("No discussion yet. Open More and start a topic.", color = RoomMuted, fontSize = 13.sp)
                else replies.forEach { Text(it, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(vertical = 5.dp)) }
            } },
            confirmButton = { TextButton(onClick = { showChat = false }) { Text("Close") } }
        )
    }
}

private data class RoomPerson(val name: String, val role: String, val online: Boolean, val micOn: Boolean)

@Composable
private fun AudioRoomPersonCard(person: RoomPerson, active: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().height(166.dp).clip(RoundedCornerShape(16.dp))
            .background(RoomTile)
            .border(if (active) 2.dp else 1.dp, if (active) RoomBlue else Color(0xFF343A48), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (person.name == "JARVIS") "HOST" else "AI", color = RoomMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(6.dp).background(if (person.online) RoomGreen else Color.Gray, CircleShape))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            RoomAvatar(person.name.take(2).uppercase(), roomColor(person.name), 68)
            if (active) {
                Box(Modifier.align(Alignment.BottomCenter).clip(CircleShape).background(RoomBlue).padding(horizontal = 9.dp, vertical = 4.dp)) {
                    Text("Speaking", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(person.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(person.role, color = RoomMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(if (person.micOn) Icons.Default.Mic else Icons.Default.MicOff, contentDescription = "Microphone", tint = if (person.micOn) RoomGreen else RoomMuted, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun RoomAvatar(label: String, color: Color, size: Int) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(label, color = Color.White, fontSize = (size / 3.2f).sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RoomControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick, modifier = Modifier.size(46.dp).background(if (selected) RoomBlue else Color(0xFF282D39), CircleShape)) {
            Icon(icon, contentDescription = label, tint = Color.White)
        }
        Text(label, color = RoomMuted, fontSize = 9.sp)
    }
}

private fun roomColor(seed: String): Color {
    val palette = listOf(Color(0xFF2458A6), Color(0xFF7052A4), Color(0xFF1E7772), Color(0xFF8A5A38), Color(0xFF495E83), Color(0xFF8A4771))
    return palette[seed.hashCode().ushr(1) % palette.size]
}

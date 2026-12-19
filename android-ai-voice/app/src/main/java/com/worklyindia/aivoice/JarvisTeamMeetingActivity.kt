package com.worklyindia.aivoice

import android.Manifest
import android.graphics.BitmapFactory
import android.content.Intent
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.concurrent.ConcurrentHashMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.layout.Layout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.worklyindia.aivoice.openuiphone.ui.theme.MyApplicationTheme

private val RoomBlue = Color(0xFF397BFF)
private val RoomGreen = Color(0xFF20C997)

class JarvisTeamMeetingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.worklyindia.aivoice.openuiphone.ui.theme.ThemeManager.init(this)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContent {
            MyApplicationTheme {
                TeamMeetingScreen(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TeamMeetingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val providers = remember { JarvisApiStore.entries(context) }
    val config = remember { JarvisSettingsStore.read(context) }
    val ttsReady = remember { mutableStateOf(false) }
    val tts = remember { TextToSpeech(context) { ttsReady.value = it == TextToSpeech.SUCCESS } }
    val utteranceAgents = remember { ConcurrentHashMap<String, String>() }
    var composer by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("READY") }
    val legacyHistory = remember { context.getSharedPreferences("jarvis_team_meeting_history", android.content.Context.MODE_PRIVATE) }
    val historyStore = remember { JarvisTeamMeetingHistoryStore(context) }
    var transcript by remember {
        mutableStateOf(historyStore.loadOrMigrate(legacyHistory.getString("transcript", "") ?: ""))
    }
    var speaking by remember { mutableStateOf("") }
    var activeUtteranceId by remember { mutableStateOf<String?>(null) }
    var meetingRoundFinished by remember { mutableStateOf(true) }
    var pauseMeetingMic: (() -> Unit)? = null
    var resumeMeetingMic: (() -> Unit)? = null
    var currentSpokenReply by remember { mutableStateOf("") }
    var queueMeetingSpeech by remember { mutableStateOf(false) }
    var replies by remember { mutableStateOf(listOf<String>()) }
    // Start elapsed-time counting as soon as the meeting screen is opened.
    var meetingStartedAt by remember { mutableStateOf<Long?>(SystemClock.elapsedRealtime()) }
    var elapsedSeconds by remember { mutableStateOf(1L) }
    var showInvite by remember { mutableStateOf(false) }
    var showPeople by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }
    var showMeetingAttach by remember { mutableStateOf(false) }
    var meetingAttachmentName by remember { mutableStateOf<String?>(null) }
    var meetingAttachmentContext by remember { mutableStateOf<String?>(null) }
    var meetingAttachmentBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val meetingAttachmentScope = rememberCoroutineScope()
    val meetingAttachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            meetingAttachmentScope.launch {
                val prepared = withContext(Dispatchers.IO) { prepareMeetingAttachment(context, uri) }
                meetingAttachmentName = prepared.name
                meetingAttachmentContext = prepared.context
                meetingAttachmentBitmap = prepared.preview
            }
        }
    }
    val meetingCameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            meetingAttachmentScope.launch {
                val prepared = withContext(Dispatchers.IO) { prepareMeetingBitmap(context, bitmap, "Camera photo") }
                meetingAttachmentName = prepared.name
                meetingAttachmentContext = prepared.context
                meetingAttachmentBitmap = prepared.preview
            }
        }
    }
    var showMore by remember { mutableStateOf(false) }
    val meetingSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val meetingNavigationScope = rememberCoroutineScope()
    var profileVersion by remember { mutableStateOf(0) }
    var listening by remember { mutableStateOf(false) }
    var userSpeaking by remember { mutableStateOf(false) }
    var assistantAudioActive by remember { mutableStateOf(false) }
    var micPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    LaunchedEffect(transcript) {
        withContext(Dispatchers.IO + NonCancellable) { historyStore.save(transcript) }
        legacyHistory.edit().remove("transcript").apply()
    }

    LaunchedEffect(meetingStartedAt) {
        val startedAt = meetingStartedAt
        if (startedAt == null) elapsedSeconds = 0L
        else while (true) {
            // Display 01 immediately, then advance once per elapsed second; never flash 00.
            elapsedSeconds = ((SystemClock.elapsedRealtime() - startedAt) / 1000L + 1L).coerceAtLeast(1L)
            delay(1000L)
        }
    }

    val supertonicSpeaker = remember(context, config.ttsLanguage) {
        TeamMeetingSupertonicSpeaker(
            context = context,
            language = config.ttsLanguage,
            onSpeaking = { name -> main.post { speaking = name } },
            onProgress = { name, percent -> main.post { status = "Supertonic · " + name + " · " + percent + "%" } },
            onQueueDrained = {
                main.post {
                    speaking = ""
                    if (meetingRoundFinished && utteranceAgents.isEmpty()) {
                        assistantAudioActive = false
                        resumeMeetingMic?.invoke()
                    }
                }
            },
            onError = { message -> main.post { status = "Supertonic voice unavailable · " + message } }
        )
    }

    val engine = remember(providers, config.voiceGender) {
        JarvisTeamMeetingEngine(context, providers, config.voiceGender, object : JarvisTeamMeetingEngine.Listener {
            override fun onStatus(message: String) {
                main.post { status = if (meetingStartedAt == null) "READY" else "LIVE"; if (message.contains("stopped", true)) speaking = "" }
            }
            override fun onAgentStarted(agent: JarvisTeamMeetingEngine.Agent, providerLabel: String, model: String) {
                main.post { status = "LIVE" }
            }
            override fun onAgentReply(agent: JarvisTeamMeetingEngine.Agent, providerLabel: String, model: String, reply: String) {
                main.post {
                    val displayName = TeamMeetingProfiles.displayName(context, agent.id, agent.name)
                    val line = displayName + "  ·  " + reply
                    transcript = (transcript + "\n" + line)
                    replies = (replies + line).takeLast(100)
                    currentSpokenReply = reply.take(5000)
                    meetingRoundFinished = false
                    assistantAudioActive = true
                    pauseMeetingMic?.invoke()
                    val memberModel = if (agent.id == "host") "mobile" else TeamMeetingProfiles.model(context, agent.id)
                    val memberLanguage = if (agent.id == "host") config.ttsLanguage else TeamMeetingProfiles.language(context, agent.id)
                    val memberVoice = if (agent.id == "host") "" else TeamMeetingProfiles.selectedVoice(context, agent.id)
                    val memberGender = if (agent.id == "host") config.voiceGender else TeamMeetingProfiles.gender(context, agent.id)
                    val canUseMemberModel = agent.id != "host" && memberModel != "mobile"
                    if (canUseMemberModel) {
                        if (supertonicSpeaker.isReadyFor(memberModel, memberLanguage, memberGender)) {
                            supertonicSpeaker.enqueue(agent.id, displayName, reply, queueMeetingSpeech, memberModel, memberLanguage, memberVoice, memberGender)
                        } else {
                            status = "Selected " + memberModel + " TTS model is not ready for " + memberLanguage + ". Download the model or select another voice model."
                            assistantAudioActive = false
                            speaking = ""
                            resumeMeetingMic?.invoke()
                        }
                    } else if (ttsReady.value) {
                        val utteranceId = "meeting-" + agent.id + "-" + System.currentTimeMillis()
                        utteranceAgents[utteranceId] = displayName
                        val locale = when (memberLanguage) { "gu" -> java.util.Locale.forLanguageTag("gu-IN"); "en" -> java.util.Locale.forLanguageTag("en-IN"); else -> java.util.Locale.forLanguageTag("hi-IN") }
                        runCatching { tts.language = locale }
                        val gender = memberGender
                        val installedVoice = tts.voices.orEmpty().firstOrNull { voice ->
                            val name = voice.name.lowercase(java.util.Locale.ROOT)
                            voice.locale.language == locale.language &&
                                if (gender == "girl" || gender == "female") name.contains("female") else !name.contains("female") && name.contains("male")
                        }
                        if (installedVoice != null) runCatching { tts.voice = installedVoice }
                        else runCatching { tts.setPitch(if (gender == "boy" || gender == "male") 0.86f else 1.0f) }
                        tts.speak(reply, if (queueMeetingSpeech) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                    } else speaking = ""
                }
            }
            override fun onAgentError(agent: JarvisTeamMeetingEngine.Agent, message: String) {
                main.post {
                    val displayName = TeamMeetingProfiles.displayName(context, agent.id, agent.name)
                    val line = displayName + " unavailable: " + message
                    transcript = (transcript + "\n" + line)
                    replies = (replies + line).takeLast(100)
                    speaking = ""
                }
            }
            override fun onRoundFinished(completed: Int, total: Int) {
                main.post {
                    status = if (meetingStartedAt == null) "READY" else "LIVE"
                    queueMeetingSpeech = false
                    meetingRoundFinished = true
                    if (utteranceAgents.isEmpty() && supertonicSpeaker.isIdle) {
                        assistantAudioActive = false
                        resumeMeetingMic?.invoke()
                    }
                }
            }
        })
    }
    DisposableEffect(tts) {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val id = utteranceId ?: return
                val name = utteranceAgents[id] ?: return
                main.post {
                    activeUtteranceId = id
                    speaking = name
                }
            }
            override fun onDone(utteranceId: String?) {
                val id = utteranceId ?: return
                utteranceAgents.remove(id)
                main.post {
                    if (activeUtteranceId == id) {
                        activeUtteranceId = null
                        speaking = ""
                    }
                    if (utteranceAgents.isEmpty() && meetingRoundFinished && supertonicSpeaker.isIdle) {
                        assistantAudioActive = false
                        resumeMeetingMic?.invoke()
                    }
                }
            }
            @Deprecated("Deprecated by Android")
            override fun onError(utteranceId: String?) {
                val id = utteranceId ?: return
                utteranceAgents.remove(id)
                main.post {
                    if (activeUtteranceId == id) {
                        activeUtteranceId = null
                        speaking = ""
                    }
                    if (utteranceAgents.isEmpty() && meetingRoundFinished && supertonicSpeaker.isIdle) {
                        assistantAudioActive = false
                        resumeMeetingMic?.invoke()
                    }
                }
            }
            override fun onError(utteranceId: String?, errorCode: Int) = onError(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                val id = utteranceId ?: return
                utteranceAgents.remove(id)
                main.post {
                    if (activeUtteranceId == id) {
                        activeUtteranceId = null
                        speaking = ""
                    }
                    if (utteranceAgents.isEmpty() && meetingRoundFinished) {
                        assistantAudioActive = false
                        resumeMeetingMic?.invoke()
                    }
                }
            }
        })
        onDispose { tts.setOnUtteranceProgressListener(null) }
    }
    DisposableEffect(engine, tts, supertonicSpeaker) { onDispose { engine.close(); tts.stop(); tts.shutdown(); supertonicSpeaker.close() } }

    fun submitToTeam(message: String) {
        val clean = message.trim()
        if (clean.isBlank()) return
        val slashMeeting = clean.startsWith("/meeting", ignoreCase = true)
        val plainMeeting = clean.startsWith("meeting ", ignoreCase = true)
        val meetingMode = slashMeeting || plainMeeting
        val topic = when {
            slashMeeting -> clean.substringAfter("/meeting", "").trim()
            plainMeeting -> clean.substringAfter("meeting", "").trim()
            else -> clean
        }
        val attachmentContext = meetingAttachmentContext.orEmpty().trim()
        val attachmentLabel = meetingAttachmentName?.let { " · 📎 $it" }.orEmpty()
        val requestMessage = if (attachmentContext.isBlank()) clean else "$clean\n\n$attachmentContext"
        val requestTopic = if (attachmentContext.isBlank()) topic else "$topic\n\n$attachmentContext"
        try {
            if (speaking.isNotBlank() || !supertonicSpeaker.isIdle) { engine.stop(); tts.stop(); supertonicSpeaker.stop(); speaking = ""; queueMeetingSpeech = false }
            currentSpokenReply = ""
            if (meetingStartedAt == null) meetingStartedAt = SystemClock.elapsedRealtime()
            transcript = (transcript + "\nYou: " + clean + attachmentLabel)
            replies = (replies + "You  ·  " + clean + attachmentLabel).takeLast(100)
            meetingAttachmentName = null
            meetingAttachmentContext = null
            meetingAttachmentBitmap = null
            queueMeetingSpeech = meetingMode
            if (meetingMode) engine.startMeeting(requestTopic, transcript) else engine.startRound(requestMessage, transcript)
        } catch (error: Exception) {
            queueMeetingSpeech = false
            status = "READY"
            transcript = (transcript + "\nJARVIS: " + (error.message ?: "Could not start the AI team."))
        }
    }

    val selectedMeetingSttApi = remember { JarvisMediaApiStore.selected(context, JarvisMediaApiStore.Category.STT) }
    val continuousSpeech = remember(context, config.sttLanguage, config.sttEngine, selectedMeetingSttApi?.id) {
        TeamContinuousSpeechController(
            context,
            when (config.sttLanguage) { "gu" -> "gu-IN"; "en" -> "en-IN"; else -> "hi-IN" },
            onSpeech = { phrase -> main.post { composer = ""; userSpeaking = false; submitToTeam(phrase) } },
            onPartialSpeech = { partial -> main.post { composer = partial; userSpeaking = partial.isNotBlank() } },
            onStatus = { message -> main.post { status = message; if (message.contains("AI speaking", true)) userSpeaking = false else if (message.contains("Hearing you", ignoreCase = true)) userSpeaking = true } },
            engine = config.sttEngine,
            languageCode = config.sttLanguage,
            cloudEntry = selectedMeetingSttApi
        )
    }
    SideEffect {
        pauseMeetingMic = { continuousSpeech.pauseForAssistant() }
        resumeMeetingMic = { continuousSpeech.resumeAfterAssistant() }
    }
    DisposableEffect(continuousSpeech) { onDispose { continuousSpeech.close() } }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micPermission = granted
        if (granted) { listening = true; runCatching { continuousSpeech.start() }.onFailure { listening = false; status = it.message ?: "Microphone unavailable" } }
        else status = "Microphone permission is required"
    }
    fun startSpeaking() {
        if (listening) { listening = false; userSpeaking = false; continuousSpeech.stop(); status = "MIC OFF"; return }
        if (micPermission) { listening = true; runCatching { continuousSpeech.start() }.onFailure { listening = false; status = it.message ?: "Microphone unavailable" } }
        else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val hostDisplayName = TeamMeetingProfiles.displayName(context, "host", "Host")
    val managerDisplayName = TeamMeetingProfiles.displayName(context, "manager", "Manager")
    val participants = engine.agents.map { agent ->
        RoomPerson(TeamMeetingProfiles.displayName(context, agent.id, agent.name), agent.role, providers.isNotEmpty(), agent.id)
    }
    // The Host is permanent; the Manager and nine specialists complete the 11-person roster.
    val allMeetingParticipants = listOf(
        RoomPerson(hostDisplayName, "HOST", true, "host"),
        RoomPerson(managerDisplayName, "Team Manager", providers.isNotEmpty(), "manager")
    ) + participants
    val activeTransition = rememberInfiniteTransition(label = "speaker-pulse")
    val pulse by activeTransition.animateFloat(
        initialValue = 1f, targetValue = 1.12f,
        animationSpec = infiniteRepeatable(tween(720, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "speaker-pulse-scale"
    )

    val meetingDark = isSystemInDarkTheme()
    val meetingBackground = if (meetingDark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
    val meetingView = LocalView.current
    SideEffect {
        val window = (meetingView.context as? android.app.Activity)?.window
        if (window != null) {
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = if (meetingDark) android.graphics.Color.rgb(14, 16, 19)
                    else android.graphics.Color.rgb(242, 242, 239)
            }
            WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = !meetingDark
        }
    }
    Surface(Modifier.fillMaxSize(), color = meetingBackground) {
        Box(Modifier.fillMaxSize().background(meetingBackground)) {
            ChatWorkAmbientBackground(dark = meetingDark, modifier = Modifier.fillMaxSize())
            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)) {
                val timerText = when {
                    elapsedSeconds < 60L -> "%02d".format(elapsedSeconds)
                    elapsedSeconds < 3600L -> "%02d:%02d".format(elapsedSeconds / 60L, elapsedSeconds % 60L)
                    else -> "%02d:%02d:%02d".format(elapsedSeconds / 3600L, (elapsedSeconds % 3600L) / 60L, elapsedSeconds % 60L)
                }
                // Timer and LIVE badge sit in their own top row, directly below Android's status bar.
                Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(timerText, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFD92D3A)).padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("LIVE", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        RoomAgentAvatar(
                            RoomPerson(hostDisplayName, "HOST", true, "host"),
                            userSpeaking,
                            if (userSpeaking) pulse else 1f,
                            avatarSize = 76.dp,
                            micOn = listening && !assistantAudioActive,
                            profileVersion = profileVersion
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("$hostDisplayName · HOST", color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            when { !listening -> "Mic off"; assistantAudioActive -> "AI speaking · Mic paused"; userSpeaking -> "Speaking"; else -> "Listening" },
                            color = if (listening && (userSpeaking || assistantAudioActive)) RoomGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val managerSpeaking = speaking == managerDisplayName
                        RoomAgentAvatar(
                            person = RoomPerson(managerDisplayName, "Team coordinator", providers.isNotEmpty(), "manager"),
                            active = managerSpeaking,
                            pulse = if (managerSpeaking) pulse else 1f,
                            avatarSize = 76.dp,
                            micOn = managerSpeaking,
                            profileVersion = profileVersion
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(managerDisplayName, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (managerSpeaking) "Speaking" else "Listening",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    }
                }
            }

            // Compact 3-column grid: LazyColumn only scrolls naturally when its content
            // exceeds the available height; when all nine fit, there is no scroll range.
            val participantGroups = participants.chunked(3)

            @Composable
            fun ParticipantGroupRow(group: List<RoomPerson>) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    group.forEach { person ->
                        val active = speaking == person.name
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            RoomAgentAvatar(
                                person = person,
                                active = active,
                                pulse = if (active) pulse else 1f,
                                avatarSize = 86.dp,
                                profileVersion = profileVersion
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(person.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (active) "Speaking" else "Listening",
                                color = if (active) RoomGreen else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, maxLines = 1
                            )
                        }
                    }
                    repeat(3 - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(participantGroups) { group -> ParticipantGroupRow(group) }
                }
            }

            // The old status sentence is removed; controls get the freed vertical space.
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoomControl(Icons.Default.Mic, "Speak", listening) { startSpeaking() }
                RoomControl(Icons.Default.Group, "People", false) { showPeople = true }
                RoomControl(Icons.Default.PersonAdd, "Invite", false) { showInvite = true }
                RoomControl(Icons.Default.ChatBubbleOutline, "Chat", false) { showChat = true }
                RoomControl(Icons.Default.Settings, "Settings", false) {
                    runCatching {
                        val activity = context as? ComponentActivity
                            ?: error("Meeting screen Activity is unavailable.")
                        activity.startActivity(
                            Intent(activity, JarvisTeamMeetingSettingsV2Activity::class.java)
                        )
                    }.onFailure { error ->
                        android.widget.Toast.makeText(
                            context,
                            "Could not open Meeting Settings: ${error.message ?: error.javaClass.simpleName}",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(48.dp)) {
                    IconButton(
                        onClick = { listening = false; userSpeaking = false; continuousSpeech.stop(); engine.stop(); tts.stop(); supertonicSpeaker.stop(); speaking = ""; currentSpokenReply = ""; meetingStartedAt = null; status = "READY"; onBack() },
                        modifier = Modifier.size(48.dp).background(Color(0xFFE44848), CircleShape)
                    ) { Icon(Icons.Default.CallEnd, contentDescription = "End discussion", tint = Color.White, modifier = Modifier.size(23.dp)) }
                    Text("End", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp)
                }
            }
            }
        }
    }

    if (showChat) {
        Dialog(
            onDismissRequest = { showChat = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val lines = transcript.lines().filter { it.isNotBlank() }
            val chatListState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(lines.size) {
                if (lines.isNotEmpty()) chatListState.animateScrollToItem(lines.lastIndex)
            }
            val dialogView = LocalView.current
            val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
            val useLightStatusBarIcons = MaterialTheme.colorScheme.background.luminance() > 0.5f
            SideEffect {
                dialogWindow?.let { window ->
                    WindowCompat.setDecorFitsSystemWindows(window, false)
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightStatusBars = useLightStatusBarIcons
                }
            }
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
                    Row(
                        Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        RoomAgentAvatar(RoomPerson(hostDisplayName, "HOST", true, "host"), false, 1f, 34.dp, showMicBadge = false, profileVersion = profileVersion)
                        Spacer(Modifier.width(10.dp))
                        Text("Meeting Chat", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    // Overlay layout: chat continues scrolling behind the fixed floating composer.
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = chatListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 104.dp)
                    ) {
                    items(lines) { line ->
                        val mine = line.startsWith("You:")
                        val owner = if (mine) "You" else line.substringBefore(" · ").substringBefore(" unavailable:")
                        val body = when {
                            mine -> line.substringAfter("You: ")
                            line.contains(" unavailable: ") -> line.substringAfter(" unavailable: ")
                            line.contains(" · ") -> line.substringAfter(" · ")
                            else -> line
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 7.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                        ) {
                            Column(
                                horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                                modifier = Modifier.widthIn(max = 310.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                                    modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 5.dp)
                                ) {
                                    if (mine) {
                                        Text(owner, color = RoomGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.width(7.dp))
                                        RoomAgentAvatar(RoomPerson(hostDisplayName, "HOST", true, "host"), false, 1f, 25.dp, showMicBadge = false, profileVersion = profileVersion)
                                    } else {
                                        RoomAgentAvatar(RoomPerson(owner, owner, true), false, 1f, 25.dp, showMicBadge = false, profileVersion = profileVersion)
                                        Spacer(Modifier.width(7.dp))
                                        Text(owner, color = RoomBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Text(
                                    body,
                                    modifier = if (mine) {
                                        Modifier.clip(RoundedCornerShape(20.dp))
                                            .background(Color(0xFFE6532D))
                                            .padding(horizontal = 16.dp, vertical = 12.dp)
                                    } else {
                                        Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
                                    },
                                    color = if (mine) Color.White else MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, lineHeight = 24.sp
                                )
                            }
                        }
                    }
                }
                // Fixed floating composer overlays the message stream; only its own input capsule is filled.
                BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Transparent)) {
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
                    val compactTextWidth = with(density) {
                        (maxWidth - 40.dp - 44.dp - 32.dp - 12.dp - 10.dp).coerceAtLeast(40.dp).roundToPx()
                    }
                    val expandedComposer = composer.contains('\n') || textMeasurer.measure(
                        text = androidx.compose.ui.text.AnnotatedString(composer),
                        style = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, lineHeight = 22.sp),
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = compactTextWidth)
                    ).lineCount > 1
                    if (meetingAttachmentName != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                meetingAttachmentBitmap?.let { preview ->
                                    Image(bitmap = preview.asImageBitmap(), contentDescription = "Selected attachment preview",
                                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)))
                                } ?: Text("▧", color = RoomBlue, fontSize = 18.sp)
                                Text(meetingAttachmentName.orEmpty(), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { meetingAttachmentName = null; meetingAttachmentContext = null; meetingAttachmentBitmap = null }) { Text("Remove") }
                            }
                        }
                    }
                    Layout(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(if (expandedComposer) 24.dp else 30.dp))
                        // Solid inner surface keeps scrolling chat messages from showing through.
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(if (expandedComposer) 24.dp else 30.dp))
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    content = {
                        BasicTextField(
                            value = composer,
                            onValueChange = { composer = it },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 132.dp)
                                .padding(horizontal = 5.dp, vertical = 8.dp),
                            textStyle = TextStyle(color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, lineHeight = 22.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(RoomBlue),
                            maxLines = 6,
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (composer.isEmpty()) Text("Message the team…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
                                    inner()
                                }
                            }
                        )
                        IconButton(
                            onClick = { showMeetingAttach = true },
                            modifier = Modifier.size(40.dp),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Attachments", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(
                            onClick = {
                                val message = composer.trim()
                                if (message.isNotBlank()) {
                                    composer = ""
                                    submitToTeam(message)
                                }
                            },
                            enabled = composer.isNotBlank(),
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.size(44.dp)
                                .background(
                                    if (composer.isBlank()) Color(0xFF0A84FF) else Color(0xFFE4572E),
                                    CircleShape
                                )
                        ) {
                            Icon(ChatWorkIcons.Send, contentDescription = "Send message", tint = Color.White, modifier = Modifier.size(25.dp))
                        }
                    }
                ) { measurables, constraints ->
                    val maxW = constraints.maxWidth
                    val attach = measurables[1].measure(androidx.compose.ui.unit.Constraints.fixed(40.dp.roundToPx(), 40.dp.roundToPx()))
                    val send = measurables[2].measure(androidx.compose.ui.unit.Constraints.fixed(44.dp.roundToPx(), 44.dp.roundToPx()))
                    val fieldWidth = if (expandedComposer) {
                        maxW.coerceAtLeast(40.dp.roundToPx())
                    } else {
                        (maxW - attach.width - send.width).coerceAtLeast(40.dp.roundToPx())
                    }
                    val field = measurables[0].measure(
                        androidx.compose.ui.unit.Constraints(
                            minWidth = fieldWidth,
                            maxWidth = fieldWidth,
                            minHeight = 40.dp.roundToPx(),
                            maxHeight = 132.dp.roundToPx()
                        )
                    )
                    val contentHeight = if (expandedComposer) field.height + 44.dp.roundToPx() else maxOf(44.dp.roundToPx(), field.height)
                    layout(maxW, contentHeight) {
                        if (expandedComposer) {
                            field.place(0, 0)
                            attach.place(0, field.height)
                            send.place(maxW - send.width, field.height)
                        } else {
                            attach.place(0, (contentHeight - attach.height) / 2)
                            field.place(attach.width, (contentHeight - field.height) / 2)
                            send.place(maxW - send.width, (contentHeight - send.height) / 2)
                        }
                    }
                }
                }
                    }
                }
                IconButton(
                    onClick = { showChat = false },
                    modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 4.dp, start = 4.dp).size(40.dp)
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }


            }
        }
    }

    if (showMeetingAttach) {
        ModalBottomSheet(
            onDismissRequest = { showMeetingAttach = false },
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("Add to chat", color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(
                        Triple("Camera", "◎", listOf(Color(0xFFEC4899), Color(0xFFF97316))),
                        Triple("Photos", "▧", listOf(Color(0xFF8B5CF6), Color(0xFFD946EF))),
                        Triple("Files", "▤", listOf(Color(0xFF0EA5E9), Color(0xFF4F46E5)))
                    ).forEach { item ->
                        Column(
                            modifier = Modifier.weight(1f).clickable {
                                showMeetingAttach = false
                                when (item.first) {
                                    "Camera" -> meetingCameraPicker.launch(null)
                                    "Photos" -> meetingAttachmentPicker.launch("image/*")
                                    else -> meetingAttachmentPicker.launch("*/*")
                                }
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                Modifier.size(64.dp).background(Brush.linearGradient(item.third), RoundedCornerShape(22.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(item.second, color = Color.White, fontSize = 30.sp)
                            }
                            Text(item.first, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }

    if (showPeople || showInvite || showMore) {
        ModalBottomSheet(
            onDismissRequest = { showPeople = false; showInvite = false; showMore = false },
            sheetState = meetingSheetState,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(when { showInvite -> "Invite"; showMore -> "More"; else -> "People · " + allMeetingParticipants.size }, color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                if (showInvite) {
                    Text("Coming soon", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(vertical = 20.dp))
                } else if (showMore) {
                    listOf("Meeting Settings", "Meeting transcript", "AI provider status", "End meeting").forEach { option ->
                        TextButton(onClick = {
                            when (option) {
                                "Meeting Settings" -> {
                                    // Fully finish the Compose bottom-sheet hide animation before
                                    // navigating. Starting an Activity while the modal window is
                                    // still attached can race with dismissal and show a black screen.
                                    meetingNavigationScope.launch {
                                        runCatching {
                                            meetingSheetState.hide()
                                            showPeople = false
                                            showInvite = false
                                            showMore = false
                                            val activity = context as? ComponentActivity
                                                ?: error("Meeting screen Activity is unavailable.")
                                            activity.startActivity(
                                                Intent(activity, JarvisTeamMeetingSettingsV2Activity::class.java)
                                            )
                                        }.onFailure { error ->
                                            showPeople = false
                                            showInvite = false
                                            showMore = false
                                            android.widget.Toast.makeText(
                                                context,
                                                "Could not open Meeting Settings: ${error.message ?: error.javaClass.simpleName}",
                                                android.widget.Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                                "Meeting transcript" -> { showMore = false; showChat = true }
                                "AI provider status" -> { showMore = false; showPeople = true }
                                else -> { listening = false; continuousSpeech.stop(); engine.stop(); tts.stop(); supertonicSpeaker.stop(); speaking = ""; currentSpokenReply = ""; meetingStartedAt = null; showMore = false }
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text(option, color = MaterialTheme.colorScheme.onSurface) }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(allMeetingParticipants) { person ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                RoomAgentAvatar(
                                    person,
                                    speaking == person.name || (person.id == "host" && userSpeaking),
                                    1f,
                                    micOn = if (person.id == "host") listening else speaking == person.name,
                                    profileVersion = profileVersion
                                )
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(person.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(if (person.online) person.role else "Add/test a provider in JARVIS API settings", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                                }
                                Box(Modifier.size(8.dp).background(if (person.online) RoomGreen else Color.Gray, CircleShape))
                            }
                        }
                    }
                }

            }
        }
    }
}

private data class PreparedMeetingAttachment(
    val name: String,
    val context: String,
    val preview: android.graphics.Bitmap? = null
)

private fun prepareMeetingBitmap(context: android.content.Context, bitmap: android.graphics.Bitmap, name: String): PreparedMeetingAttachment {
    return try {
        val extracted = JarvisScreenOcr.recognize(context, bitmap, JarvisScreenOcr.Language.AUTO_MIXED).orEmpty().trim()
        val scale = minOf(1f, 512f / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1))
        val preview = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true
        ) else bitmap
        if (preview !== bitmap) bitmap.recycle()
        val detail = if (extracted.isNotBlank()) "Text recognized locally from the photo:\n$extracted"
            else "No readable text was detected in this photo. Original image pixels are not sent to the meeting AI text request."
        PreparedMeetingAttachment(name, "Attached photo: $name\n$detail".take(20000), preview)
    } catch (error: Exception) {
        bitmap.recycle()
        throw error
    }
}

private fun prepareMeetingAttachment(context: android.content.Context, uri: android.net.Uri): PreparedMeetingAttachment {
    val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: "Selected attachment"
    val mime = context.contentResolver.getType(uri).orEmpty()
    if (mime.startsWith("image/")) {
        val bitmap = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            ?: error("Could not read the selected image.")
        return prepareMeetingBitmap(context, bitmap, name)
    }
    val text = when {
        mime.startsWith("text/") || name.endsWith(".txt", true) || name.endsWith(".md", true) ||
            name.endsWith(".csv", true) || name.endsWith(".json", true) || name.endsWith(".xml", true) -> {
            context.contentResolver.openInputStream(uri)?.use { it.bufferedReader(Charsets.UTF_8).readText().take(50000) }.orEmpty()
        }
        mime == "application/pdf" || name.endsWith(".pdf", true) -> {
            context.contentResolver.openInputStream(uri)?.use { input ->
                com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context.applicationContext)
                val document = com.tom_roush.pdfbox.pdmodel.PDDocument.load(input)
                try { com.tom_roush.pdfbox.text.PDFTextStripper().getText(document).take(50000) }
                finally { document.close() }
            }.orEmpty()
        }
        else -> ""
    }
    val detail = if (text.isNotBlank()) "Extracted attachment content:\n$text"
        else "This file format is not currently readable by the meeting AI. Image OCR, PDF text and plain text files are supported."
    return PreparedMeetingAttachment(name, "Attached file: $name\n$detail".take(52000))
}

private data class RoomPerson(
    val name: String,
    val role: String,
    val online: Boolean,
    val id: String = when (name) {
        "You", "Host" -> "host"
        "Manager" -> "manager"
        "Research" -> "research"
        "Script" -> "script"
        "Voice" -> "voice"
        "Visual" -> "visual"
        "Editor" -> "editor"
        "SEO" -> "seo"
        "Posting Time" -> "posting_time"
        "Publishing" -> "publishing"
        else -> "growth"
    }
)

@Composable
private fun RoomAgentAvatar(
    person: RoomPerson,
    active: Boolean,
    pulse: Float,
    avatarSize: androidx.compose.ui.unit.Dp = 92.dp,
    micOn: Boolean = active,
    showMicBadge: Boolean = true,
    profileVersion: Int = 0
) {
    val context = LocalContext.current
    val customAvatar = remember(person.id, profileVersion) {
        val file = TeamMeetingProfiles.avatarFile(context, person.id)
        if (file.isFile) runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull() else null
    }
    val avatar = when (person.id) {
        "host" -> R.drawable.team_avatar_you
        "manager" -> R.drawable.team_avatar_manager
        "research" -> R.drawable.team_avatar_research
        "script" -> R.drawable.team_avatar_script
        "voice" -> R.drawable.team_avatar_voice
        "visual" -> R.drawable.team_avatar_visual
        "editor" -> R.drawable.team_avatar_editor
        "seo" -> R.drawable.team_avatar_seo
        "posting_time" -> R.drawable.team_avatar_posting_time
        "publishing" -> R.drawable.team_avatar_publishing
        else -> R.drawable.team_avatar_growth
    }
    Box(Modifier.size(avatarSize), contentAlignment = Alignment.Center) {
        if (customAvatar != null) {
            Image(
                bitmap = customAvatar,
                contentDescription = person.name + " custom profile portrait",
                modifier = Modifier.fillMaxSize().scale(pulse).clip(CircleShape)
                    .border(if (active) 4.dp else 1.dp, if (active) RoomGreen else Color(0xFF3B4353), CircleShape)
            )
        } else {
            Image(
                painter = painterResource(avatar),
                contentDescription = person.name + " profile portrait",
                modifier = Modifier.fillMaxSize().scale(pulse).clip(CircleShape)
                    .border(if (active) 4.dp else 1.dp, if (active) RoomGreen else Color(0xFF3B4353), CircleShape)
            )
        }
        if (showMicBadge) {
            Box(
                Modifier.align(Alignment.BottomEnd).size(if (avatarSize < 50.dp) 19.dp else 25.dp)
                    .background(if (micOn) RoomGreen else Color(0xFF596273), CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (micOn) Icons.Default.Mic else Icons.Default.MicOff,
                    contentDescription = if (micOn) "Microphone on" else "Microphone muted",
                    tint = Color.White,
                    modifier = Modifier.size(if (avatarSize < 50.dp) 11.dp else 15.dp)
                )
            }
        }
    }
}

@Composable
private fun RoomControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(48.dp)) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.size(48.dp).background(if (selected) RoomBlue else Color(0xFF282D39), CircleShape)
        ) { Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(23.dp)) }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 9.sp, maxLines = 1)
    }
}

/**
 * Device-local, unbounded meeting transcript storage.
 * Role contracts live in the app code; Host questions and team handoffs live here in SQLite.
 */
private class JarvisTeamMeetingHistoryStore(context: android.content.Context) :
    SQLiteOpenHelper(context.applicationContext, "jarvis_team_meeting_history.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS meeting_transcript (
                id INTEGER PRIMARY KEY CHECK(id = 1),
                transcript TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )""".trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun loadOrMigrate(legacyTranscript: String): String {
        val saved = readableDatabase.rawQuery(
            "SELECT transcript FROM meeting_transcript WHERE id = 1",
            null
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        if (saved != null) return saved
        save(legacyTranscript)
        return legacyTranscript
    }

    fun save(transcript: String) {
        val values = ContentValues().apply {
            put("id", 1)
            put("transcript", transcript)
            put("updated_at", System.currentTimeMillis())
        }
        check(writableDatabase.insertWithOnConflict(
            "meeting_transcript",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        ) != -1L) { "Could not save the local JARVIS meeting transcript." }
    }
}

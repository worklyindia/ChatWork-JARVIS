package com.worklyindia.aivoice

import android.app.Activity
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * ChatWork Team Meeting visual refresh.
 * Layout is a clean-room recreation inspired by the public Google Meet Kotlin UI reference.
 * The reference repository does not publish a license, so its source code and image assets
 * are not copied. Material icons are used for consistent native controls.
 *
 * This screen is a UI preview. It does not claim that remote AI audio is connected.
 */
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

private data class MeetingMember(
    val name: String,
    val role: String,
    val initials: String,
    val tint: Color,
    val host: Boolean = false
)

@Composable
private fun TeamMeetingScreen(onBack: () -> Unit) {
    val members = remember {
        listOf(
            MeetingMember("JARVIS", "Meeting host", "J", Color(0xFF4285F4), true),
            MeetingMember("Research", "Facts & sources", "R", Color(0xFF34A853)),
            MeetingMember("Script", "Ideas & writing", "S", Color(0xFFEA4335)),
            MeetingMember("Voice", "Voice direction", "V", Color(0xFF9334E6)),
            MeetingMember("Visual", "Visual concepts", "Vi", Color(0xFF00897B)),
            MeetingMember("Editor", "Editing strategy", "E", Color(0xFFF9AB00)),
            MeetingMember("DM & Growth", "Publishing strategy", "D", Color(0xFF5F6368))
        )
    }
    var inRoom by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var roomCode by remember { mutableStateOf("") }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (!inRoom) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 30.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") }
                    Text("Meet", fontSize = 25.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                }
                Text("Start a meeting", fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Bring your AI teammates together in one audio room.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
                )
                Button(
                    onClick = { inRoom = true },
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A73E8))
                ) {
                    Icon(Icons.Default.PhoneInTalk, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text("Start an audio meeting", fontSize = 16.sp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedMeetingAction(
                    icon = Icons.Default.Link,
                    title = "Get a meeting link to share",
                    subtitle = "Invite people to this room",
                    onClick = { showInfo = true }
                )
                Spacer(Modifier.height(10.dp))
                OutlinedMeetingAction(
                    icon = Icons.Default.Group,
                    title = "Join with a code",
                    subtitle = "Enter an existing room code",
                    onClick = { showJoin = true }
                )
                Spacer(Modifier.height(10.dp))
                OutlinedMeetingAction(
                    icon = Icons.Default.CalendarMonth,
                    title = "Schedule a meeting",
                    subtitle = "Plan a team discussion",
                    onClick = { showInfo = true }
                )
                Spacer(Modifier.height(34.dp))
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(84.dp).clip(CircleShape).background(Color(0xFFE8F0FE)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.PhoneInTalk, contentDescription = null, tint = Color(0xFF1A73E8), modifier = Modifier.size(42.dp))
                        }
                        Text("Your team, one conversation", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
                        Text(
                            "Start the room when you are ready. AI specialists will join when their audio connections are configured.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { inRoom = false }) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Team audio room", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text("ChatWork · Private meeting", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { showInfo = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("AI TEAM CONFERENCE", color = Color(0xFF1A73E8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("One room. Independent teammates.", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                        Text(
                            "Each specialist will get a speaking turn. Audio connections are not configured yet.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFF9AB00)))
                            Spacer(Modifier.width(8.dp))
                            Text("Preview room · AI audio not connected", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("People", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("7 participants", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    members.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            pair.forEach { member ->
                                Card(
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            modifier = Modifier.size(58.dp).clip(CircleShape).background(member.tint),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(member.initials, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(member.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 9.dp))
                                        Text(member.role, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                                        Text(
                                            if (member.host) "You · Host" else "Not connected",
                                            fontSize = 10.sp,
                                            color = if (member.host) Color(0xFF188038) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 5.dp)
                                        )
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MeetingControl(Icons.Default.People, "People", false) { showInfo = true }
                    MeetingControl(if (muted) Icons.Default.MicOff else Icons.Default.Mic, if (muted) "Unmute" else "Mute", muted) { muted = !muted }
                    MeetingControl(Icons.Default.Chat, "Transcript", false) { showInfo = true }
                    MeetingControl(Icons.Default.VolumeUp, "Audio", false) { showInfo = true }
                    MeetingControl(Icons.Default.CallEnd, "Leave", true) { inRoom = false; muted = false }
                }
                Text(
                    "Mic button is a UI preview; live microphone/audio routing is not connected.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
                )
            }
        }
    }

    if (showJoin) {
        AlertDialog(
            onDismissRequest = { showJoin = false },
            title = { Text("Join with a code") },
            text = {
                OutlinedTextField(value = roomCode, onValueChange = { roomCode = it }, label = { Text("Meeting code") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { showJoin = false; inRoom = true }) { Text("Join preview") }
            },
            dismissButton = { TextButton(onClick = { showJoin = false }) { Text("Cancel") } }
        )
    }
    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text("Meeting preview") },
            text = { Text("This screen recreates the Google Meet-style layout. Live AI audio, meeting links, transcript and scheduling still need their service connections.") },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("OK") } }
        )
    }
}

@Composable
private fun OutlinedMeetingAction(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFE8F0FE)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color(0xFF1A73E8))
            }
            Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MeetingControl(icon: ImageVector, label: String, danger: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 3.dp)) {
        Box(
            modifier = Modifier.size(48.dp).clip(CircleShape)
                .background(if (danger) Color(0xFFEA4335) else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = if (danger) Color.White else MaterialTheme.colorScheme.onSurface)
        }
        Text(label, fontSize = 10.sp, modifier = Modifier.padding(top = 5.dp))
    }
}

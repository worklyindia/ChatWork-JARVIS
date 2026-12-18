package com.worklyindia.aivoice

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val QuickMeetBlue = Color(0xFF477BFF)
private val QuickMeetPrefs = "chatwork_quickmeet"

class QuickMeetActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.worklyindia.aivoice.openuiphone.ui.theme.ThemeManager.init(this)
        setContent {
            com.worklyindia.aivoice.openuiphone.ui.theme.MyApplicationTheme {
                QuickMeetHome(onBack = { finish() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickMeetHome(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(QuickMeetPrefs, Context.MODE_PRIVATE) }
    var apiBase by remember { mutableStateOf(prefs.getString("api_base_url", "").orEmpty()) }
    var liveKitUrl by remember { mutableStateOf(prefs.getString("livekit_url", "").orEmpty()) }
    var showSetup by remember { mutableStateOf(false) }
    var showModeInfo by remember { mutableStateOf<String?>(null) }
    val configured = apiBase.isNotBlank() && liveKitUrl.isNotBlank()
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val page = if (dark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
    val surface = if (dark) Color(0xFF191D23) else Color.White
    val ink = if (dark) Color(0xFFF2F4F8) else Color(0xFF171A20)
    val muted = if (dark) Color(0xFF9AA4B2) else Color(0xFF6C7480)

    Scaffold(containerColor = page, topBar = {
        TopAppBar(
            title = { Text("QuickMeet", fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(onClick = { showSetup = true }) {
                    Icon(Icons.Default.Settings, contentDescription = "QuickMeet setup")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = page, titleContentColor = ink, navigationIconContentColor = ink, actionIconContentColor = ink)
        )
    }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Go live. Connect. Share moments.", color = muted, fontSize = 14.sp)
            Card(colors = CardDefaults.cardColors(containerColor = surface), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("QuickMeet setup", color = ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Surface(color = if (configured) Color(0xFF174B38) else Color(0xFF5A4320), shape = RoundedCornerShape(30.dp)) {
                            Text(if (configured) "Configured" else "Needs setup", color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    Text(
                        if (configured) "Server addresses saved on this device. LiveKit API secrets must remain on the backend."
                        else "Add your QuickMeet backend and LiveKit server URLs to connect live rooms.",
                        color = muted, fontSize = 13.sp
                    )
                    Button(onClick = { showSetup = true }, colors = ButtonDefaults.buttonColors(containerColor = QuickMeetBlue)) {
                        Text(if (configured) "Edit setup" else "Configure QuickMeet")
                    }
                }
            }
            Text("Live experiences", color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            val modes = listOf(
                Triple("🎥", "Single Live", "Start a broadcast and let viewers join."),
                Triple("🎙️", "Audio Live", "Host voice rooms with listener and speaker seats."),
                Triple("👥", "Multi-Guest Live", "Bring guests on stage for a group live."),
                Triple("⚔️", "PK Battle", "Challenge another host in a split-screen battle.")
            )
            modes.forEach { (emoji, title, description) ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { showModeInfo = title },
                    colors = CardDefaults.cardColors(containerColor = surface),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(emoji, fontSize = 27.sp)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(title, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(description, color = muted, fontSize = 12.sp)
                        }
                        Text("›", color = QuickMeetBlue, fontSize = 28.sp)
                    }
                }
            }
            Text("QuickMeet LiveStreamX integration", color = muted, fontSize = 11.sp)
        }
    }

    if (showSetup) {
        AlertDialog(
            onDismissRequest = { showSetup = false },
            title = { Text("QuickMeet setup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = apiBase, onValueChange = { apiBase = it }, label = { Text("QuickMeet API base URL") }, placeholder = { Text("https://your-api.example.com") }, singleLine = true)
                    OutlinedTextField(value = liveKitUrl, onValueChange = { liveKitUrl = it }, label = { Text("LiveKit server URL") }, placeholder = { Text("wss://your-livekit.example.com") }, singleLine = true)
                    Text("Keep LiveKit API key/secret on the backend only. Do not paste secrets into the Android app.", color = muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.edit().putString("api_base_url", apiBase.trim().trimEnd('/')).putString("livekit_url", liveKitUrl.trim()).apply()
                    showSetup = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSetup = false }) { Text("Cancel") } }
        )
    }
    showModeInfo?.let { mode ->
        AlertDialog(
            onDismissRequest = { showModeInfo = null },
            title = { Text(mode) },
            text = { Text(if (configured) "The screen is ready for the LiveStreamX connection. Room creation and joining will be enabled after the backend endpoints and LiveKit credentials are connected." else "Configure the QuickMeet backend and LiveKit server first. Room creation will be enabled after the server connection is verified.") },
            confirmButton = { TextButton(onClick = { showModeInfo = null; if (!configured) showSetup = true }) { Text(if (configured) "OK" else "Set up") } }
        )
    }
}

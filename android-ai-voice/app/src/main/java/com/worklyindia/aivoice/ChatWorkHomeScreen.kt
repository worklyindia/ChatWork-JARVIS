package com.worklyindia.aivoice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkHomeScreen(
    dark: Boolean,
    onOpenChat: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenVoiceToText: () -> Unit,
    onOpenTextToVoice: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenData: () -> Unit,
    onOpenVision: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenAgentTeam: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenApi: () -> Unit,
    onOpenMobileControl: () -> Unit,
    onOpenPiP: () -> Unit,
) {
    val bg = if (dark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
    val surface = if (dark) Color(0xFF171A1F) else Color.White
    val text = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val sub = if (dark) Color(0xFF9BA3AF) else Color(0xFF66675F)
    val line = if (dark) Color(0xFF2A2F37) else Color(0xFFE3E3DE)
    val accent = Color(0xFFE4572E)
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(primary = accent, background = bg, surface = surface, onSurface = text)
        else lightColorScheme(primary = accent, background = bg, surface = surface, onSurface = text)
    ) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = surface) {
                Text("ChatWork", modifier = Modifier.padding(start = 22.dp, top = 26.dp, bottom = 4.dp), color = text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("JARVIS assistant", modifier = Modifier.padding(start = 22.dp, bottom = 22.dp), color = sub, fontSize = 13.sp)
                HorizontalDivider(color = line)
                DrawerEntry("JARVIS Setup", text, sub) { scope.launch { drawerState.close() }; onOpenSetup() }
                DrawerEntry("AI Vision", text, sub) { scope.launch { drawerState.close() }; onOpenVision() }
                DrawerEntry("Mobile Control", text, sub) { scope.launch { drawerState.close() }; onOpenMobileControl() }
                DrawerEntry("Control Center", text, sub) { scope.launch { drawerState.close() }; onOpenControl() }
                DrawerEntry("Agent Team", text, sub) { scope.launch { drawerState.close() }; onOpenAgentTeam() }
                DrawerEntry("MCP & OAuth", text, sub) { scope.launch { drawerState.close() }; onOpenMcp() }
                DrawerEntry("API Manager", text, sub) { scope.launch { drawerState.close() }; onOpenApi() }
                DrawerEntry("Assistant Tools", text, sub) { scope.launch { drawerState.close() }; onOpenTools() }
                DrawerEntry("AI Model Downloads", text, sub) { scope.launch { drawerState.close() }; onOpenDownloads() }
                DrawerEntry("Text To Voice", text, sub) { scope.launch { drawerState.close() }; onOpenTextToVoice() }
                DrawerEntry("Voice To Text", text, sub) { scope.launch { drawerState.close() }; onOpenVoiceToText() }
                DrawerEntry("Data Collection", text, sub) { scope.launch { drawerState.close() }; onOpenData() }
                DrawerEntry("Picture-in-Picture", text, sub) { scope.launch { drawerState.close() }; onOpenPiP() }
            }
        },
        scrimColor = Color.Black.copy(alpha = 0.48f)
    ) {
        Scaffold(
            containerColor = bg,
            topBar = {
                TopAppBar(
                    title = { Text("ChatWork", color = text, fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        Text("☰", modifier = Modifier.clickable { scope.launch { drawerState.open() } }.padding(horizontal = 18.dp, vertical = 12.dp), color = text, fontSize = 22.sp)
                    },
                    actions = {
                        Text("JARVIS", modifier = Modifier.padding(end = 16.dp).clickable { onOpenSetup() }, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = bg)
                )
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("YOUR AI ASSISTANT", color = sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp)
                        Text("What can I help with?", color = text, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                        Text("Chat, speak, and control your phone with JARVIS.", color = sub, fontSize = 14.sp)
                    }
                }
                item {
                    Card(
                        onClick = onOpenChat,
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = surface),
                        border = androidx.compose.foundation.BorderStroke(1.dp, line)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.size(42.dp).background(accent.copy(alpha = .13f), CircleShape), contentAlignment = Alignment.Center) {
                                    Text("✦", color = accent, fontSize = 23.sp)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Start a conversation", color = text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                    Text("Gemini · Groq · Cloudflare API", color = sub, fontSize = 12.sp)
                                }
                                Text("→", color = text, fontSize = 22.sp)
                            }
                            Surface(color = if (dark) Color(0xFF252B36) else Color(0xFFF2F2EF), shape = RoundedCornerShape(14.dp)) {
                                Text("Message JARVIS…", Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 14.dp), color = sub, fontSize = 14.sp)
                            }
                        }
                    }
                }
                item {
                    Text("QUICK ACTIONS", color = sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                        QuickCard("🎙", "Voice to text", text, sub, surface, line, Modifier.weight(1f), onOpenVoiceToText)
                        QuickCard("🔊", "Text to voice", text, sub, surface, line, Modifier.weight(1f), onOpenTextToVoice)
                        QuickCard("🧰", "Assistant tools", text, sub, surface, line, Modifier.weight(1f), onOpenTools)
                    }
                }
                item {
                    Text("JARVIS WORKSPACE", color = sub, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
                    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceRow("AI Vision", "Understand the screen and camera", text, sub, surface, line, onOpenVision)
                        WorkspaceRow("Mobile Control", "Phone actions and accessibility", text, sub, surface, line, onOpenMobileControl)
                        WorkspaceRow("Control Center", "Manage JARVIS capabilities", text, sub, surface, line, onOpenControl)
                        WorkspaceRow("Agent Team", "Multi-agent task workspace", text, sub, surface, line, onOpenAgentTeam)
                        WorkspaceRow("MCP & OAuth", "Connected tools and permissions", text, sub, surface, line, onOpenMcp)
                        WorkspaceRow("API Manager", "AI providers and API settings", text, sub, surface, line, onOpenApi)
                    }
                }
                item {
                    OutlinedButton(onClick = onOpenSetup, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Text("Open JARVIS Setup")
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun DrawerEntry(label: String, text: Color, sub: Color, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label, color = text, fontSize = 14.sp) },
        selected = false,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp),
        colors = NavigationDrawerItemDefaults.colors(unselectedContainerColor = Color.Transparent)
    )
}

@Composable
private fun QuickCard(icon: String, label: String, text: Color, sub: Color, surface: Color, line: Color, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = surface), border = androidx.compose.foundation.BorderStroke(1.dp, line)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(icon, fontSize = 20.sp)
            Text(label, color = text, fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun WorkspaceRow(title: String, description: String, text: Color, sub: Color, surface: Color, line: Color, onClick: () -> Unit) {
    Card(onClick = onClick, shape = RoundedCornerShape(15.dp), colors = CardDefaults.cardColors(containerColor = surface), border = androidx.compose.foundation.BorderStroke(1.dp, line)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(description, color = sub, fontSize = 12.sp)
            }
            Text("›", color = sub, fontSize = 24.sp)
        }
    }
}

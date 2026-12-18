package com.worklyindia.aivoice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkHomeScreen(
    dark: Boolean,
    onOpenChat: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenVoiceToText: () -> Unit,
    onOpenTextToVoice: () -> Unit,
    onOpenVideoToAudio: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenRoles: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenData: () -> Unit,
    onOpenVision: () -> Unit,
    onOpenControl: () -> Unit,
    onOpenAgentTeam: () -> Unit,
    onOpenTeamMeeting: () -> Unit,
    onOpenMcp: () -> Unit,
    onOpenApi: () -> Unit,
    onOpenPiP: () -> Unit,
) {
    val bg = if (dark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
    val surface = if (dark) Color(0xFF171A1F) else Color.White
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF5F605A)
    val line = if (dark) Color(0xFF2A2F37) else Color(0xFFE3E3DE)
    val accent = Color(0xFFE4572E)
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val date = remember { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date()).uppercase(Locale.getDefault()) }

    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(primary = accent, background = bg, surface = surface, onSurface = ink)
        else lightColorScheme(primary = accent, background = bg, surface = surface, onSurface = ink),
    ) {
        ModalNavigationDrawer(
            drawerState = drawer,
            scrimColor = Color.Black.copy(alpha = 0.48f),
            drawerContent = {
                ModalDrawerSheet(
                    modifier = Modifier.widthIn(max = 320.dp),
                    drawerContainerColor = surface,
                    windowInsets = WindowInsets.statusBars,
                ) {
                    val brandMotion = rememberInfiniteTransition(label = "chatwork-brand-gradient")
                    val gradientShift by brandMotion.animateFloat(
                        initialValue = -320f,
                        targetValue = 640f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 5200, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "chatwork-brand-gradient-shift",
                    )
                    Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 0.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(id = R.drawable.chatwork_logo_remote),
                            contentDescription = "ChatWork logo",
                            modifier = Modifier.size(50.dp),
                        )
                        Text(
                            text = "ChatWork",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
                            style = androidx.compose.ui.text.TextStyle(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF35D7FF),
                                        Color(0xFF477BFF),
                                        Color(0xFF9B5CFF),
                                        Color(0xFFFF58B8),
                                        Color(0xFF35D7FF),
                                    ),
                                    start = Offset(gradientShift, 0f),
                                    end = Offset(gradientShift + 420f, 100f),
                                ),
                            ),
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                    HorizontalDivider(color = line)
                    ChatWorkDrawerRow("New chat", ChatWorkIcons.Chat, dark) { scope.launch { drawer.close() }; onOpenChat() }
                    ChatWorkDrawerRow("JARVIS Manager", ChatWorkIcons.Settings, dark) { scope.launch { drawer.close() }; onOpenSetup() }
                    ChatWorkDrawerRow("API Manager", ChatWorkIcons.Api, dark) { scope.launch { drawer.close() }; onOpenApi() }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = line)
                    Text("PHONE & ASSISTANT", Modifier.padding(start = 22.dp, bottom = 6.dp), color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                    ChatWorkDrawerRow("AI Vision", ChatWorkIcons.Vision, dark) { scope.launch { drawer.close() }; onOpenVision() }
                    ChatWorkDrawerRow("System Permissions", ChatWorkIcons.Shield, dark) { scope.launch { drawer.close() }; onOpenPermissions() }
                    ChatWorkDrawerRow("Memory", ChatWorkIcons.History, dark) { scope.launch { drawer.close() }; onOpenMemory() }
                    ChatWorkDrawerRow("AI Roles", ChatWorkIcons.Agent, dark) { scope.launch { drawer.close() }; onOpenRoles() }
                    ChatWorkDrawerRow("Control Center", ChatWorkIcons.Settings, dark) { scope.launch { drawer.close() }; onOpenControl() }
                    ChatWorkDrawerRow("Agent Team", ChatWorkIcons.Agent, dark) { scope.launch { drawer.close() }; onOpenAgentTeam() }
                    ChatWorkDrawerRow("Team Meeting", ChatWorkIcons.Agent, dark) { scope.launch { drawer.close() }; onOpenTeamMeeting() }
                    ChatWorkDrawerRow("MCP & OAuth", ChatWorkIcons.Shield, dark) { scope.launch { drawer.close() }; onOpenMcp() }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = line)
                    Text("MORE", Modifier.padding(start = 22.dp, bottom = 6.dp), color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                    ChatWorkDrawerRow("AI Model Downloads", ChatWorkIcons.Models, dark) { scope.launch { drawer.close() }; onOpenDownloads() }
                    ChatWorkDrawerRow("Text To Voice", ChatWorkIcons.Voice, dark) { scope.launch { drawer.close() }; onOpenTextToVoice() }
                    ChatWorkDrawerRow("Video To Audio", ChatWorkIcons.Voice, dark) { scope.launch { drawer.close() }; onOpenVideoToAudio() }
                    ChatWorkDrawerRow("Voice To Text", ChatWorkIcons.Voice, dark) { scope.launch { drawer.close() }; onOpenVoiceToText() }
                    ChatWorkDrawerRow("Data Collection", ChatWorkIcons.History, dark) { scope.launch { drawer.close() }; onOpenData() }
                    ChatWorkDrawerRow("Picture-in-Picture", ChatWorkIcons.Phone, dark) { scope.launch { drawer.close() }; onOpenPiP() }
                    Spacer(Modifier.height(16.dp))
                }
            },
        ) {
            Scaffold(
                containerColor = bg,
                topBar = {
                    Row(
                        Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(ChatWorkIcons.Menu, "Open navigation", tint = ink)
                        }
                        Text("ChatWork", Modifier.weight(1f), color = ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = onOpenSetup) {
                            Text("JARVIS", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                },
            ) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(19.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(date, color = muted, fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.1.sp)
                            Text("Today", color = ink, fontSize = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.6).sp)
                            Text("What can I help you with?", color = muted, fontSize = 14.sp)
                        }
                    }
                    item {
                        Card(
                            onClick = onOpenChat,
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = surface),
                            border = androidx.compose.foundation.BorderStroke(1.dp, line),
                        ) {
                            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(accent.copy(alpha = .13f)), contentAlignment = Alignment.Center) {
                                    Icon(ChatWorkIcons.Sparkles, null, tint = accent, modifier = Modifier.size(25.dp))
                                }
                                Column(Modifier.weight(1f).padding(start = 13.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text("Start a conversation", color = ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Gemini · Groq · Cloudflare API", color = muted, fontSize = 12.sp)
                                }
                                Icon(ChatWorkIcons.Chevron, null, tint = muted)
                            }
                        }
                    }
                    item {
                        Text("TRY IT NOW", color = muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                        Column(Modifier.padding(top = 9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HomeAction("AI Vision", "Understand your screen", ChatWorkIcons.Vision, ink, muted, surface, line, Modifier.weight(1f), onOpenVision)
                                HomeAction("System Permissions", "Manage Android access", ChatWorkIcons.Shield, ink, muted, surface, line, Modifier.weight(1f), onOpenPermissions)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HomeAction("Memory", "Personal memories & search", ChatWorkIcons.History, ink, muted, surface, line, Modifier.weight(1f), onOpenMemory)
                                HomeAction("AI Roles", "Roles, rules & files", ChatWorkIcons.Agent, ink, muted, surface, line, Modifier.weight(1f), onOpenRoles)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HomeAction("Voice to Text", "Speech recognition", ChatWorkIcons.Voice, ink, muted, surface, line, Modifier.weight(1f), onOpenVoiceToText)
                                HomeAction("Text to Voice", "Natural voice output", ChatWorkIcons.Voice, ink, muted, surface, line, Modifier.weight(1f), onOpenTextToVoice)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                HomeAction("AI Model Downloads", "Speech & memory models", ChatWorkIcons.Models, ink, muted, surface, line, Modifier.weight(1f), onOpenDownloads)
                                HomeAction("Control Center", "JARVIS capabilities", ChatWorkIcons.Settings, ink, muted, surface, line, Modifier.weight(1f), onOpenControl)
                            }
                        }
                    }
                    item {
                        Text("JARVIS WORKSPACE", color = muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                        Column(Modifier.padding(top = 9.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceRow("Control Center", "Manage assistant capabilities", ChatWorkIcons.Settings, ink, muted, surface, line, onOpenControl)
                            WorkspaceRow("Agent Team", "Multi-agent task workspace", ChatWorkIcons.Agent, ink, muted, surface, line, onOpenAgentTeam)
                            WorkspaceRow("MCP & OAuth", "Connected tools and permissions", ChatWorkIcons.Shield, ink, muted, surface, line, onOpenMcp)
                            WorkspaceRow("AI API Manager", "Provider keys and fallback order", ChatWorkIcons.Api, ink, muted, surface, line, onOpenApi)
                            WorkspaceRow("Data Collection", "Local diagnostics and data controls", ChatWorkIcons.History, ink, muted, surface, line, onOpenData)
                            WorkspaceRow("Picture-in-Picture", "Keep JARVIS in a floating window", ChatWorkIcons.Phone, ink, muted, surface, line, onOpenPiP)
                        }
                    }
                    item {
                        OutlinedButton(onClick = onOpenSetup, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp)) {
                            Icon(ChatWorkIcons.Settings, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Open JARVIS Manager")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeAction(
    title: String, subtitle: String, icon: ImageVector, ink: Color, muted: Color, surface: Color, line: Color,
    modifier: Modifier, onClick: () -> Unit,
) {
    Card(
        onClick = onClick, modifier = modifier,
        shape = RoundedCornerShape(17.dp),
        colors = CardDefaults.cardColors(containerColor = surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, line),
    ) {
        Column(Modifier.fillMaxWidth().heightIn(min = 105.dp).padding(13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Icon(icon, null, tint = ink, modifier = Modifier.size(22.dp))
            Text(title, color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun WorkspaceRow(
    title: String, description: String, icon: ImageVector, ink: Color, muted: Color, surface: Color, line: Color,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick, shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, line),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = muted, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(description, color = muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(ChatWorkIcons.Chevron, null, tint = muted, modifier = Modifier.size(18.dp))
        }
    }
}

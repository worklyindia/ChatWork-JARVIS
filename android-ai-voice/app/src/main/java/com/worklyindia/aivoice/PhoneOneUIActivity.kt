package com.worklyindia.aivoice

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class PhoneOneUIActivity : ComponentActivity() {
    private val messagesPackage = "com.anindra.messages"
    private val messagesReleases = "https://github.com/an1ndra/Messages/releases"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        setContent {
            PhoneOneUIHome(
                dark = dark,
                onBack = { finish() },
                onPhone = { openCallHistory() },
                onDialer = { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))) },
                onContacts = { startActivity(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)) },
                onMessages = { openMessages() },
                onSettings = { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) },
            )
        }
    }

    private fun openCallHistory() {
        val callLog = Intent(Intent.ACTION_VIEW, Uri.parse("content://call_log/calls"))
        try {
            startActivity(callLog)
        } catch (_: Exception) {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
        }
    }

    private fun openMessages() {
        val launchIntent = packageManager.getLaunchIntentForPackage(messagesPackage)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            Toast.makeText(
                this,
                "Install the Messages companion APK to open the complete inbox and chat interface.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(messagesReleases)))
        }
    }
}

@Composable
private fun PhoneOneUIHome(
    dark: Boolean,
    onBack: () -> Unit,
    onPhone: () -> Unit,
    onDialer: () -> Unit,
    onContacts: () -> Unit,
    onMessages: () -> Unit,
    onSettings: () -> Unit,
) {
    val background = if (dark) Color(0xFF101114) else Color(0xFFF4F5F7)
    val surface = if (dark) Color(0xFF202329) else Color.White
    val foreground = if (dark) Color(0xFFF4F5F7) else Color(0xFF17191D)
    val secondary = if (dark) Color(0xFFAEB4BE) else Color(0xFF69717D)
    val blue = if (dark) Color(0xFF9BBEFF) else Color(0xFF1769D2)
    MaterialTheme(colorScheme = if (dark) androidx.compose.material3.darkColorScheme(
        primary = blue, background = background, surface = surface, onSurface = foreground
    ) else androidx.compose.material3.lightColorScheme(
        primary = blue, background = background, surface = surface, onSurface = foreground
    )) {
        var showInfo by remember { mutableStateOf(false) }
        Scaffold(containerColor = background) { insets ->
            Column(
                Modifier.fillMaxSize()
                    .padding(insets)
                    .background(background)
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 20.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp, start = 18.dp, end = 18.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("‹", color = foreground, fontSize = 34.sp, modifier = Modifier.clickable(onClick = onBack).padding(end = 14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Phone", color = foreground, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        Text("One UI 8.5 style", color = secondary, fontSize = 12.sp)
                    }
                    Text("⋮", color = foreground, fontSize = 25.sp, modifier = Modifier.clickable { showInfo = true }.padding(8.dp))
                }
                Text("Your communication", color = foreground, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PhoneFeatureCard("Phone", "Recent incoming, outgoing and missed calls", "☎", surface, foreground, secondary, blue, onPhone)
                    PhoneFeatureCard("Keypad", "Dial a number and place a call", "⌨", surface, foreground, secondary, blue, onDialer)
                    PhoneFeatureCard("Contacts", "Search and open your device contacts", "◉", surface, foreground, secondary, blue, onContacts)
                    PhoneFeatureCard("Messages", "SMS and MMS · Complete Messages app interface", "✉", surface, foreground, secondary, blue, onMessages)
                }
                Text("More", color = foreground, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 20.dp, top = 22.dp, bottom = 12.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    PhoneFeatureCard("Phone settings", "Open calling, SIM and device settings", "⚙", surface, foreground, secondary, blue, onSettings)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        if (showInfo) {
            AlertDialog(
                onDismissRequest = { showInfo = false },
                title = { Text("Phone One UI 8.5") },
                text = { Text("Phone, Keypad and Contacts continue to use your device's calling and contacts apps. Messages opens the original cloned Messages companion app.") },
                confirmButton = { TextButton(onClick = { showInfo = false }) { Text("OK") } }
            )
        }
    }
}

@Composable
private fun PhoneFeatureCard(
    title: String,
    subtitle: String,
    symbol: String,
    surface: Color,
    foreground: Color,
    secondary: Color,
    accent: Color,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 19.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.size(52.dp).background(accent.copy(alpha = 0.13f), CircleShape),
                contentAlignment = Alignment.Center
            ) { Text(symbol, color = accent, fontSize = 25.sp) }
            Column(Modifier.weight(1f).padding(start = 15.dp)) {
                Text(title, color = foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = secondary, fontSize = 11.sp)
            }
            Text("›", color = secondary, fontSize = 28.sp)
        }
    }
}

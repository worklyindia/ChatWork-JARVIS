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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
                onDialer = { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))) },
                onContacts = { startActivity(Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)) },
                onMessages = { openMessages() },
            )
        }
    }

    private fun openMessages() {
        val launchIntent = packageManager.getLaunchIntentForPackage(messagesPackage)
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            Toast.makeText(
                this,
                "Install the ChatWork Messages companion APK to open the full Messages interface.",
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
    onDialer: () -> Unit,
    onContacts: () -> Unit,
    onMessages: () -> Unit,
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
                Modifier.fillMaxSize().padding(insets).background(background).statusBarsPadding().navigationBarsPadding()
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
                    PhoneFeatureCard("Messages", "SMS and MMS · Full Messages app interface", "✉", surface, foreground, secondary, blue, onMessages)
                    PhoneFeatureCard("Keypad", "Make a call using the system dialer", "⌨", surface, foreground, secondary, blue, onDialer)
                    PhoneFeatureCard("Contacts", "Open your device contacts", "◉", surface, foreground, secondary, blue, onContacts)
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    "Messages opens the original an1ndra/Messages app. Install its companion APK once to use its complete inbox and conversation UI here.",
                    color = secondary, fontSize = 12.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 22.dp)
                )
            }
        }
        if (showInfo) {
            AlertDialog(
                onDismissRequest = { showInfo = false },
                title = { Text("Phone One UI 8.5") },
                text = { Text("The Messages option launches the upstream Messages companion app. It keeps its original SMS features and screens.") },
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

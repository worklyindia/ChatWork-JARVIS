package com.worklyindia.aivoice.openuiphone.ui.screen

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.ChatWorkAmbientBackground
import com.worklyindia.aivoice.openuiphone.service.InCallManager
import com.worklyindia.aivoice.openuiphone.model.ContactItem
import com.worklyindia.aivoice.openuiphone.ui.components.ContactDetailView
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerRed
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActiveCallScreen(
  modifier: Modifier = Modifier,
  contacts: List<ContactItem> = emptyList()
) {
  val activeCall by InCallManager.activeCall.collectAsState()
  val context = LocalContext.current

  if (activeCall == null) return

  val call = activeCall!!
  val callDark = androidx.compose.foundation.isSystemInDarkTheme()
  val callBackground = if (callDark) Color(0xFF0E1013) else Color(0xFFF2F2EF)
  var showDtmfDialpad by remember { mutableStateOf(false) }
  var showAddCallDialog by remember { mutableStateOf(false) }
  var additionalCallNumber by remember { mutableStateOf("") }
  var contactSearch by remember { mutableStateOf("") }
  var showMoreMenu by remember { mutableStateOf(false) }
  var showContactDetailsDialog by remember { mutableStateOf(false) }
  var showConnectedCallsSheet by remember { mutableStateOf(false) }
  var connectedCallDetails by remember { mutableStateOf<List<InCallManager.ConnectedCallInfo>>(emptyList()) }
  var selectedCallInfo by remember { mutableStateOf<InCallManager.ConnectedCallInfo?>(null) }
  var viewContactItem by remember { mutableStateOf<ContactItem?>(null) }
  val isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE
  var showAudioRoutePicker by remember { mutableStateOf(false) }

  val photoBitmap = remember(call.photoUri) {
    if (!call.photoUri.isNullOrEmpty()) {
      try {
        val stream = context.contentResolver.openInputStream(Uri.parse(call.photoUri))
        BitmapFactory.decodeStream(stream)?.asImageBitmap()
      } catch (_: Exception) {
        null
      }
    } else null
  }

  val formattedDuration = remember(call.durationSeconds, call.state) {
    when (call.state) {
      Call.STATE_DIALING, Call.STATE_CONNECTING -> "Calling..."
      Call.STATE_RINGING -> "Incoming call"
      Call.STATE_ACTIVE -> {
        val mins = call.durationSeconds / 60
        val secs = call.durationSeconds % 60
        val hours = mins / 60
        if (hours > 0) {
          String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, mins % 60, secs)
        } else {
          String.format(Locale.getDefault(), "%02d:%02d", mins, secs)
        }
      }
      Call.STATE_HOLDING -> "On hold"
      else -> "Ending call..."
    }
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(callBackground)
      .testTag("active_call_screen")
  ) {
    ChatWorkAmbientBackground(dark = callDark, modifier = Modifier.fillMaxSize())

    Column(
      modifier = Modifier
        .fillMaxSize()
        
        .padding(start = 24.dp, end = 24.dp, top = 0.dp, bottom = 16.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(top = 0.dp)
      ) {
        Text(
          text = call.name.ifEmpty { call.number },
          fontSize = 32.sp,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
          text = "${englishPhoneType(call.phoneType)} ${call.number}",
          fontSize = 15.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(14.dp))
        Box(
          modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(Color.Transparent),
          contentAlignment = Alignment.Center
        ) {
          if (photoBitmap != null) {
            Image(
              bitmap = photoBitmap,
              contentDescription = "Contact profile photo",
              modifier = Modifier.fillMaxSize().clip(CircleShape),
              contentScale = ContentScale.Crop
            )
          } else {
            Image(
              painter = painterResource(R.drawable.ic_chatwork_logo_foreground),
              contentDescription = "ChatWork profile logo",
              modifier = Modifier.fillMaxSize().padding(12.dp),
              contentScale = ContentScale.Fit
            )
          }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
          text = formattedDuration,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
          fontSize = 16.sp,
          fontWeight = FontWeight.Medium
        )
        if (call.callCount > 1) {
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = if (call.mergeAvailable) "${call.callCount} calls · Ready to merge" else "${call.callCount} calls · One call may be on hold",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
          )
        }
      }

      Spacer(modifier = Modifier.weight(1f))

      if (call.state == Call.STATE_RINGING) {
        Spacer(modifier = Modifier.weight(1f))

        val declineText = "Decline"
        val answerText = "Answer"

        // Large Decline and Answer Buttons for Incoming Call
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 24.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          // Decline Button (Red)
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
              .clickable { InCallManager.rejectCall() }
              .testTag("reject_incoming_call_button")
          ) {
            Box(
              modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(DialerRed),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.CallEnd,
                contentDescription = declineText,
                tint = Color.White,
                modifier = Modifier.size(38.dp)
              )
            }
            Text(
              text = declineText,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              color = Color.White
            )
          }

          // Answer Button (Green)
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
              .clickable { InCallManager.answerCall() }
              .testTag("answer_incoming_call_button")
          ) {
            Box(
              modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(DialerGreen),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.Call,
                contentDescription = answerText,
                tint = Color.White,
                modifier = Modifier.size(38.dp)
              )
            }
            Text(
              text = answerText,
              fontSize = 15.sp,
              fontWeight = FontWeight.Medium,
              color = Color.White
            )
          }
        }

        Spacer(modifier = Modifier.height(20.dp))
      } else {
        Spacer(modifier = Modifier.height(24.dp))
        // Active / Outgoing Call Controls (Original 6 Buttons)
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
          ) {
            CallGridButton(
              icon = Icons.Rounded.Add,
              label = stringResource(R.string.opui_add_call),
              isActive = false,
              onClick = { showAddCallDialog = true }
            )

            CallGridButton(
              icon = if (call.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
              label = if (call.isMuted) stringResource(R.string.opui_mic_on) else stringResource(R.string.opui_mic_off),
              isActive = call.isMuted,
              activeBgColor = MaterialTheme.colorScheme.primaryContainer,
              activeIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
              onClick = { if (!InCallManager.toggleMute()) android.widget.Toast.makeText(context, "Call audio service is unavailable. Reopen the ChatWork call screen.", android.widget.Toast.LENGTH_SHORT).show() }
            )

            CallGridButton(
              icon = if (call.isBluetoothConnected) Icons.Rounded.Bluetooth else Icons.Rounded.Headset,
              label = if (call.isBluetoothConnected) {
                val devName = call.bluetoothDeviceName ?: stringResource(R.string.opui_bluetooth)
                if (devName.length > 12) devName.take(10) + "..." else "$devName >"
              } else stringResource(R.string.opui_speaker) + " >",
              isActive = call.isBluetoothConnected,
              activeBgColor = Color(0xFF1B8A44),
              activeIconColor = Color.White,
              onClick = { showAudioRoutePicker = true }
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
          ) {
            CallGridButton(
              icon = if (call.isSpeakerOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
              label = stringResource(R.string.opui_speaker),
              isActive = call.isSpeakerOn,
              activeBgColor = Color.White,
              activeIconColor = Color.Black,
              onClick = { if (!InCallManager.toggleSpeaker()) android.widget.Toast.makeText(context, "Call audio service is unavailable. Reopen the ChatWork call screen.", android.widget.Toast.LENGTH_SHORT).show() }
            )

            CallGridButton(
              icon = Icons.Rounded.Dialpad,
              label = stringResource(R.string.opui_keypad),
              isActive = showDtmfDialpad,
              onClick = { showDtmfDialpad = !showDtmfDialpad }
            )

            CallGridButton(
              icon = Icons.Rounded.MoreVert,
              label = stringResource(R.string.opui_more),
              isActive = showMoreMenu,
              onClick = { showMoreMenu = true }
            )
          }
        }

        Spacer(modifier = Modifier.height(36.dp))

        val isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE
        val endCallShape = if (isM3E) RoundedCornerShape(32.dp) else CircleShape
        val endCallModifier = if (isM3E) Modifier.size(width = 130.dp, height = 64.dp) else Modifier.size(72.dp)

        Box(
          modifier = endCallModifier
            .clip(endCallShape)
            .background(DialerRed)
            .clickable { InCallManager.endCall() }
            .testTag("end_call_button"),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.CallEnd,
            contentDescription = stringResource(R.string.opui_end_call),
            tint = Color.White,
            modifier = Modifier.size(36.dp)
          )
        }

        Spacer(modifier = Modifier.height(16.dp))
      }
    }

    AnimatedVisibility(
      visible = showDtmfDialpad,
      enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
      exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
      modifier = Modifier.align(Alignment.BottomCenter)
    ) {
      InCallDtmfDialpad(
        dtmfDigits = call.dtmfDigits,
        dtmfStatus = call.dtmfStatus,
        onDigitClick = { digit ->
          InCallManager.sendDtmfDigit(digit[0])
        },
        onClearDigits = { InCallManager.clearDtmfDigits() },
        onDismiss = { showDtmfDialpad = false }
      )
    }

    if (showMoreMenu) {
      ModalBottomSheet(
        onDismissRequest = { showMoreMenu = false },
        containerColor = MaterialTheme.colorScheme.background
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
        ) {
          Text(
            text = stringResource(R.string.opui_call_options),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp, start = 8.dp)
          )

          if (call.mergeAvailable) {
            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
              showMoreMenu = false
              InCallManager.mergeCalls(context)
            }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Rounded.Call, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
              Spacer(Modifier.width(16.dp))
              Text("Merge calls", color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
          }
          if (InCallManager.canSwapCalls()) {
            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
              showMoreMenu = false
              InCallManager.swapCalls(context)
            }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Rounded.Call, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
              Spacer(Modifier.width(16.dp))
              Text("Swap calls", color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
          }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable {
                showMoreMenu = false
                connectedCallDetails = InCallManager.connectedCallDetails(context)
                if (connectedCallDetails.isEmpty()) {
                  selectedCallInfo = InCallManager.ConnectedCallInfo(
                    number = call.number,
                    name = call.name,
                    stateLabel = "Connected",
                    phoneAccountLabel = ""
                  )
                }
                showConnectedCallsSheet = true
              }
              .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Rounded.Person,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
              text = stringResource(R.string.opui_view_contact),
              color = MaterialTheme.colorScheme.onSurface,
              fontSize = 16.sp,
              fontWeight = FontWeight.Medium
            )
          }

          Spacer(modifier = Modifier.height(8.dp))

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .clickable {
                showMoreMenu = false
                com.worklyindia.aivoice.openuiphone.util.SmsHelper.openSmsConversation(context, call.number)
              }
              .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Icon(
              imageVector = Icons.Rounded.Send,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Text(
              text = stringResource(R.string.opui_send_message),
              color = MaterialTheme.colorScheme.onSurface,
              fontSize = 16.sp,
              fontWeight = FontWeight.Medium
            )
          }

          Spacer(modifier = Modifier.height(24.dp))
        }
      }
    }

    if (showConnectedCallsSheet) {
      ModalBottomSheet(
        onDismissRequest = { showConnectedCallsSheet = false },
        containerColor = MaterialTheme.colorScheme.background
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
          Text(
            text = "Connected call details",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 12.dp)
          )
          val entries = connectedCallDetails.ifEmpty {
            listOf(InCallManager.ConnectedCallInfo(call.number, call.name, "Connected", ""))
          }
          entries.forEachIndexed { index, entry ->
            Row(
              modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable {
                  selectedCallInfo = entry
                  showConnectedCallsSheet = false
                  val contact = runCatching {
                    com.worklyindia.aivoice.openuiphone.repository.ContactsRepository.findContactForNumber(context, entry.number)
                  }.getOrNull()
                  if (contact != null) viewContactItem = contact else showContactDetailsDialog = true
                }
                .padding(vertical = 14.dp, horizontal = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
              Spacer(Modifier.width(14.dp))
              Column(Modifier.weight(1f)) {
                Text(entry.name.ifBlank { entry.number }, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(entry.number, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Text(entry.stateLabel + if (entry.phoneAccountLabel.isNotBlank()) " · SIM ${entry.phoneAccountLabel}" else "", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
              }
            }
            if (index < entries.lastIndex) androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
          }
          Spacer(Modifier.height(20.dp))
        }
      }
    }

    if (showAudioRoutePicker) {
      ModalBottomSheet(
        onDismissRequest = { showAudioRoutePicker = false },
        containerColor = MaterialTheme.colorScheme.background
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp)
        ) {
          Text(
            text = stringResource(R.string.opui_audio_source),
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 16.dp, start = 8.dp)
          )

          AudioRouteItem(
            title = stringResource(R.string.opui_earpiece),
            icon = Icons.Rounded.Headset,
            isSelected = !call.isSpeakerOn && !call.isBluetoothConnected,
            onClick = {
              InCallManager.setAudioRoute(CallAudioState.ROUTE_WIRED_OR_EARPIECE)
              showAudioRoutePicker = false
            }
          )

          AudioRouteItem(
            title = stringResource(R.string.opui_speakerphone),
            icon = Icons.Rounded.VolumeUp,
            isSelected = call.isSpeakerOn,
            onClick = {
              InCallManager.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
              showAudioRoutePicker = false
            }
          )

          if (call.bluetoothDeviceName != null || call.isBluetoothConnected) {
            AudioRouteItem(
              title = call.bluetoothDeviceName ?: stringResource(R.string.opui_bluetooth),
              icon = Icons.Rounded.Bluetooth,
              isSelected = call.isBluetoothConnected,
              onClick = {
                InCallManager.setAudioRoute(CallAudioState.ROUTE_BLUETOOTH)
                showAudioRoutePicker = false
              }
            )
          }

          Spacer(modifier = Modifier.height(24.dp))
        }
      }
    }

    if (showAddCallDialog) {
      ModalBottomSheet(
        onDismissRequest = { showAddCallDialog = false; contactSearch = "" },
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 16.dp, bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          Text("Add call", color = MaterialTheme.colorScheme.onSurface, fontSize = 20.sp, fontWeight = FontWeight.Bold)
          OutlinedTextField(
            value = additionalCallNumber,
            onValueChange = { additionalCallNumber = it.filter { ch -> ch.isDigit() || ch in "+*#" }.take(24) },
            label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth()
          )
          OutlinedTextField(
            value = contactSearch, onValueChange = { contactSearch = it },
            label = { Text("Search saved contacts") }, singleLine = true, modifier = Modifier.fillMaxWidth()
          )
          val matches = contacts.filter {
            contactSearch.isBlank() || it.name.contains(contactSearch, ignoreCase = true) || it.number.contains(contactSearch)
          }.take(30)
          Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 340.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(0.dp)
          ) {
            matches.forEach { contact ->
              Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                  .clickable { additionalCallNumber = contact.number }
                  .padding(horizontal = 8.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Column(Modifier.weight(1f)) {
                  Text(contact.name, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                  Text(contact.number, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text(if (additionalCallNumber == contact.number) "Selected" else "Select",
                  color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
              }
            }
            if (matches.isEmpty()) Text("No saved contact found", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
          }
          Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
              val numberToSave = additionalCallNumber.trim()
              if (numberToSave.isNotBlank()) {
                val intent = Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                  .putExtra(ContactsContract.Intents.Insert.PHONE, numberToSave)
                runCatching { context.startActivity(intent) }
                  .onFailure { android.widget.Toast.makeText(context, "Could not open contact save screen.", android.widget.Toast.LENGTH_LONG).show() }
              }
            }, enabled = additionalCallNumber.isNotBlank()) { Text("Save contact") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { showAddCallDialog = false; contactSearch = "" }) { Text("Cancel") }
            Button(enabled = additionalCallNumber.isNotBlank(), onClick = {
              val number = additionalCallNumber.trim()
              showAddCallDialog = false
              additionalCallNumber = ""
              contactSearch = ""
              InCallManager.startAdditionalCall(context, number)
            }) { Text("Call") }
          }
        }
      }
    }
    viewContactItem?.let { contact ->
      Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ContactDetailView(
          contact = contact,
          isM3E = isM3E,
          onBack = { viewContactItem = null },
          onCall = { number, _, _ -> InCallManager.startAdditionalCall(context, number) },
          onMessage = { number ->
            runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number"))) }
          },
          onEdit = {
            val editUri = android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contact.id)
            runCatching { context.startActivity(Intent(Intent.ACTION_EDIT, editUri)) }
          },
          onChanged = {},
          onDeleted = { viewContactItem = null }
        )
      }
    }
    if (showContactDetailsDialog) {
      ContactDetailsDialog(
        name = selectedCallInfo?.name ?: call.name,
        number = selectedCallInfo?.number ?: call.number,
        phoneType = selectedCallInfo?.stateLabel ?: call.phoneType,
        photoBitmap = if (selectedCallInfo?.number == null || selectedCallInfo?.number == call.number) photoBitmap else null,
        onDismiss = { showContactDetailsDialog = false; selectedCallInfo = null }
      )
    }
  }
}

@Composable
private fun CallGridButton(
  icon: ImageVector,
  label: String,
  isActive: Boolean,
  activeBgColor: Color = Color.White,
  activeIconColor: Color = Color.Black,
  onClick: () -> Unit
) {
  val isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE
  val buttonShape = if (isM3E) RoundedCornerShape(20.dp) else CircleShape
  val resolvedActiveBg = if (isM3E) MaterialTheme.colorScheme.primaryContainer else activeBgColor
  val resolvedActiveIcon = if (isM3E) MaterialTheme.colorScheme.onPrimaryContainer else activeIconColor
  val resolvedInactiveBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
  val resolvedInactiveIcon = MaterialTheme.colorScheme.onSurfaceVariant

  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = Modifier.width(96.dp)
  ) {
    Box(
      modifier = Modifier
        .size(64.dp)
        .clip(buttonShape)
        .background(if (isActive) resolvedActiveBg else resolvedInactiveBg)
        .clickable { onClick() },
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = if (isActive) resolvedActiveIcon else resolvedInactiveIcon,
        modifier = Modifier.size(28.dp)
      )
    }

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = label,
      fontSize = 12.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      lineHeight = 15.sp
    )
  }
}

@Composable
private fun AudioRouteItem(
  title: String,
  icon: ImageVector,
  isSelected: Boolean,
  onClick: () -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
      .clickable { onClick() }
      .padding(14.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(24.dp)
    )
    Spacer(modifier = Modifier.width(16.dp))
    Text(
      text = title,
      color = MaterialTheme.colorScheme.onSurface,
      fontSize = 16.sp,
      fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
      modifier = Modifier.weight(1f)
    )
    if (isSelected) {
      Text(
        text = "✓",
        color = DialerGreen,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

@Composable
private fun InCallDtmfDialpad(
  dtmfDigits: String,
  dtmfStatus: String,
  onDigitClick: (String) -> Unit,
  onClearDigits: () -> Unit,
  onDismiss: () -> Unit
) {
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .padding(12.dp),
    shape = RoundedCornerShape(28.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(20.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = stringResource(R.string.opui_keypad),
          color = MaterialTheme.colorScheme.onSurface,
          fontSize = 16.sp,
          fontWeight = FontWeight.Bold
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
          TextButton(onClick = onClearDigits, enabled = dtmfDigits.isNotEmpty()) {
            Text("Clear", color = MaterialTheme.colorScheme.primary)
          }
          TextButton(onClick = onDismiss) {
            Text(text = stringResource(R.string.opui_hide), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
          }
        }
      }

      Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Text(
          text = if (dtmfDigits.isNotEmpty()) "Last key pressed: ${dtmfDigits.last()}" else "No IVR key pressed yet",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 12.sp,
          textAlign = TextAlign.Center
        )
        Text(
          text = dtmfDigits.ifEmpty { "—" },
          color = if (dtmfDigits.isNotEmpty()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 26.sp,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
          modifier = Modifier.padding(top = 4.dp)
        )
      }

      if (dtmfStatus.isNotBlank()) {
        Text(dtmfStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, textAlign = TextAlign.Center)
      }

      Spacer(modifier = Modifier.height(12.dp))

      val buttons = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf("*", "0", "#")
      )

      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        buttons.forEach { row ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
          ) {
            row.forEach { digit ->
              Box(
                modifier = Modifier
                  .size(64.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.surfaceVariant)
                  .clickable {
                    onDigitClick(digit)
                  },
                contentAlignment = Alignment.Center
              ) {
                Text(
                  text = digit,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  fontSize = 24.sp,
                  fontWeight = FontWeight.SemiBold
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun englishPhoneType(value: String): String = when {
  value.contains("мобиль", ignoreCase = true) || value.contains("mobile", ignoreCase = true) -> "Mobile phone"
  value.contains("дом", ignoreCase = true) || value.contains("home", ignoreCase = true) -> "Home"
  value.contains("раб", ignoreCase = true) || value.contains("work", ignoreCase = true) -> "Work"
  value.contains("факс", ignoreCase = true) || value.contains("fax", ignoreCase = true) -> "Fax"
  value.isBlank() -> "Mobile phone"
  else -> value.takeIf { it.none { ch -> ch in 'А'..'я' || ch in 'Ё'..'ё' } } ?: "Phone"
}

@Composable
private fun ContactDetailsDialog(
  name: String,
  number: String,
  phoneType: String,
  photoBitmap: androidx.compose.ui.graphics.ImageBitmap?,
  onDismiss: () -> Unit
) {
  Card(
    modifier = Modifier
      .fillMaxWidth(0.85f)
      .padding(16.dp),
    shape = RoundedCornerShape(28.dp),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background)
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally
    ) {
      if (photoBitmap != null) {
        Image(
          bitmap = photoBitmap,
          contentDescription = null,
          modifier = Modifier
            .size(80.dp)
            .clip(CircleShape),
          contentScale = ContentScale.Crop
        )
      } else {
        Box(
          modifier = Modifier
            .size(80.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.Person,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp)
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      Text(
        text = name,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center
      )

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = "${englishPhoneType(phoneType)} $number",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 14.sp,
        textAlign = TextAlign.Center
      )

      Spacer(modifier = Modifier.height(24.dp))

      TextButton(
        onClick = onDismiss,
        modifier = Modifier.fillMaxWidth()
      ) {
        Text(text = stringResource(R.string.opui_close), color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
      }
    }
  }
}

package com.worklyindia.aivoice.openuiphone.ui.components

import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CallMissed
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.worklyindia.aivoice.openuiphone.model.ContactItem
import com.worklyindia.aivoice.openuiphone.repository.ContactDetails
import com.worklyindia.aivoice.openuiphone.repository.ContactsRepository
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.util.BlockedNumbers
import com.worklyindia.aivoice.openuiphone.util.ContactTrashStore

@Composable
fun ContactDetailView(
  contact: ContactItem,
  isM3E: Boolean,
  bottomContentPadding: Dp = 0.dp,
  onBack: () -> Unit,
  onCall: (number: String, name: String?, photoUri: String?) -> Unit,
  onMessage: (number: String) -> Unit,
  onEdit: () -> Unit,
  onChanged: () -> Unit,
  onDeleted: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  fun copyOnLongPress(text: String): Modifier = Modifier.combinedClickable(
    onClick = {},
    onLongClick = {
      val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
      clipboard.setPrimaryClip(ClipData.newPlainText("Contact detail", text))
      android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
    }
  )
  var details by remember(contact.id) { mutableStateOf<ContactDetails?>(null) }
  var history by remember(contact.id) {
    mutableStateOf<List<com.worklyindia.aivoice.openuiphone.repository.ContactCallHistoryEntry>>(emptyList())
  }
  var version by remember { mutableStateOf(0) }
  var showDeleteDialog by remember { mutableStateOf(false) }
  // null = read the actual state from storage, true/false = just toggled
  var blockedOverride by remember(contact.id) { mutableStateOf<Boolean?>(null) }

  LaunchedEffect(contact.id, version) {
    val loaded = withContext(Dispatchers.IO) { ContactsRepository.loadDetails(context, contact.id) }
    details = loaded
    val numberForHistory = loaded?.phones?.firstOrNull()?.number
      ?: contact.number
    history = withContext(Dispatchers.IO) {
      com.worklyindia.aivoice.openuiphone.repository.CallHistoryRepository.loadForNumber(context, numberForHistory)
    }
  }

  val data = details
  val displayName = data?.name?.takeIf { it.isNotBlank() } ?: contact.name
  val photoUri = data?.photoUri ?: contact.photoUri
  val primaryNumber = data?.phones?.firstOrNull()?.number ?: contact.number
  val isFavorite = data?.isFavorite ?: contact.isFavorite
  val isBlocked = blockedOverride ?: BlockedNumbers.isBlocked(context, primaryNumber)


  val background = if (com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppWallpaperActive.current) {
    Color.Transparent
  } else if (isM3E) {
    MaterialTheme.colorScheme.background
  } else if (isSystemInDarkTheme()) {
    com.worklyindia.aivoice.openuiphone.ui.theme.PureBlackBackground
  } else {
    com.worklyindia.aivoice.openuiphone.ui.theme.LightBackground
  }

  Box(modifier = modifier.fillMaxSize().background(background)) {
    Column(
      modifier = Modifier.fillMaxSize()
    ) {
      // Top bar: back on the left, edit pencil on the right.
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(44.dp)
          .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("contact_detail_back")) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Back",
            tint = MaterialTheme.colorScheme.onBackground
          )
        }

        Spacer(modifier = Modifier.weight(1f))

        if (isM3E) {
          IconButton(
            onClick = {
              ContactsRepository.setFavorite(context, contact.id, !isFavorite)
              version++
              onChanged()
            }
          ) {
            Icon(
              imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
              contentDescription = "Favorites",
              tint = if (isFavorite) Color(0xFFFFB800) else MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        IconButton(onClick = onEdit, modifier = Modifier.testTag("contact_detail_edit")) {
          Icon(
            imageVector = Icons.Rounded.Edit,
            contentDescription = "Edit",
            tint = MaterialTheme.colorScheme.onBackground
          )
        }
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Spacer(modifier = Modifier.height(8.dp))

        ContactAvatar(
          name = displayName,
          photoUri = photoUri,
          size = if (isM3E) 108.dp else 116.dp,
          shape = CircleShape,
          number = primaryNumber
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
          text = displayName,
          color = MaterialTheme.colorScheme.onBackground,
          fontSize = 26.sp,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center,
          modifier = copyOnLongPress(displayName)
        )

        if (primaryNumber.isNotBlank()) {
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = primaryNumber,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = copyOnLongPress(primaryNumber)
          )
        }

        Spacer(modifier = Modifier.height(22.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically
        ) {
          DetailRoundAction(
            icon = Icons.Rounded.Phone,
            label = "Call",
            isM3E = isM3E,
            containerColor = if (isM3E) MaterialTheme.colorScheme.primaryContainer else DialerGreen,
            contentColor = if (isM3E) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
            onClick = { onCall(primaryNumber, displayName, photoUri) }
          )
          DetailRoundAction(
            icon = Icons.Rounded.ChatBubble,
            label = "Message",
            isM3E = isM3E,
            containerColor = if (isM3E) MaterialTheme.colorScheme.secondaryContainer else Color(0xFF2A7FF6),
            contentColor = if (isM3E) MaterialTheme.colorScheme.onSecondaryContainer else Color.White,
            onClick = { onMessage(primaryNumber) }
          )
        }

        Spacer(modifier = Modifier.height(24.dp))

        data?.email?.takeIf { it.isNotBlank() }?.let { emailAddress ->
          Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).combinedClickable(
              onClick = {},
              onLongClick = {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Email", emailAddress))
                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
              }
            )
          ) {
            Column(modifier = Modifier.padding(16.dp)) {
              Text("Email", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
              Text(emailAddress, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, modifier = copyOnLongPress(emailAddress))
            }
          }
        }
        data?.extraDetails?.forEach { extra ->
          Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).combinedClickable(
              onClick = {},
              onLongClick = {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(extra.label, extra.value))
                android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
              }
            )
          ) {
            Column(modifier = Modifier.padding(16.dp)) {
              Text(extra.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
              Text(extra.value, color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp, modifier = copyOnLongPress(extra.value))
            }
          }
        }

        data?.phones?.takeIf { it.isNotEmpty() }?.let { phoneEntries ->
          Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
              Text(
                text = "Phone numbers",
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
              )
              phoneEntries.forEach { phone ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Column(
                    modifier = Modifier.weight(1f).combinedClickable(
                      onClick = {},
                      onLongClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("Phone number", phone.number))
                        android.widget.Toast.makeText(context, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                      }
                    )
                  ) {
                    Text(phone.number, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp)
                    Text(phone.label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                  }
                  IconButton(
                    onClick = { onCall(phone.number, displayName, photoUri) },
                    modifier = Modifier.size(44.dp)
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Phone,
                      contentDescription = "Call ${phone.label}",
                      tint = MaterialTheme.colorScheme.onSurface
                    )
                  }
                  IconButton(
                    onClick = { onMessage(phone.number) },
                    modifier = Modifier.size(44.dp)
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.ChatBubble,
                      contentDescription = "Message ${phone.label}",
                      tint = MaterialTheme.colorScheme.onSurface
                    )
                  }
                }
              }
            }
          }
          Spacer(modifier = Modifier.height(12.dp))
        }

        CallHistorySection(
          entries = history,
          isM3E = isM3E
        )

        Spacer(modifier = Modifier.height(bottomContentPadding + 96.dp))
      }
    }

    ActionPill(
      isM3E = isM3E,
      isFavorite = isFavorite,
      isBlocked = isBlocked,
      showFavorite = !isM3E,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = bottomContentPadding + 8.dp),
      onFavorite = {
        ContactsRepository.setFavorite(context, contact.id, !isFavorite)
        version++
        onChanged()
      },
      onShare = {
        val shareText = buildString {
          append(displayName)
          if (primaryNumber.isNotBlank()) append("\n").append(primaryNumber)
          data?.email?.takeIf { it.isNotBlank() }?.let { append("\n").append(it) }
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_TEXT, shareText)
        }
        try {
          context.startActivity(Intent.createChooser(intent, "Share contact"))
        } catch (_: Exception) {}
      },
      onBlock = {
        val nowBlocked = BlockedNumbers.toggle(context, primaryNumber)
        blockedOverride = nowBlocked
        android.widget.Toast.makeText(
          context,
          if (nowBlocked) "Number blocked" else "Number unblocked",
          android.widget.Toast.LENGTH_SHORT
        ).show()
      },
      onDelete = { showDeleteDialog = true }
    )
  }


  if (showDeleteDialog) {
    ConfirmActionDialog(
      title = "Delete contact?",
      message = "“$displayName” will be moved to Trash, where it can be restored.",
      onConfirm = {
        val photoBytes = data?.photoUri?.let { uri ->
          ContactsRepository.encodeContactPhoto(context, android.net.Uri.parse(uri))
        }
        ContactTrashStore.add(
          context = context,
          name = displayName,
          numbers = data?.phones?.map { it.number } ?: listOfNotNull(primaryNumber.takeIf { it.isNotBlank() }),
          email = data?.email.orEmpty(),
          photoBytes = photoBytes
        )
        ContactsRepository.deleteContact(context, contact.id)
        onDeleted()
      },
      onDismiss = { showDeleteDialog = false }
    )
  }
}

@Composable
internal fun DetailRoundAction(
  icon: ImageVector,
  label: String,
  isM3E: Boolean,
  containerColor: Color,
  contentColor: Color,
  onClick: () -> Unit
) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    Box(
      modifier = Modifier
        .size(if (isM3E) 62.dp else 58.dp)
        .clip(if (isM3E) RoundedCornerShape(22.dp) else CircleShape)
        .background(containerColor)
        .clickable(onClick = onClick),
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = contentColor,
        modifier = Modifier.size(if (isM3E) 26.dp else 24.dp)
      )
    }
    Spacer(modifier = Modifier.height(6.dp))
    Text(
      text = label,
      fontSize = 12.sp,
      color = MaterialTheme.colorScheme.onSurfaceVariant
    )
  }
}

@Composable
private fun CallHistorySection(
  entries: List<com.worklyindia.aivoice.openuiphone.repository.ContactCallHistoryEntry>,
  isM3E: Boolean
) {
  val container = if (isM3E) {
    MaterialTheme.colorScheme.surfaceContainerHigh
  } else {
    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
  }
  val divider = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)

  Surface(
    shape = RoundedCornerShape(if (isM3E) 24.dp else 22.dp),
    color = container,
    modifier = Modifier.fillMaxWidth()
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 6.dp)
    ) {
      if (entries.isEmpty()) {
        Text(
          text = "No call history",
          fontSize = 13.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
      } else {
        entries.forEachIndexed { index, entry ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(
              modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                  if (entry.isMissed) {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                  } else {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                  }
                ),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = if (entry.isMissed) {
                  Icons.Rounded.CallMissed
                } else {
                  Icons.AutoMirrored.Rounded.CallMade
                },
                contentDescription = entry.typeLabel,
                tint = if (entry.isMissed) {
                  MaterialTheme.colorScheme.error
                } else {
                  MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(17.dp)
              )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = entry.typeLabel,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (entry.isMissed) {
                  MaterialTheme.colorScheme.error
                } else {
                  MaterialTheme.colorScheme.onSurface
                }
              )
              Text(
                text = entry.dateLabel,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }

            Column(horizontalAlignment = Alignment.End) {
              Text(
                text = entry.timeLabel,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurface
              )
              if (entry.durationLabel.isNotBlank()) {
                Text(
                  text = entry.durationLabel,
                  fontSize = 11.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          }
          if (index < entries.lastIndex) {
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .padding(start = 62.dp, end = 16.dp)
                .height(0.5.dp)
                .background(divider)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ActionPill(
  isM3E: Boolean,
  isFavorite: Boolean,
  isBlocked: Boolean,
  showFavorite: Boolean,
  onFavorite: () -> Unit,
  onShare: () -> Unit,
  onBlock: () -> Unit,
  onDelete: () -> Unit,
  modifier: Modifier = Modifier
) {
  val container = if (isM3E) {
    MaterialTheme.colorScheme.surfaceContainerHigh
  } else {
    MaterialTheme.colorScheme.surfaceVariant
  }

  Surface(
    shape = RoundedCornerShape(30.dp),
    color = container,
    tonalElevation = if (isM3E) 3.dp else 0.dp,
    shadowElevation = if (isM3E) 0.dp else 12.dp,
    modifier = modifier
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (showFavorite) {
        PillAction(
          icon = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
          label = if (isFavorite) "In favorites" else "Favorites",
          tint = if (isFavorite) Color(0xFFFFB800) else MaterialTheme.colorScheme.onSurfaceVariant,
          onClick = onFavorite
        )
      }
      PillAction(
        icon = Icons.Rounded.Share,
        label = "Share",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = onShare
      )
      PillAction(
        icon = Icons.Rounded.Block,
        label = if (isBlocked) "Unblock" else "Block",
        tint = if (isBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = onBlock
      )
      PillAction(
        icon = Icons.Rounded.Delete,
        label = "Delete",
        tint = MaterialTheme.colorScheme.error,
        onClick = onDelete
      )
    }
  }
}

@Composable
internal fun PillAction(
  icon: ImageVector,
  label: String,
  tint: Color,
  onClick: () -> Unit
) {
  Column(
    modifier = Modifier
      .clip(RoundedCornerShape(22.dp))
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = androidx.compose.material3.ripple(color = tint),
        onClick = onClick
      )
      .padding(horizontal = 8.dp, vertical = 6.dp)
      .width(if (label.length > 10) 82.dp else 68.dp)
      .testTag("contact_action_$label"),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Icon(
      imageVector = icon,
      contentDescription = label,
      tint = tint,
      modifier = Modifier.size(23.dp)
    )
    Spacer(modifier = Modifier.height(3.dp))
    Text(
      text = label,
      fontSize = 10.sp,
      lineHeight = 12.sp,
      maxLines = 2,
      color = tint,
      fontWeight = FontWeight.Medium,
      textAlign = TextAlign.Center
    )
  }
}


package com.worklyindia.aivoice.openuiphone.ui.components

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.util.BlockedNumbers

/**
 * Full screen card for a number that is not in the phone book. Looks like the
 * contact card so the user can call, message, save, share, block or remove it
 * from the call history.
 */
@Composable
fun UnknownNumberView(
  number: String,
  isM3E: Boolean,
  bottomContentPadding: Dp = 0.dp,
  onBack: () -> Unit,
  onCall: () -> Unit,
  onMessage: () -> Unit,
  onAddToContacts: () -> Unit,
  onDeleteFromLog: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  var blockedOverride by remember(number) { mutableStateOf<Boolean?>(null) }
  val isBlocked = blockedOverride ?: BlockedNumbers.isBlocked(context, number)

  val background = if (com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppWallpaperActive.current) {
    Color.Transparent
  } else if (isM3E) {
    MaterialTheme.colorScheme.background
  } else if (androidx.compose.foundation.isSystemInDarkTheme()) {
    com.worklyindia.aivoice.openuiphone.ui.theme.PureBlackBackground
  } else {
    com.worklyindia.aivoice.openuiphone.ui.theme.LightBackground
  }

  Box(
    modifier = modifier
      .fillMaxSize()
      .background(background)
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        IconButton(onClick = onBack) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Назад",
            tint = MaterialTheme.colorScheme.onBackground
          )
        }
        Spacer(modifier = Modifier.weight(1f))
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Box(
          modifier = Modifier
            .size(112.dp)
            .background(
              color = MaterialTheme.colorScheme.surfaceVariant,
              shape = CircleShape
            ),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.Phone,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(44.dp)
          )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
          text = number.ifBlank { "Неизвестный номер" },
          color = MaterialTheme.colorScheme.onBackground,
          fontSize = 24.sp,
          fontWeight = FontWeight.Bold,
          textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
          text = "Этого номера нет в вашей телефонной книге",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 13.sp,
          textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(22.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically
        ) {
          DetailRoundAction(
            icon = Icons.Rounded.Phone,
            label = "Вызов",
            isM3E = isM3E,
            containerColor = if (isM3E) MaterialTheme.colorScheme.primaryContainer else DialerGreen,
            contentColor = if (isM3E) MaterialTheme.colorScheme.onPrimaryContainer else Color.White,
            onClick = onCall
          )
          DetailRoundAction(
            icon = Icons.Rounded.ChatBubble,
            label = "Сообщение",
            isM3E = isM3E,
            containerColor = if (isM3E) MaterialTheme.colorScheme.secondaryContainer else Color(0xFF2A7FF6),
            contentColor = if (isM3E) MaterialTheme.colorScheme.onSecondaryContainer else Color.White,
            onClick = onMessage
          )
        }

        Spacer(modifier = Modifier.height(24.dp))

      }
    }

    Surface(
      shape = RoundedCornerShape(30.dp),
      color = if (isM3E) {
        MaterialTheme.colorScheme.surfaceContainerHigh
      } else {
        MaterialTheme.colorScheme.surfaceVariant
      },
      tonalElevation = if (isM3E) 3.dp else 0.dp,
      shadowElevation = if (isM3E) 0.dp else 12.dp,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .padding(bottom = bottomContentPadding + 8.dp)
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        PillAction(
          icon = Icons.Rounded.PersonAdd,
          label = "В контакты",
          tint = MaterialTheme.colorScheme.primary,
          onClick = onAddToContacts
        )
        PillAction(
          icon = Icons.Rounded.Share,
          label = "Поделиться",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          onClick = {
            val intent = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_TEXT, number)
            }
            try {
              context.startActivity(Intent.createChooser(intent, "Поделиться номером"))
            } catch (_: Exception) {}
          }
        )
        PillAction(
          icon = Icons.Rounded.Block,
          label = if (isBlocked) "Разблокировать" else "Заблокировать",
          tint = if (isBlocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          onClick = {
            val nowBlocked = BlockedNumbers.toggle(context, number)
            blockedOverride = nowBlocked
            android.widget.Toast.makeText(
              context,
              if (nowBlocked) "Номер заблокирован" else "Номер разблокирован",
              android.widget.Toast.LENGTH_SHORT
            ).show()
          }
        )
        PillAction(
          icon = Icons.Rounded.Delete,
          label = "Удалить",
          tint = MaterialTheme.colorScheme.error,
          onClick = onDeleteFromLog
        )
      }
    }
  }
}

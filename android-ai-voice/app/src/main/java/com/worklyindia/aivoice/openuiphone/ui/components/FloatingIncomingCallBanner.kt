package com.worklyindia.aivoice.openuiphone.ui.components

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.openuiphone.service.ActiveCallState
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerRed

@Composable
fun FloatingIncomingCallBanner(
  call: ActiveCallState,
  onAnswer: () -> Unit,
  onDecline: () -> Unit,
  onExpand: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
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

  AnimatedVisibility(
    visible = true,
    enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
    exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
    modifier = modifier
      .fillMaxWidth()
      
      .padding(horizontal = 16.dp, vertical = 8.dp)
  ) {
    Card(
      shape = RoundedCornerShape(26.dp),
      colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.background
      ),
      elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .shadow(12.dp, shape = RoundedCornerShape(26.dp))
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(26.dp))
        .clickable(onClick = onExpand)
        .testTag("floating_incoming_call_banner")
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        // Avatar
        Box(
          modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
          contentAlignment = Alignment.Center
        ) {
          if (photoBitmap != null) {
            Image(
              bitmap = photoBitmap,
              contentDescription = null,
              modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape),
              contentScale = ContentScale.Crop
            )
          } else {
            Icon(
              imageVector = Icons.Rounded.Person,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(28.dp)
            )
          }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // Name and Info
        Column(
          modifier = Modifier.weight(1f),
          verticalArrangement = Arrangement.Center
        ) {
          val isRu = java.util.Locale.getDefault().language == "ru"
          val incomingCallText = if (isRu) "Входящий вызов" else "Incoming call"

          Text(
            text = call.name.ifEmpty { call.number },
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = if (call.name.isNotBlank() && call.name != call.number) call.number else incomingCallText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Decline Button (Red)
        val isRu = java.util.Locale.getDefault().language == "ru"
        val declineText = if (isRu) "Отклонить" else "Decline"
        val answerText = if (isRu) "Ответить" else "Answer"

        Box(
          modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(DialerRed)
            .clickable(onClick = onDecline)
            .testTag("floating_decline_button"),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.CallEnd,
            contentDescription = declineText,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
          )
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Answer Button (Green)
        Box(
          modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(DialerGreen)
            .clickable(onClick = onAnswer)
            .testTag("floating_answer_button"),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.Call,
            contentDescription = answerText,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
          )
        }
      }
    }
  }
}

package com.worklyindia.aivoice.openuiphone.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.worklyindia.aivoice.openuiphone.util.AppContactPhotoStore

/** Loads a contact photo off the main thread, or null when there is none. */
@Composable
fun rememberContactBitmap(photoUri: String?): Bitmap? {
  val context = LocalContext.current
  val bitmap by produceState<Bitmap?>(initialValue = null, photoUri) {
    value = if (photoUri.isNullOrBlank()) {
      null
    } else {
      withContext(Dispatchers.IO) {
        try {
          context.contentResolver.openInputStream(Uri.parse(photoUri))?.use { stream ->
            BitmapFactory.decodeStream(stream)
          }
        } catch (_: Exception) {
          null
        }
      }
    }
  }
  return bitmap
}

fun contactInitials(name: String): String {
  val parts = name.trim().split(" ").filter { it.isNotBlank() }
  if (parts.isEmpty()) return "#"
  return parts.take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")
}

val avatarPalette = listOf(
  Color(0xFF5C6BC0),
  Color(0xFF42A5F5),
  Color(0xFF26A69A),
  Color(0xFF66BB6A),
  Color(0xFFFFA726),
  Color(0xFFEC407A),
  Color(0xFFAB47BC),
  Color(0xFF26C6DA)
)

fun avatarColorFor(name: String): Color {
  if (name.isBlank()) return avatarPalette.first()
  return avatarPalette[kotlin.math.abs(name.hashCode()) % avatarPalette.size]
}

@Composable
private fun rememberAppStoredPhoto(number: String?): Bitmap? {
  val context = LocalContext.current
  val version by AppContactPhotoStore.version.collectAsState()
  return remember(number, version) {
    if (number.isNullOrBlank()) null else AppContactPhotoStore.loadBitmap(context, number)
  }
}

@Composable
fun ContactAvatar(
  name: String,
  photoUri: String?,
  size: Dp,
  shape: Shape = CircleShape,
  number: String? = null,
  modifier: Modifier = Modifier
) {
  val providerBitmap = rememberContactBitmap(photoUri)
  val storedBitmap = rememberAppStoredPhoto(number)
  val bitmap = providerBitmap ?: storedBitmap
  Box(
    modifier = modifier
      .size(size)
      .clip(shape)
      .background(if (bitmap != null) Color.Transparent else avatarColorFor(name)),
    contentAlignment = Alignment.Center
  ) {
    if (bitmap != null) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = name,
        contentScale = ContentScale.Crop,
        modifier = Modifier
          .size(size)
          .clip(shape)
      )
    } else {
      androidx.compose.material3.Text(
        text = contactInitials(name),
        color = Color.White,
        fontSize = (size.value * 0.38f).sp,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

package com.worklyindia.aivoice.openuiphone.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Simple cropper for the app background: drag to move, pinch (or two-finger
 * pan) to zoom, then confirm. The visible area of the 9:16 frame is rendered
 * into a new bitmap — no external libraries required.
 */
@Composable
fun BackgroundCropDialog(
  source: Bitmap,
  onDismiss: () -> Unit,
  onConfirm: (Bitmap) -> Unit
) {
  var scale by remember { mutableStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  var boxSize by remember { mutableStateOf(IntSize.Zero) }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(24.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 4.dp)
    ) {
      Column(modifier = Modifier.padding(16.dp)) {
        Text(
          text = "Обрезка фона",
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = "Двигайте и масштабируйте фото, чтобы выбрать видимую область",
          fontSize = 12.sp,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
              detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 6f)
                offset += pan
              }
            }
            .testTag("background_crop_frame"),
          contentAlignment = Alignment.Center
        ) {
          Image(
            bitmap = remember(source) { source.asImageBitmap() },
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .fillMaxSize()
              .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
              }
          )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically
        ) {
          TextButton(onClick = onDismiss) { Text("Отмена") }
          TextButton(onClick = {
            val cropped = cropVisibleArea(source, boxSize, scale, offset)
            if (cropped != null) onConfirm(cropped) else onDismiss()
          }) {
            Text("Готово", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

private fun cropVisibleArea(
  source: Bitmap,
  box: IntSize,
  scale: Float,
  offset: Offset
): Bitmap? {
  if (box.width <= 1 || box.height <= 1 || source.width <= 1 || source.height <= 1) return null

  val imageWidth = source.width.toFloat()
  val imageHeight = source.height.toFloat()
  val coverScale = max(box.width / imageWidth, box.height / imageHeight)
  val total = coverScale * scale

  val sourceWidth = (box.width / total).roundToInt().coerceAtLeast(1)
  val sourceHeight = (box.height / total).roundToInt().coerceAtLeast(1)

  val sourceX = (imageWidth / 2f - (box.width / 2f + offset.x) / total)
  val sourceY = (imageHeight / 2f - (box.height / 2f + offset.y) / total)

  val left = sourceX.coerceIn(0f, (imageWidth - sourceWidth).coerceAtLeast(0f)).roundToInt()
  val top = sourceY.coerceIn(0f, (imageHeight - sourceHeight).coerceAtLeast(0f)).roundToInt()
  val width = sourceWidth.coerceAtMost(source.width - left).coerceAtLeast(1)
  val height = sourceHeight.coerceAtMost(source.height - top).coerceAtLeast(1)

  return try {
    Bitmap.createBitmap(source, left, top, width, height)
  } catch (_: Exception) {
    null
  }
}

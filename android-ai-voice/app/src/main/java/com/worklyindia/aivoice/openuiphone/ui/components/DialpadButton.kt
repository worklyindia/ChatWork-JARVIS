package com.worklyindia.aivoice.openuiphone.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.worklyindia.aivoice.openuiphone.model.DialpadButtonData
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode

@Composable
fun DialpadButton(
  item: DialpadButtonData,
  onClick: (String) -> Unit,
  onLongClick: ((String) -> Unit)? = null,
  modifier: Modifier = Modifier
) {
  DialpadTouchCell(
    item = item,
    isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE,
    onClick = onClick,
    onLongClick = onLongClick,
    modifier = modifier
  )
}

/**
 * One dialpad key. The whole cell (88x76 dp / 104x76 dp) is a touch target, and
 * only the inner circle is painted — so a tap anywhere in the cell works instead
 * of requiring a precise hit on the digit.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialpadTouchCell(
  item: DialpadButtonData,
  isM3E: Boolean,
  onClick: (String) -> Unit,
  onLongClick: ((String) -> Unit)?,
  modifier: Modifier = Modifier
) {
  val view = LocalView.current
  val isDark = isSystemInDarkTheme()
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.92f else 1.0f,
    animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
    label = "dialpad_press_scale"
  )

  val circleColor by animateColorAsState(
    targetValue = when {
      isPressed && isM3E -> MaterialTheme.colorScheme.primaryContainer
      isM3E -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
      isPressed && isDark -> Color(0x33FFFFFF)
      isPressed -> Color(0x1F000000)
      else -> Color.Transparent
    },
    animationSpec = spring(stiffness = Spring.StiffnessHigh),
    label = "dialpad_circle_color"
  )

  val digitColor = when {
    isM3E && isPressed -> MaterialTheme.colorScheme.onPrimaryContainer
    isM3E -> MaterialTheme.colorScheme.onSurface
    else -> MaterialTheme.colorScheme.onBackground
  }

  Box(
    modifier = modifier
      .size(width = if (isM3E) 88.dp else 104.dp, height = 76.dp)
      .combinedClickable(
        interactionSource = interactionSource,
        indication = ripple(color = MaterialTheme.colorScheme.onBackground),
        onClick = {
          view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
          onClick(item.digit)
        },
        onLongClick = {
          view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
          if (onLongClick != null) onLongClick(item.digit) else onClick(item.digit)
        }
      )
      .testTag("dialpad_button_${item.digit}"),
    contentAlignment = Alignment.Center
  ) {
    Box(
      modifier = Modifier
        .size(if (isM3E) 72.dp else 68.dp)
        .graphicsLayer {
          scaleX = scale
          scaleY = scale
        }
        .clip(CircleShape)
        .background(circleColor),
      contentAlignment = Alignment.Center
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
      ) {
        Text(
          text = item.digit,
          color = digitColor,
          fontSize = if (isM3E) 32.sp else 36.sp,
          fontWeight = if (isM3E) FontWeight.Bold else FontWeight.Normal,
          lineHeight = if (isM3E) 34.sp else 38.sp
        )

        when {
          item.isVoicemail -> {
            VoicemailIcon(
              modifier = Modifier.padding(top = 2.dp),
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
          item.symbol.isNotEmpty() -> {
            Text(
              text = item.symbol,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold,
              lineHeight = 14.sp
            )
          }
          item.latinT9.isNotEmpty() -> {
            Text(
              text = item.latinT9,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = if (isM3E) 11.sp else 10.sp,
              fontWeight = if (isM3E) FontWeight.SemiBold else FontWeight.Normal,
              letterSpacing = if (isM3E) 1.2.sp else 0.6.sp,
              lineHeight = 12.sp,
              textAlign = TextAlign.Center
            )
            if (!isM3E && item.cyrillicT9.isNotEmpty()) {
              Text(
                text = item.cyrillicT9,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = 0.3.sp,
                lineHeight = 11.sp,
                textAlign = TextAlign.Center
              )
            }
          }
          else -> {
            Box(modifier = Modifier.height(14.dp))
          }
        }
      }
    }
  }
}

@Composable
private fun VoicemailIcon(
  modifier: Modifier = Modifier,
  color: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
  val iconColor = color
  Canvas(modifier = modifier.size(width = 18.dp, height = 8.dp)) {
    val radius = size.height / 2f
    val strokeWidth = 1.2.dp.toPx()

    drawCircle(
      color = iconColor,
      radius = radius - strokeWidth / 2f,
      center = Offset(radius, radius),
      style = Stroke(width = strokeWidth)
    )

    drawCircle(
      color = iconColor,
      radius = radius - strokeWidth / 2f,
      center = Offset(size.width - radius, radius),
      style = Stroke(width = strokeWidth)
    )

    drawLine(
      color = iconColor,
      start = Offset(radius, size.height - strokeWidth / 2f),
      end = Offset(size.width - radius, size.height - strokeWidth / 2f),
      strokeWidth = strokeWidth
    )
  }
}

package com.worklyindia.aivoice.openuiphone.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode

@Composable
fun CallButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true
) {
  val themeMode = LocalAppThemeMode.current
  if (themeMode == AppThemeMode.MATERIAL_3_EXPRESSIVE) {
    M3ExpressiveCallButton(
      onClick = onClick,
      modifier = modifier,
      enabled = enabled
    )
  } else {
    OpenUiCallButton(
      onClick = onClick,
      modifier = modifier,
      enabled = enabled
    )
  }
}

@Composable
private fun M3ExpressiveCallButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true
) {
  val view = LocalView.current
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.92f else 1.0f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessMedium
    ),
    label = "m3e_call_button_scale"
  )

  val shape = RoundedCornerShape(26.dp)
  val containerColor = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)

  Box(
    modifier = modifier
      .size(width = 110.dp, height = 64.dp)
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
      }
      .shadow(elevation = 6.dp, shape = shape, spotColor = MaterialTheme.colorScheme.primary)
      .clip(shape)
      .background(color = containerColor, shape = shape)
      .clickable(
        interactionSource = interactionSource,
        indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.onPrimary),
        enabled = enabled,
        onClick = {
          view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
          onClick()
        }
      )
      .testTag("call_button"),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      imageVector = Icons.Rounded.Call,
      contentDescription = stringResource(id = R.string.opui_call),
      tint = MaterialTheme.colorScheme.onPrimary,
      modifier = Modifier.size(30.dp)
    )
  }
}

@Composable
private fun OpenUiCallButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true
) {
  val view = LocalView.current
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by animateFloatAsState(
    targetValue = if (isPressed) 0.92f else 1.0f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessMedium
    ),
    label = "call_button_press_scale"
  )

  Box(
    modifier = modifier
      .size(72.dp)
      .graphicsLayer {
        scaleX = scale
        scaleY = scale
      }
      .shadow(elevation = 6.dp, shape = CircleShape, spotColor = DialerGreen)
      .clip(CircleShape)
      .background(
        color = if (enabled) DialerGreen else DialerGreen.copy(alpha = 0.5f),
        shape = CircleShape
      )
      .clickable(
        interactionSource = interactionSource,
        indication = androidx.compose.material3.ripple(color = Color.White),
        enabled = enabled,
        onClick = {
          view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
          onClick()
        }
      )
      .testTag("call_button"),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      imageVector = Icons.Rounded.Call,
      contentDescription = stringResource(id = R.string.opui_call),
      tint = Color.White,
      modifier = Modifier.size(32.dp)
    )
  }
}

package com.worklyindia.aivoice.openuiphone.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NumberDisplayArea(
  number: String,
  modifier: Modifier = Modifier
) {
  val targetFontSize = when {
    number.length > 20 -> 24f
    number.length > 15 -> 28f
    number.length > 10 -> 34f
    else -> 42f
  }

  val animatedFontSize by animateFloatAsState(
    targetValue = targetFontSize,
    animationSpec = spring(stiffness = 600f),
    label = "font_size_anim"
  )

  val infiniteTransition = rememberInfiniteTransition(label = "cursor_blink")
  val cursorAlpha by infiniteTransition.animateFloat(
    initialValue = 1f,
    targetValue = 0f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 600, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Reverse
    ),
    label = "cursor_alpha"
  )

  Box(
    modifier = modifier
      .fillMaxWidth()
      .heightIn(min = 70.dp, max = 95.dp)
      .padding(horizontal = 20.dp),
    contentAlignment = Alignment.Center
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = 8.dp)
    ) {
      Text(
        text = number,
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = animatedFontSize.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 1.5.sp,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("dialer_number_display")
      )

      if (number.isNotEmpty()) {
        Spacer(modifier = Modifier.width(3.dp))
        Box(
          modifier = Modifier
            .width(2.5.dp)
            .height((animatedFontSize * 0.85f).dp)
            .alpha(cursorAlpha)
            .background(MaterialTheme.colorScheme.primary)
        )
      }
    }
  }
}

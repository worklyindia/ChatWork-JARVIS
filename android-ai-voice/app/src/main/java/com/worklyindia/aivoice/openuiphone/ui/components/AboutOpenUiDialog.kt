package com.worklyindia.aivoice.openuiphone.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.worklyindia.aivoice.R

@Composable
fun AboutOpenUiDialog(
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val isDark = isSystemInDarkTheme()
  val githubUrl = "https://github.com/Open-UI-Project"

  val openGithub = {
    try {
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse(githubUrl)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      context.startActivity(intent)
    } catch (_: Exception) {}
  }

  val cardBg = if (isDark) Color(0xFF1E1E24) else Color(0xFFFFFFFF)
  val secondaryBg = if (isDark) Color(0xFF292932) else Color(0xFFF2F2F7)
  val textMuted = if (isDark) Color(0xFFA0A0AB) else Color(0xFF6E6E73)
  val brandBlue = Color(0xFF2979FF)

  val familyPrefix = stringResource(R.string.opui_about_app_family)

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Card(
      modifier = modifier
        .fillMaxWidth(0.92f)
        .padding(vertical = 16.dp)
        .testTag("about_open_ui_dialog"),
      shape = RoundedCornerShape(28.dp),
      colors = CardDefaults.cardColors(containerColor = cardBg),
      elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
    ) {
      Box(modifier = Modifier.fillMaxWidth()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Spacer(modifier = Modifier.height(8.dp))

          val logoPainter = painterResource(id = R.drawable.ic_open_ui_logo)

          Box(
            modifier = Modifier
              .size(90.dp)
              .clip(RoundedCornerShape(24.dp))
              .background(Color.White),
            contentAlignment = Alignment.Center
          ) {
            Image(
              painter = logoPainter,
              contentDescription = "Open UI Project Logo",
              contentScale = ContentScale.Fit,
              modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .clip(RoundedCornerShape(20.dp))
            )
          }

          Spacer(modifier = Modifier.height(16.dp))

          Text(
            text = stringResource(R.string.opui_app_name),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
          )

          Spacer(modifier = Modifier.height(4.dp))

          val annotatedFamilyText = buildAnnotatedString {
            append(familyPrefix)
            pushStringAnnotation(tag = "URL", annotation = githubUrl)
            withStyle(
              style = SpanStyle(
                color = brandBlue,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline
              )
            ) {
              append("Open UI Project")
            }
            pop()
          }

          Text(
            text = annotatedFamilyText,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            color = textMuted,
            modifier = Modifier.clickable { openGithub() }
          )

          Spacer(modifier = Modifier.height(8.dp))

          Box(
            modifier = Modifier
              .clip(CircleShape)
              .background(brandBlue.copy(alpha = 0.12f))
              .padding(horizontal = 12.dp, vertical = 4.dp)
          ) {
            Text(
              text = "v${com.worklyindia.aivoice.openuiphone.BuildConfig.VERSION_NAME} • Open Source",
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
              color = brandBlue
            )
          }

          Spacer(modifier = Modifier.height(20.dp))

          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(20.dp))
              .background(secondaryBg)
              .padding(16.dp)
          ) {
            Column {
              Text(
                text = stringResource(R.string.opui_about_mission),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Start
              )

              Spacer(modifier = Modifier.height(12.dp))

              Text(
                text = stringResource(R.string.opui_about_tagline),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = brandBlue,
                textAlign = TextAlign.Start
              )
            }
          }

          Spacer(modifier = Modifier.height(16.dp))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            FeatureBadge(
              icon = Icons.Rounded.Code,
              title = stringResource(R.string.opui_open_source),
              modifier = Modifier.weight(1f),
              bg = secondaryBg,
              isDark = isDark
            )
            FeatureBadge(
              icon = Icons.Rounded.Security,
              title = stringResource(R.string.opui_no_tracking),
              modifier = Modifier.weight(1f),
              bg = secondaryBg,
              isDark = isDark
            )
            FeatureBadge(
              icon = Icons.Rounded.Favorite,
              title = stringResource(R.string.opui_community),
              modifier = Modifier.weight(1f),
              bg = secondaryBg,
              isDark = isDark
            )
          }

          Spacer(modifier = Modifier.height(20.dp))

          Button(
            onClick = openGithub,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = brandBlue
            )
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.Center,
              modifier = Modifier.padding(vertical = 4.dp)
            ) {
              Text(
                text = stringResource(R.string.opui_github_project),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
              )
              Spacer(modifier = Modifier.width(8.dp))
              Icon(
                imageVector = Icons.Rounded.OpenInNew,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(18.dp)
              )
            }
          }

          Spacer(modifier = Modifier.height(10.dp))

          TextButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
          ) {
            Text(
              text = stringResource(R.string.opui_close),
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              color = textMuted
            )
          }
        }

        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(12.dp)
            .size(36.dp)
            .clip(CircleShape)
            .background(secondaryBg)
            .clickable { onDismiss() }
            .zIndex(100f),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.opui_close),
            tint = textMuted,
            modifier = Modifier.size(20.dp)
          )
        }
      }
    }
  }
}

@Composable
private fun FeatureBadge(
  icon: ImageVector,
  title: String,
  bg: Color,
  isDark: Boolean,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(16.dp))
      .background(bg)
      .padding(vertical = 10.dp, horizontal = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = Color(0xFF2979FF),
      modifier = Modifier.size(20.dp)
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
      text = title,
      fontSize = 11.sp,
      fontWeight = FontWeight.Medium,
      color = if (isDark) Color.White else Color.Black,
      textAlign = TextAlign.Center
    )
  }
}

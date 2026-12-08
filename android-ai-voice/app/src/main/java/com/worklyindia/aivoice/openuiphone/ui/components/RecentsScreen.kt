package com.worklyindia.aivoice.openuiphone.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CallMissed
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhoneDisabled
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.openuiphone.model.ContactItem
import com.worklyindia.aivoice.openuiphone.model.RecentCall
import com.worklyindia.aivoice.openuiphone.repository.ContactsRepository
import com.worklyindia.aivoice.openuiphone.util.SmsHelper
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerRed
import com.worklyindia.aivoice.openuiphone.ui.theme.LightBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.PureBlackBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode

@Composable
fun RecentsScreen(
  recents: List<RecentCall>,
  bottomContentPadding: Dp = 0.dp,
  onCallClick: (number: String, name: String?, photoUri: String?) -> Unit,
  onRequestPermissions: () -> Unit,
  onRefresh: () -> Unit,
  onRequestDefaultDialer: () -> Unit = {},
  onOpenContactCard: (ContactItem) -> Unit = {},
  onOpenUnknownCall: (RecentCall) -> Unit = {},
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val isDark = isSystemInDarkTheme()
  var expandedCallId by remember { mutableStateOf<Long?>(null) }
  var selectionMode by remember { mutableStateOf(false) }
  var selectedCallIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
  var showDeleteCallsDialog by remember { mutableStateOf(false) }
  var searchQuery by remember { mutableStateOf("") }
  var isSearchVisible by remember { mutableStateOf(false) }
  var isMenuExpanded by remember { mutableStateOf(false) }
  var showAboutDialog by remember { mutableStateOf(false) }
  var showSettingsDialog by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()

  val hasCallLogPermission = remember(context) {
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
  }

  val filteredRecents = remember(recents, searchQuery) {
    if (searchQuery.isBlank()) {
      recents
    } else {
      recents.filter {
        it.displayName.contains(searchQuery, ignoreCase = true) ||
          it.number.contains(searchQuery)
      }
    }
  }

  val groupedRecents = remember(filteredRecents) {
    filteredRecents.groupBy { it.dateGroup }
  }

  val themeMode = LocalAppThemeMode.current
  val isM3E = themeMode == AppThemeMode.MATERIAL_3_EXPRESSIVE

  val screenBg = if (com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppWallpaperActive.current) {
    Color.Transparent
  } else if (isM3E) {
    MaterialTheme.colorScheme.background
  } else if (isDark) {
    PureBlackBackground
  } else {
    LightBackground
  }
  val cardBg = if (isM3E) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f) else if (isDark) Color(0xFF161618) else Color.White
  val dividerColor = if (isM3E) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f) else if (isDark) Color(0xFF26262C) else Color(0xFFE5E5EA)
  val textMuted = if (isM3E) MaterialTheme.colorScheme.onSurfaceVariant else if (isDark) Color(0xFF8E8E93) else Color(0xFF6E6E73)

  BackHandler(enabled = isSearchVisible) {
    isSearchVisible = false
    searchQuery = ""
  }

  if (showSettingsDialog) {
    SettingsDialog(onDismiss = { showSettingsDialog = false })
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(screenBg)
      
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp)
        .padding(start = 20.dp, end = 12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = stringResource(R.string.opui_app_name),
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold
      )

      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
          selectionMode = !selectionMode
          selectedCallIds = emptySet()
          expandedCallId = null
        }) {
          Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = if (selectionMode) "Cancel selection" else "Select calls",
            tint = if (selectionMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground
          )
        }
        if (selectionMode && selectedCallIds.isNotEmpty()) {
          IconButton(onClick = { showDeleteCallsDialog = true }) {
            Icon(Icons.Rounded.Delete, contentDescription = "Delete selected calls", tint = MaterialTheme.colorScheme.error)
          }
        }
        IconButton(onClick = { }) {
          Icon(
            imageVector = Icons.Rounded.Tune,
            contentDescription = stringResource(R.string.opui_filter),
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(22.dp)
          )
        }

        IconButton(onClick = { isSearchVisible = !isSearchVisible }) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = stringResource(R.string.opui_search),
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(24.dp)
          )
        }

        Box {
          IconButton(onClick = { isMenuExpanded = true }) {
            Icon(
              imageVector = Icons.Rounded.MoreVert,
              contentDescription = stringResource(R.string.opui_menu_more),
              tint = MaterialTheme.colorScheme.onBackground,
              modifier = Modifier.size(24.dp)
            )
          }

          DropdownMenu(
            expanded = isMenuExpanded,
            onDismissRequest = { isMenuExpanded = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.background)
          ) {
            DropdownMenuItem(
              text = { Text("Settings", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
              onClick = {
                isMenuExpanded = false
                showSettingsDialog = true
              }
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.opui_menu_refresh), color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
              onClick = {
                isMenuExpanded = false
                onRefresh()
              }
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.opui_menu_set_default), color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
              onClick = {
                isMenuExpanded = false
                onRequestDefaultDialer()
              }
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.opui_menu_about), color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
              onClick = {
                isMenuExpanded = false
                showAboutDialog = true
              }
            )
          }
        }
      }
    }

    if (showAboutDialog) {
      AboutOpenUiDialog(
        onDismiss = { showAboutDialog = false }
      )
    }

    AnimatedVisibility(
      visible = isSearchVisible || searchQuery.isNotEmpty(),
      enter = fadeIn(),
      exit = fadeOut()
    ) {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        placeholder = { Text(stringResource(R.string.opui_search_recents), color = textMuted, fontSize = 14.sp) },
        leadingIcon = {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = stringResource(R.string.opui_search),
            tint = textMuted
          )
        },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { searchQuery = "" }) {
              Icon(imageVector = Icons.Rounded.Close, contentDescription = stringResource(R.string.opui_clear), tint = textMuted)
            }
          }
        },
        singleLine = true,
        shape = RoundedCornerShape(20.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = DialerGreen,
          unfocusedBorderColor = Color.Transparent,
          focusedContainerColor = cardBg,
          unfocusedContainerColor = cardBg,
          focusedTextColor = MaterialTheme.colorScheme.onBackground,
          unfocusedTextColor = MaterialTheme.colorScheme.onBackground
        ),
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
      )
    }

    when {
      !hasCallLogPermission -> {
        PermissionRequestState(
          onRequestPermissions = onRequestPermissions,
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
        )
      }
      filteredRecents.isEmpty() -> {
        EmptyRecentsState(
          isSearchActive = searchQuery.isNotBlank(),
          onRefresh = onRefresh,
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
        )
      }
      else -> {
        val groupCardShape = remember { RoundedCornerShape(22.dp) }

        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          groupedRecents.forEach { (dateGroup, callsInGroup) ->
            item(key = "header_$dateGroup") {
              Text(
                text = dateGroup,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
              )
            }

            item(key = "card_$dateGroup") {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(groupCardShape)
                  .background(cardBg)
              ) {
                callsInGroup.forEachIndexed { index, call ->
                  val isExpanded = expandedCallId == call.id

                  Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selectionMode) {
                      Checkbox(
                        checked = selectedCallIds.contains(call.id),
                        onCheckedChange = { checked ->
                          selectedCallIds = if (checked) selectedCallIds + call.id else selectedCallIds - call.id
                        }
                      )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                  RecentCallRow(
                    call = call,
                    isExpanded = isExpanded,
                    onRowClick = {
                      if (selectionMode) {
                        selectedCallIds = if (selectedCallIds.contains(call.id)) selectedCallIds - call.id else selectedCallIds + call.id
                      } else {
                        expandedCallId = if (isExpanded) null else call.id
                      }
                    },
                    onCallClick = { onCallClick(call.number, call.name, call.photoUri) },
                    onSmsClick = {
                      com.worklyindia.aivoice.openuiphone.util.SmsHelper.openSmsConversation(context, call.number)
                    },
                    onDetailsClick = {
                      scope.launch {
                        val contact = withContext(Dispatchers.IO) {
                          ContactsRepository.findContactForNumber(context, call.number)
                        }
                        if (contact != null) {
                          onOpenContactCard(contact)
                        } else {
                          onOpenUnknownCall(call)
                        }
                      }
                    }
                  )
                    }
                  }

                  if (index < callsInGroup.size - 1) {
                    HorizontalDivider(
                      color = dividerColor,
                      thickness = 0.5.dp,
                      modifier = Modifier.padding(horizontal = 16.dp)
                    )
                  }
                }
              }
            }
          }

          item {
            Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
          }
        }
      }
    }
  }
  
  if (showDeleteCallsDialog) {
    ConfirmActionDialog(
      title = "Delete selected call history?",
      message = "${selectedCallIds.size} selected call record(s) will be deleted from the device call log.",
      onConfirm = {
        try {
          val ids = selectedCallIds.toList()
          val placeholders = ids.joinToString(",") { "?" }
          val deleted = context.contentResolver.delete(
            android.provider.CallLog.Calls.CONTENT_URI,
            "${android.provider.CallLog.Calls._ID} IN ($placeholders)",
            ids.map { it.toString() }.toTypedArray()
          )
          android.widget.Toast.makeText(context, "$deleted call record(s) deleted", android.widget.Toast.LENGTH_SHORT).show()
          selectedCallIds = emptySet()
          selectionMode = false
          onRefresh()
        } catch (_: SecurityException) {
          android.widget.Toast.makeText(context, "Call-log delete permission is not available. Set ChatWork as the default Phone app and allow call-log access.", android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
          android.widget.Toast.makeText(context, "Could not delete selected call records.", android.widget.Toast.LENGTH_SHORT).show()
        }
        showDeleteCallsDialog = false
      },
      onDismiss = { showDeleteCallsDialog = false }
    )
  }
}

@Composable
private fun PermissionRequestState(
  onRequestPermissions: () -> Unit,
  modifier: Modifier = Modifier
) {
  Column(
    modifier = modifier.padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center
  ) {
    Box(
      modifier = Modifier
        .size(80.dp)
        .clip(CircleShape)
        .background(DialerGreen.copy(alpha = 0.15f)),
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = Icons.Rounded.Lock,
        contentDescription = null,
        tint = DialerGreen,
        modifier = Modifier.size(38.dp)
      )
    }

    Spacer(modifier = Modifier.height(18.dp))

    Text(
      text = stringResource(R.string.opui_access_call_logs_needed),
      color = MaterialTheme.colorScheme.onBackground,
      fontSize = 18.sp,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center
    )

    Spacer(modifier = Modifier.height(8.dp))

    Text(
      text = stringResource(R.string.opui_access_call_logs_desc),
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      fontSize = 14.sp,
      textAlign = TextAlign.Center,
      lineHeight = 20.sp
    )

    Spacer(modifier = Modifier.height(24.dp))

    Button(
      onClick = onRequestPermissions,
      shape = RoundedCornerShape(24.dp),
      colors = ButtonDefaults.buttonColors(containerColor = DialerGreen)
    ) {
      Text(
        text = stringResource(R.string.opui_grant_access),
        color = Color.White,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
      )
    }
  }
}

@Composable
private fun EmptyRecentsState(
  isSearchActive: Boolean,
  onRefresh: () -> Unit,
  modifier: Modifier = Modifier
) {
  val isDark = isSystemInDarkTheme()
  val iconBg = if (isDark) Color(0xFF25252A) else Color(0xFFE5E5EA)

  Column(
    modifier = modifier.padding(24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center
  ) {
    Box(
      modifier = Modifier
        .size(80.dp)
        .clip(CircleShape)
        .background(iconBg),
      contentAlignment = Alignment.Center
    ) {
      Icon(
        imageVector = Icons.Rounded.PhoneDisabled,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(36.dp)
      )
    }

    Spacer(modifier = Modifier.height(16.dp))

    Text(
      text = if (isSearchActive) stringResource(R.string.opui_no_results) else stringResource(R.string.opui_no_recent_calls),
      color = MaterialTheme.colorScheme.onBackground,
      fontSize = 18.sp,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center
    )

    Spacer(modifier = Modifier.height(6.dp))

    if (!isSearchActive) {
      Text(
        text = stringResource(R.string.opui_no_recent_calls_sub),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 14.sp,
        textAlign = TextAlign.Center
      )
    }

    Spacer(modifier = Modifier.height(20.dp))

    Button(
      onClick = onRefresh,
      shape = RoundedCornerShape(24.dp),
      colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Rounded.Refresh,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSecondary,
          modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.opui_menu_refresh), color = MaterialTheme.colorScheme.onSecondary, fontSize = 14.sp)
      }
    }
  }
}

@Composable
private fun RecentCallRow(
  call: RecentCall,
  isExpanded: Boolean,
  onRowClick: () -> Unit,
  onCallClick: () -> Unit,
  onSmsClick: () -> Unit,
  onDetailsClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val isDark = isSystemInDarkTheme()

  val arrowIcon = when {
    call.isMissed -> Icons.Rounded.CallMissed
    call.isIncoming -> Icons.AutoMirrored.Rounded.CallReceived
    else -> Icons.AutoMirrored.Rounded.CallMade
  }

  val isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE
  val callPrimaryColor = if (isM3E) MaterialTheme.colorScheme.primary else DialerGreen

  val arrowTint = when {
    call.isMissed -> DialerRed
    call.isIncoming -> MaterialTheme.colorScheme.onSurfaceVariant
    else -> callPrimaryColor
  }

  val buttonBg = if (isM3E) MaterialTheme.colorScheme.surfaceVariant else if (isDark) Color(0xFF2A2A30) else Color(0xFFF2F2F7)
  val expandedBg = if (isM3E) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f) else if (isDark) Color(0xFF1E1E24) else Color(0xFFF5F5FA)

  val rowBackground by androidx.compose.animation.animateColorAsState(
    targetValue = if (isExpanded) expandedBg else Color.Transparent,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "recent_row_bg"
  )

  val verticalPadding by animateDpAsState(
    targetValue = if (isExpanded) 16.dp else 14.dp,
    animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
    label = "recent_row_padding"
  )

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(rowBackground)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f)),
        onClick = onRowClick
      )
      .padding(horizontal = 18.dp, vertical = verticalPadding)
  ) {
    AnimatedContent(
      targetState = isExpanded,
      transitionSpec = {
        (
          fadeIn(animationSpec = tween(durationMillis = 220, delayMillis = 50)) +
            slideInVertically(animationSpec = tween(durationMillis = 220)) { height -> height / 10 }
          ).togetherWith(fadeOut(animationSpec = tween(durationMillis = 120)))
          .using(
            SizeTransform(
              clip = false,
              sizeAnimationSpec = { _, _ ->
                spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
              }
            )
          )
      },
      label = "recent_row_expand"
    ) { expanded ->
    if (!expanded) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Icon(
          imageVector = arrowIcon,
          contentDescription = null,
          tint = arrowTint,
          modifier = Modifier.size(18.dp)
        )

        Spacer(modifier = Modifier.width(14.dp))

        Text(
          text = call.displayName,
          color = if (call.isMissed) DialerRed else MaterialTheme.colorScheme.onBackground,
          fontSize = 16.sp,
          fontWeight = FontWeight.Medium,
          modifier = Modifier.weight(1f)
        )

        Text(
          text = call.time,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 13.sp
        )
      }
    } else {
      Column(modifier = Modifier.fillMaxWidth()) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.Top
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = call.displayName,
              color = MaterialTheme.colorScheme.onBackground,
              fontSize = 22.sp,
              fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
              text = "${call.phoneType} ... ${call.number}",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              fontSize = 13.sp
            )
          }

          Box(
            modifier = Modifier
              .size(44.dp)
              .clip(CircleShape)
              .background(Color(0xFF4A80F6)),
            contentAlignment = Alignment.Center
          ) {
            Text(
              text = call.initial,
              color = Color.White,
              fontSize = 18.sp,
              fontWeight = FontWeight.Bold
            )
          }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(
            imageVector = arrowIcon,
            contentDescription = null,
            tint = arrowTint,
            modifier = Modifier.size(16.dp)
          )

          Spacer(modifier = Modifier.width(8.dp))

          Text(
            text = call.callTypeDetails,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp
          )
        }

        Text(
          text = call.time,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          fontSize = 12.sp,
          modifier = Modifier.padding(start = 24.dp, top = 2.dp)
        )

        Spacer(modifier = Modifier.height(18.dp))

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(buttonBg)
              .clickable(onClick = onCallClick),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = Icons.Rounded.Phone,
              contentDescription = stringResource(R.string.opui_call),
              tint = callPrimaryColor,
              modifier = Modifier.size(22.dp)
            )
          }

          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(buttonBg)
              .clickable(onClick = onSmsClick),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = Icons.Rounded.ChatBubble,
              contentDescription = stringResource(R.string.opui_message),
              tint = Color(0xFF2A7FF6),
              modifier = Modifier.size(20.dp)
            )
          }

          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(buttonBg)
              .clickable(onClick = onDetailsClick),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = Icons.Rounded.FormatListBulleted,
              contentDescription = stringResource(R.string.opui_info),
              tint = MaterialTheme.colorScheme.onBackground,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }
    }
    }
  }
}

package com.worklyindia.aivoice.openuiphone.ui.screen

import androidx.activity.compose.BackHandler
import com.worklyindia.aivoice.openuiphone.service.InCallManager
import com.worklyindia.aivoice.openuiphone.ui.components.FloatingIncomingCallBanner

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.openuiphone.model.DialerTab
import com.worklyindia.aivoice.openuiphone.ui.components.CallButton
import com.worklyindia.aivoice.openuiphone.ui.components.ContactsScreen
import com.worklyindia.aivoice.openuiphone.ui.components.DialpadGrid
import com.worklyindia.aivoice.openuiphone.ui.components.IslandNavigationBar
import com.worklyindia.aivoice.openuiphone.ui.components.NumberDisplayArea
import com.worklyindia.aivoice.openuiphone.ui.components.RecentsScreen
import com.worklyindia.aivoice.openuiphone.ui.theme.DarkBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.LightBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.PureBlackBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppWallpaperActive
import com.worklyindia.aivoice.openuiphone.viewmodel.DialerViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialerScreen(
  modifier: Modifier = Modifier,
  viewModel: DialerViewModel = viewModel(),
  onRequestDefaultDialer: () -> Unit = {}
) {
  val context = LocalContext.current
  val isDark = isSystemInDarkTheme()
  val rawNumber by viewModel.rawNumber.collectAsStateWithLifecycle()
  val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
  val recents by viewModel.recents.collectAsStateWithLifecycle()
  val contacts by viewModel.contacts.collectAsStateWithLifecycle()

  var isMenuExpanded by remember { mutableStateOf(false) }
  var showAboutDialog by remember { mutableStateOf(false) }
  var showSettingsDialog by remember { mutableStateOf(false) }

  val activeCallState by InCallManager.activeCall.collectAsStateWithLifecycle()
  var expandIncomingCallToFullScreen by remember { mutableStateOf(false) }
  var callUiMinimized by remember { mutableStateOf(false) }
  var pendingAddNumber by remember { mutableStateOf<String?>(null) }
  var pickerNumber by remember { mutableStateOf<String?>(null) }

  val keyguardManager = remember { context.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager }
  val isLocked = keyguardManager?.isKeyguardLocked == true
  val isIncomingRinging = activeCallState?.state == android.telecom.Call.STATE_RINGING

  LaunchedEffect(activeCallState?.state) {
    if (activeCallState?.state != android.telecom.Call.STATE_RINGING) {
      expandIncomingCallToFullScreen = false
    }
    if (activeCallState == null || activeCallState?.state == android.telecom.Call.STATE_DISCONNECTED) {
      callUiMinimized = false
    }
  }

  val isBackHandlerEnabled = showSettingsDialog || showAboutDialog || isMenuExpanded || (activeCallState != null) || (selectedTab == DialerTab.DIALPAD && rawNumber.isNotEmpty()) || selectedTab != DialerTab.RECENTS

  BackHandler(enabled = isBackHandlerEnabled) {
    when {
      showSettingsDialog -> showSettingsDialog = false
      showAboutDialog -> showAboutDialog = false
      isMenuExpanded -> isMenuExpanded = false
      activeCallState != null -> {
        if (activeCallState?.state != android.telecom.Call.STATE_RINGING) {
          callUiMinimized = true
        }
      }
      selectedTab == DialerTab.DIALPAD && rawNumber.isNotEmpty() -> viewModel.clearNumber()
      else -> {
        val handled = viewModel.navigateBack()
        if (!handled && selectedTab != DialerTab.RECENTS) {
          viewModel.selectTab(DialerTab.RECENTS)
        }
      }
    }
  }

  val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
    contract = androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
  ) { _ ->
    viewModel.loadCallLogs(context)
    viewModel.loadContacts(context)
  }

  LaunchedEffect(Unit) {
    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALL_LOG) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
      viewModel.loadCallLogs(context)
    }
    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
      viewModel.loadContacts(context)
    }
  }

  val themeMode = LocalAppThemeMode.current
  val isM3E = themeMode == AppThemeMode.MATERIAL_3_EXPRESSIVE

  var contactCard by remember { mutableStateOf<com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget?>(null) }
  val tabsAlpha by animateFloatAsState(
    targetValue = if (contactCard == null) 1f else 0f,
    animationSpec = tween(durationMillis = 180),
    label = "tabs_alpha"
  )

  BackHandler(enabled = contactCard != null) {
    contactCard = null
  }

  val density = LocalDensity.current
  var navigationBarHeightPx by remember { mutableStateOf(0) }
  val navigationBarHeight = with(density) { navigationBarHeightPx.toDp() }
  val bottomUiPadding = navigationBarHeight + 8.dp
  val systemNavBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  val backgroundColor = if (LocalAppWallpaperActive.current) {
    Color.Transparent
  } else if (isM3E) {
    MaterialTheme.colorScheme.background
  } else when {
    !isDark -> LightBackground
    selectedTab == DialerTab.DIALPAD -> DarkBackground
    else -> PureBlackBackground
  }

  // The Phone Activity's content is already laid out below the status bar
  // on the supported device window configuration. Do not add another top
  // inset here: it creates a second blank strip above every Phone tab.
  Box(modifier = modifier.fillMaxSize().background(backgroundColor)) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .graphicsLayer { alpha = tabsAlpha }
    ) {
    Scaffold(
      modifier = Modifier
        .fillMaxSize()
        .background(backgroundColor),
      containerColor = backgroundColor,
      contentWindowInsets = WindowInsets(0, 0, 0, 0),
      topBar = {
        if (selectedTab == DialerTab.DIALPAD) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(44.dp)
              .padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "Phone",
              color = MaterialTheme.colorScheme.onBackground,
              fontSize = 18.sp,
              lineHeight = 24.sp,
              fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.weight(1f))
            AnimatedVisibility(
              visible = rawNumber.isNotEmpty(),
              enter = fadeIn(),
              exit = fadeOut()
            ) {
              IconButton(
                onClick = {
                  try {
                    val intent = Intent(Intent.ACTION_INSERT).apply {
                      type = ContactsContract.Contacts.CONTENT_TYPE
                      putExtra(ContactsContract.Intents.Insert.PHONE, rawNumber)
                      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                  } catch (_: Exception) {}
                }
              ) {
                Icon(
                  imageVector = Icons.Rounded.Add,
                  contentDescription = stringResource(R.string.opui_create_contact),
                  modifier = Modifier.size(24.dp),
                  tint = MaterialTheme.colorScheme.onBackground
                )
              }
            }
            IconButton(onClick = { viewModel.selectTab(DialerTab.CONTACTS) }) {
              Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = stringResource(R.string.opui_search_contacts),
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onBackground
              )
            }
            Box {
              IconButton(onClick = { isMenuExpanded = true }) {
                Icon(
                  imageVector = Icons.Rounded.MoreVert,
                  contentDescription = stringResource(R.string.opui_menu_more),
                  modifier = Modifier.size(22.dp),
                  tint = MaterialTheme.colorScheme.onBackground
                )
              }
              DropdownMenu(
                expanded = isMenuExpanded,
                onDismissRequest = { isMenuExpanded = false },
                modifier = Modifier.background(MaterialTheme.colorScheme.surface)
              ) {
                DropdownMenuItem(
                  text = { Text("Settings", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
                  onClick = {
                    isMenuExpanded = false
                    showSettingsDialog = true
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
      }
    ) { innerPadding ->
      Crossfade(
        targetState = selectedTab,
        label = "tab_crossfade",
        modifier = Modifier
          .fillMaxSize()
          .padding(top = if (selectedTab == DialerTab.DIALPAD) innerPadding.calculateTopPadding() else 0.dp)
      ) { tab ->
        when (tab) {
          DialerTab.DIALPAD -> {
            DialpadContent(
              number = rawNumber,
              contacts = contacts,
              recents = recents,
              onSelectMatch = { matchedNumber -> viewModel.selectNumber(matchedNumber) },
              bottomPadding = bottomUiPadding,
              onDigitClick = { digit -> viewModel.onDigitClick(digit, context) },
              onDigitLongClick = { digit, symbol -> viewModel.onDigitLongClick(digit, symbol, context) },
              onBackspaceClick = { viewModel.onBackspaceClick(context) },
              onBackspaceLongClick = { viewModel.onBackspaceLongClick(context) },
              onCallClick = { viewModel.onCallClick(context) }
            )
          }
          DialerTab.RECENTS -> {
            RecentsScreen(
              recents = recents,
              bottomContentPadding = bottomUiPadding,
              onCallClick = { number, name, photoUri ->
                viewModel.initiateCall(number = number, name = name, photoUri = photoUri, context = context)
              },
              onRequestPermissions = {
                permissionLauncher.launch(
                  arrayOf(
                    android.Manifest.permission.READ_CALL_LOG,
                    android.Manifest.permission.READ_CONTACTS,
                    android.Manifest.permission.WRITE_CONTACTS,
                    android.Manifest.permission.READ_PHONE_STATE,
                    android.Manifest.permission.CALL_PHONE
                  )
                )
              },
              onRefresh = { viewModel.loadCallLogs(context) },
              onOpenContactCard = { contact ->
                contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.View(contact)
              },
              onOpenUnknownCall = { call ->
                contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Unknown(
                  number = call.number,
                  callLogId = call.id
                )
              }
            )
          }
          DialerTab.CONTACTS -> {
            ContactsScreen(
              contacts = contacts,
              bottomContentPadding = bottomUiPadding,
              onContactClick = { number, name, photoUri ->
                viewModel.initiateCall(number = number, name = name, photoUri = photoUri, context = context)
              },
              onRequestPermissions = {
                permissionLauncher.launch(
                  arrayOf(
                    android.Manifest.permission.READ_CALL_LOG,
                    android.Manifest.permission.READ_CONTACTS,
                    android.Manifest.permission.WRITE_CONTACTS,
                    android.Manifest.permission.READ_PHONE_STATE,
                    android.Manifest.permission.CALL_PHONE
                  )
                )
              },
              onRefresh = { viewModel.loadContacts(context) },
              onOpenContactCard = { contact ->
                contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.View(contact)
              },
              onCreateContact = {
                contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Edit(contact = null)
              },
              onRequestDefaultDialer = onRequestDefaultDialer
            )
          }
        }
      }
    }

    IslandNavigationBar(
      selectedTab = selectedTab,
      onTabSelected = { tab -> viewModel.selectTab(tab) },
      onSmsClick = {
        // Never redirect the SMS tab to a GitHub release page. Open the
        // device's configured SMS application, or fall back to its SMS
        // compose handler when the default package has no launcher activity.
        val defaultSmsPackage = runCatching {
          android.provider.Telephony.Sms.getDefaultSmsPackage(context)
        }.getOrNull()
        val smsLaunchIntent = defaultSmsPackage
          ?.let { context.packageManager.getLaunchIntentForPackage(it) }
        val opened = runCatching {
          val intent = smsLaunchIntent ?: Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("smsto:")
          )
          intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
          context.startActivity(intent)
        }.isSuccess
        if (!opened) {
          android.widget.Toast.makeText(
            context,
            "No SMS app is available on this device.",
            android.widget.Toast.LENGTH_SHORT
          ).show()
        }
      },
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .onSizeChanged { navigationBarHeightPx = it.height }
    )
    }

    AnimatedContent(
      targetState = contactCard,
      transitionSpec = {
        if (targetState != null) {
          (
            slideInVertically(
              animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
              initialOffsetY = { height -> height / 2 }
            ) + fadeIn(animationSpec = tween(220))
            ).togetherWith(fadeOut(animationSpec = tween(120)))
        } else {
          fadeIn(animationSpec = tween(180)).togetherWith(
            slideOutVertically(animationSpec = tween(260)) { height -> height } +
              fadeOut(animationSpec = tween(200))
          )
        }
      },
      label = "contact_card",
      modifier = Modifier.fillMaxSize()
    ) { target ->
      if (target == null) {
        Box(modifier = Modifier.fillMaxSize())
      } else {
        Box(
          modifier = Modifier
            .fillMaxSize()
        ) {
          Box(
            modifier = Modifier
              .fillMaxSize()
              .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
              ) {}
          )

          when (target) {
            is com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.View -> {
              com.worklyindia.aivoice.openuiphone.ui.components.ContactDetailView(
                contact = target.contact,
                isM3E = isM3E,
                bottomContentPadding = systemNavBarPadding,
                onBack = { contactCard = null },
                onCall = { number, name, photoUri ->
                  viewModel.initiateCall(number = number, name = name, photoUri = photoUri, context = context)
                },
                onMessage = { number ->
                  com.worklyindia.aivoice.openuiphone.util.SmsHelper.openSmsConversation(context, number)
                },
                onEdit = {
                  contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Edit(target.contact)
                },
                onChanged = {
                  viewModel.loadContacts(context)
                  viewModel.loadCallLogs(context)
                },
                onDeleted = {
                  contactCard = null
                  viewModel.loadContacts(context)
                  viewModel.loadCallLogs(context)
                }
              )
            }

            is com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Edit -> {
              com.worklyindia.aivoice.openuiphone.ui.components.ContactEditView(
                contact = target.contact,
                isM3E = isM3E,
                initialNumber = target.initialNumber,
                bottomContentPadding = systemNavBarPadding,
                onCancel = {
                  contactCard = target.contact?.let {
                    com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.View(it)
                  }
                },
                onSaved = {
                  viewModel.loadContacts(context)
                  contactCard = target.contact?.let {
                    com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.View(it)
                  }
                }
              )
            }

            is com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Unknown -> {
              com.worklyindia.aivoice.openuiphone.ui.components.UnknownNumberView(
                number = target.number,
                isM3E = isM3E,
                bottomContentPadding = systemNavBarPadding,
                onBack = { contactCard = null },
                onCall = {
                  viewModel.initiateCall(number = target.number, name = null, context = context)
                },
                onMessage = {
                  com.worklyindia.aivoice.openuiphone.util.SmsHelper.openSmsConversation(context, target.number)
                },
                onAddToContacts = { pendingAddNumber = target.number },
                onDeleteFromLog = {
                  target.callLogId?.let { id ->
                    try {
                      context.contentResolver.delete(
                        android.provider.CallLog.Calls.CONTENT_URI,
                        "${android.provider.CallLog.Calls._ID}=?",
                        arrayOf(id.toString())
                      )
                    } catch (_: Exception) {}
                  }
                  contactCard = null
                  viewModel.loadCallLogs(context)
                }
              )
            }
          }
        }
      }
    }

    if (activeCallState != null && isIncomingRinging && !isLocked && !expandIncomingCallToFullScreen) {
      FloatingIncomingCallBanner(
        call = activeCallState!!,
        onAnswer = { InCallManager.answerCall() },
        onDecline = { InCallManager.rejectCall() },
        onExpand = { expandIncomingCallToFullScreen = true },
        modifier = Modifier.align(Alignment.TopCenter)
      )
    }

    val callDisconnected = activeCallState?.state == android.telecom.Call.STATE_DISCONNECTED
    val showFullScreenCall = activeCallState != null &&
      !callDisconnected &&
      !callUiMinimized &&
      (!isIncomingRinging || isLocked || expandIncomingCallToFullScreen)

    if (activeCallState != null && !callDisconnected && callUiMinimized) {
      ReturnToCallChip(
        state = activeCallState!!,
        onOpen = { callUiMinimized = false },
        modifier = Modifier.align(Alignment.TopCenter)
      )
    }

    AnimatedVisibility(
      visible = showFullScreenCall,
      enter = slideInVertically(
        initialOffsetY = { fullHeight -> fullHeight },
        animationSpec = spring(
          dampingRatio = 0.82f,
          stiffness = Spring.StiffnessMediumLow
        )
      ) + fadeIn(
        animationSpec = tween(350, easing = LinearOutSlowInEasing)
      ),
      exit = slideOutVertically(
        targetOffsetY = { fullHeight -> fullHeight },
        animationSpec = tween(280, easing = FastOutLinearInEasing)
      ) + fadeOut(
        animationSpec = tween(250)
      )
    ) {
      ActiveCallScreen()
    }

    val sheetNumber = pendingAddNumber
    if (sheetNumber != null) {
      androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = { pendingAddNumber = null },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
        ) {
          Text(
            text = sheetNumber,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
          )
          Spacer(modifier = Modifier.height(12.dp))
          AddNumberSheetRow(
            icon = Icons.Rounded.PersonAdd,
            title = "Create new contact"
          ) {
            contactCard = com.worklyindia.aivoice.openuiphone.ui.components.ContactCardTarget.Edit(
              contact = null,
              initialNumber = sheetNumber
            )
            pendingAddNumber = null
          }
          AddNumberSheetRow(
            icon = Icons.Rounded.Contacts,
            title = "Add to existing contact"
          ) {
            pickerNumber = sheetNumber
            pendingAddNumber = null
          }
        }
      }
    }

    val numberForExisting = pickerNumber
    if (numberForExisting != null) {
      com.worklyindia.aivoice.openuiphone.ui.components.ContactSinglePickerDialog(
        title = "Add number to contact",
        contacts = contacts,
        onSelect = { contact ->
          com.worklyindia.aivoice.openuiphone.repository.ContactsRepository.addPhoneToContact(
            context,
            contact.id,
            numberForExisting
          )
          viewModel.loadContacts(context)
        },
        onDismiss = { pickerNumber = null }
      )
    }

    if (showAboutDialog) {
      com.worklyindia.aivoice.openuiphone.ui.components.AboutOpenUiDialog(
        onDismiss = { showAboutDialog = false }
      )
    }

    if (showSettingsDialog) {
      com.worklyindia.aivoice.openuiphone.ui.components.SettingsDialog(
        onDismiss = { showSettingsDialog = false }
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DialpadContent(
  number: String,
  contacts: List<com.worklyindia.aivoice.openuiphone.model.ContactItem>,
  recents: List<com.worklyindia.aivoice.openuiphone.model.RecentCall>,
  onSelectMatch: (String) -> Unit,
  bottomPadding: Dp,
  onDigitClick: (String) -> Unit,
  onDigitLongClick: (digit: String, symbol: String) -> Unit,
  onBackspaceClick: () -> Unit,
  onBackspaceLongClick: () -> Unit,
  onCallClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val view = androidx.compose.ui.platform.LocalView.current
  val haptic = LocalHapticFeedback.current

  Column(
    modifier = modifier.fillMaxSize(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.SpaceBetween
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f),
    contentAlignment = Alignment.BottomCenter
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        NumberDisplayArea(number = number)
        val digits = number.filter { it.isDigit() }
        if (digits.length >= 3) {
          val contactMatches = contacts.filter { contact ->
            contact.number.filter { it.isDigit() }.contains(digits)
          }.take(3)
          val recentMatches = recents.filter { call ->
            call.number.filter { it.isDigit() }.contains(digits) &&
              contactMatches.none { it.number.filter { ch -> ch.isDigit() } == call.number.filter { ch -> ch.isDigit() } }
          }.take(2)
          (contactMatches.map { Triple(it.name, it.number, it.photoUri) } +
            recentMatches.map { Triple(it.displayName, it.number, it.photoUri) })
            .take(4)
            .forEach { (matchName, matchNumber, _) ->
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable { onSelectMatch(matchNumber) }
                  .padding(horizontal = 28.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = matchName,
                  color = MaterialTheme.colorScheme.onBackground,
                  fontSize = 13.sp,
                  modifier = Modifier.weight(1f),
                  maxLines = 1
                )
                Text(
                  text = matchNumber,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  fontSize = 12.sp,
                  maxLines = 1
                )
              }
            }
        }
      }
    }

    Spacer(modifier = Modifier.height(10.dp))

    DialpadGrid(
      onDigitClick = onDigitClick,
      onDigitLongClick = onDigitLongClick
    )

    Spacer(modifier = Modifier.height(28.dp))

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .padding(bottom = bottomPadding, start = 24.dp, end = 24.dp),
      contentAlignment = Alignment.Center
    ) {
      if (number.isEmpty()) {
        CallButton(onClick = onCallClick)
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          val smsInteractionSource = remember { MutableInteractionSource() }
          val isSmsPressed by smsInteractionSource.collectIsPressedAsState()
          val smsScale by animateFloatAsState(
            targetValue = if (isSmsPressed) 0.88f else 1.0f,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
            label = "sms_scale"
          )

          val isM3E = LocalAppThemeMode.current == AppThemeMode.MATERIAL_3_EXPRESSIVE
          val smsBgColor = if (isM3E) MaterialTheme.colorScheme.secondaryContainer else Color(0xFF1976D2)
          val smsIconTint = if (isM3E) MaterialTheme.colorScheme.onSecondaryContainer else Color.White
          val buttonSize = if (isM3E) 46.dp else 38.dp

          Box(
            modifier = Modifier.width(96.dp),
            contentAlignment = Alignment.Center
          ) {
            Box(
              modifier = Modifier
                .size(buttonSize)
                .graphicsLayer {
                  scaleX = smsScale
                  scaleY = smsScale
                }
                .clip(CircleShape)
                .background(smsBgColor)
                .clickable(
                  interactionSource = smsInteractionSource,
                  indication = androidx.compose.material3.ripple(color = smsIconTint),
                  onClick = {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    com.worklyindia.aivoice.openuiphone.util.SmsHelper.openSmsConversation(context, number)
                  }
                )
                .testTag("sms_button"),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.Sms,
                contentDescription = stringResource(id = R.string.opui_send_sms),
                tint = smsIconTint,
                modifier = Modifier.size(if (isM3E) 22.dp else 19.dp)
              )
            }
          }

          Box(
            modifier = Modifier.width(if (isM3E) 116.dp else 96.dp),
            contentAlignment = Alignment.Center
          ) {
            CallButton(onClick = onCallClick)
          }

          val backspaceInteractionSource = remember { MutableInteractionSource() }
          val isBackspacePressed by backspaceInteractionSource.collectIsPressedAsState()
          val backspaceScale by animateFloatAsState(
            targetValue = if (isBackspacePressed) 0.88f else 1.0f,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
            label = "backspace_scale"
          )
          val backspaceBg = if (isM3E) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent

          Box(
            modifier = Modifier.width(96.dp),
            contentAlignment = Alignment.Center
          ) {
            Box(
              modifier = Modifier
                .size(buttonSize)
                .graphicsLayer {
                  scaleX = backspaceScale
                  scaleY = backspaceScale
                }
                .clip(CircleShape)
                .background(backspaceBg)
                .combinedClickable(
                  interactionSource = backspaceInteractionSource,
                  indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.onBackground),
                  onClick = {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    onBackspaceClick()
                  },
                  onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onBackspaceLongClick()
                  }
                )
                .testTag("backspace_button"),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                contentDescription = stringResource(id = R.string.opui_erase),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ReturnToCallChip(
  state: com.worklyindia.aivoice.openuiphone.service.ActiveCallState,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier
) {
  val minutes = state.durationSeconds / 60
  val seconds = state.durationSeconds % 60
  val duration = String.format("%02d:%02d", minutes, seconds)

  Surface(
    shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 10.dp,
    modifier = modifier
      .padding(top = 8.dp)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.primary)
      ) { onOpen() }
      .testTag("return_to_call_chip")
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Icon(
        imageVector = Icons.Rounded.Phone,
        contentDescription = null,
        tint = com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen,
        modifier = Modifier.size(18.dp)
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = state.name.ifBlank { state.number },
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = duration,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )
    }
  }
}

@Composable
private fun AddNumberSheetRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  title: String,
  onClick: () -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(22.dp)
    )
    Spacer(modifier = Modifier.width(14.dp))
    Text(
      text = title,
      fontSize = 15.sp,
      fontWeight = FontWeight.Medium,
      color = MaterialTheme.colorScheme.onSurface
    )
  }
}

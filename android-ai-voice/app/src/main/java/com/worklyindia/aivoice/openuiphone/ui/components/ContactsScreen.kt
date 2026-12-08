package com.worklyindia.aivoice.openuiphone.ui.components

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.material3.Checkbox
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.worklyindia.aivoice.R
import com.worklyindia.aivoice.openuiphone.model.ContactItem
import com.worklyindia.aivoice.openuiphone.repository.ContactsRepository
import com.worklyindia.aivoice.openuiphone.ui.theme.AppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.DialerGreen
import com.worklyindia.aivoice.openuiphone.ui.theme.LightBackground
import com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppThemeMode
import com.worklyindia.aivoice.openuiphone.ui.theme.PureBlackBackground
import com.worklyindia.aivoice.openuiphone.util.ContactGroupsStore
import com.worklyindia.aivoice.openuiphone.util.ContactTrashStore
import com.worklyindia.aivoice.openuiphone.util.LocalContactGroup
import com.worklyindia.aivoice.openuiphone.util.SmsHelper
import com.worklyindia.aivoice.openuiphone.util.TrashedContact

private enum class ContactsSubView {
  MAIN,
  FAVORITES,
  GROUPS,
  GROUP_DETAIL,
  GROUP_MEMBERS,
  TRASH
}

@Composable
fun ContactsScreen(
  contacts: List<ContactItem>,
  bottomContentPadding: Dp = 0.dp,
  onContactClick: (number: String, name: String?, photoUri: String?) -> Unit,
  onRequestPermissions: () -> Unit,
  onRefresh: () -> Unit,
  onOpenContactCard: (ContactItem) -> Unit = {},
  onCreateContact: () -> Unit = {},
  onRequestDefaultDialer: () -> Unit = {},
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val isDark = isSystemInDarkTheme()
  val themeMode = LocalAppThemeMode.current
  val isM3E = themeMode == AppThemeMode.MATERIAL_3_EXPRESSIVE

  // One row per contact even if the contact has several phone numbers.
  val uniqueContacts = remember(contacts) { contacts.distinctBy { it.id } }

  var currentView by remember { mutableStateOf(ContactsSubView.MAIN) }
  val backStack = remember { mutableStateListOf<ContactsSubView>() }
  var selectedGroupId by remember { mutableStateOf<Long?>(null) }
  var searchQuery by remember { mutableStateOf("") }
  var isSearchVisible by remember { mutableStateOf(false) }
  var expandedContactId by remember { mutableStateOf<Long?>(null) }
  var refreshTick by remember { mutableStateOf(0) }

  var groups by remember { mutableStateOf<List<LocalContactGroup>>(emptyList()) }
  var trash by remember { mutableStateOf<List<TrashedContact>>(emptyList()) }
  var showCreateGroupDialog by remember { mutableStateOf(false) }
  var showRenameGroupDialog by remember { mutableStateOf(false) }
  var showFavoritesPicker by remember { mutableStateOf(false) }
  var showSettingsDialog by remember { mutableStateOf(false) }
  var showAboutDialog by remember { mutableStateOf(false) }
  var groupToDelete by remember { mutableStateOf<LocalContactGroup?>(null) }

  val favorites = remember(uniqueContacts) { uniqueContacts.filter { it.isFavorite } }
  val selectedGroup = remember(groups, selectedGroupId) { groups.firstOrNull { it.id == selectedGroupId } }
  val selectedGroupMembers = remember(selectedGroup, uniqueContacts) {
    val ids = selectedGroup?.memberIds?.toSet() ?: emptySet()
    uniqueContacts.filter { ids.contains(it.id) }
  }

  val hasContactsPermission = ContextCompat.checkSelfPermission(
    context,
    Manifest.permission.READ_CONTACTS
  ) == PackageManager.PERMISSION_GRANTED

  val screenBg = if (com.worklyindia.aivoice.openuiphone.ui.theme.LocalAppWallpaperActive.current) {
    Color.Transparent
  } else if (isM3E) {
    MaterialTheme.colorScheme.background
  } else if (isDark) {
    PureBlackBackground
  } else {
    LightBackground
  }
  val cardBg = if (isM3E) {
    MaterialTheme.colorScheme.surfaceContainerHigh
  } else if (isDark) {
    Color(0xFF1E1E22)
  } else {
    Color(0xFFF2F2F7)
  }
  val iconCircleBg = if (isM3E) {
    MaterialTheme.colorScheme.secondaryContainer
  } else if (isDark) {
    Color(0xFF303036)
  } else {
    Color(0xFFE5E5EA)
  }
  val dividerColor = if (isM3E) {
    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
  } else if (isDark) {
    Color(0xFF292930)
  } else {
    Color(0xFFE5E5EA)
  }
  val textMuted = if (isM3E) {
    MaterialTheme.colorScheme.onSurfaceVariant
  } else if (isDark) {
    Color(0xFF8E8E93)
  } else {
    Color(0xFF6E6E73)
  }
  val callPrimary = if (isM3E) MaterialTheme.colorScheme.primary else DialerGreen
  val cardShape = if (isM3E) RoundedCornerShape(20.dp) else RoundedCornerShape(22.dp)

  fun navigateTo(next: ContactsSubView) {
    backStack.add(currentView)
    currentView = next
  }

  fun goBack() {
    currentView = if (backStack.isNotEmpty()) {
      backStack.removeAt(backStack.lastIndex)
    } else {
      ContactsSubView.MAIN
    }
  }

  fun refreshData() {
    refreshTick++
    groups = ContactGroupsStore.load(context)
    trash = ContactTrashStore.load(context)
    onRefresh()
  }

  LaunchedEffect(refreshTick, hasContactsPermission) {
    groups = ContactGroupsStore.load(context)
    trash = ContactTrashStore.load(context)
  }

  BackHandler(enabled = isSearchVisible || currentView != ContactsSubView.MAIN) {
    if (isSearchVisible) {
      isSearchVisible = false
      searchQuery = ""
    } else {
      goBack()
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(screenBg)
      
  ) {
    if (showAboutDialog) {
      AboutOpenUiDialog(onDismiss = { showAboutDialog = false })
    }

    if (showSettingsDialog) {
      SettingsDialog(onDismiss = { showSettingsDialog = false })
    }

    if (!hasContactsPermission) {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(horizontal = 18.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier.padding(24.dp)
        ) {
          Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            tint = textMuted,
            modifier = Modifier.size(56.dp)
          )
          Spacer(modifier = Modifier.height(16.dp))
          Text(
            text = stringResource(R.string.opui_access_contacts_needed),
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = stringResource(R.string.opui_access_contacts_desc),
            color = textMuted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(24.dp))
          Button(
            onClick = onRequestPermissions,
            colors = ButtonDefaults.buttonColors(containerColor = callPrimary),
            shape = RoundedCornerShape(20.dp)
          ) {
            Text(
              text = stringResource(R.string.opui_grant_access),
              color = Color.White,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }
      return@Column
    }

    AnimatedContent(
      targetState = currentView,
      transitionSpec = {
        val toCard = false
        if (toCard) {
          (
            fadeIn(animationSpec = tween(260)) +
              slideInVertically(
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                initialOffsetY = { height -> height / 3 }
              )
            ).togetherWith(fadeOut(animationSpec = tween(160)))
            .using(SizeTransform(clip = false))
        } else {
          val forward = targetState.ordinal > initialState.ordinal
          (
            fadeIn(animationSpec = tween(260)) +
              slideInHorizontally(
                animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
              ) { width -> if (forward) width / 4 else -width / 4 }
            ).togetherWith(
            fadeOut(animationSpec = tween(150)) +
              slideOutHorizontally(animationSpec = tween(220)) { width ->
                if (forward) -width / 12 else width / 12
              }
          ).using(
            SizeTransform(
              clip = false,
              sizeAnimationSpec = { _, _ ->
                spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
              }
            )
          )
        }
      },
      contentKey = { it },
      label = "contacts_screen_transition",
      modifier = Modifier.fillMaxSize()
    ) { subView ->
      when (subView) {
        ContactsSubView.MAIN -> MainContactsView(
          contacts = uniqueContacts,
          searchQuery = searchQuery,
          isSearchVisible = isSearchVisible,
          expandedContactId = expandedContactId,
          cardBg = cardBg,
          iconCircleBg = iconCircleBg,
          dividerColor = dividerColor,
          textMuted = textMuted,
          callPrimary = callPrimary,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          onSearchQueryChange = { searchQuery = it },
          onToggleSearch = { isSearchVisible = !isSearchVisible },
          onRefresh = { refreshData() },
          onOpenSettings = { showSettingsDialog = true },
          onRequestDefaultDialer = onRequestDefaultDialer,
          onOpenAbout = { showAboutDialog = true },
          onAddContact = onCreateContact,
          onNavigateFavorites = { navigateTo(ContactsSubView.FAVORITES) },
          onNavigateGroups = { navigateTo(ContactsSubView.GROUPS) },
          onNavigateTrash = { navigateTo(ContactsSubView.TRASH) },
          onContactClick = onContactClick,
          onContactExpand = { id -> expandedContactId = if (expandedContactId == id) null else id },
          onOpenDetails = onOpenContactCard,
          onDeleteSelected = { ids ->
            ids.forEach { id ->
              val details = ContactsRepository.loadDetails(context, id) ?: return@forEach
              val photoBytes = details.photoUri?.let { uri ->
                ContactsRepository.encodeContactPhoto(context, android.net.Uri.parse(uri))
              }
              if (ContactsRepository.deleteContact(context, id)) {
                ContactTrashStore.add(context, details.name, details.phones.map { it.number }, details.email, photoBytes)
              }
            }
            refreshData()
          }
        )

        ContactsSubView.FAVORITES -> FavoritesContactsView(
          contacts = favorites,
          cardBg = cardBg,
          dividerColor = dividerColor,
          textMuted = textMuted,
          callPrimary = callPrimary,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          expandedContactId = expandedContactId,
          onBack = { goBack() },
          onAddFavorites = { showFavoritesPicker = true },
          onContactClick = onContactClick,
          onContactExpand = { id -> expandedContactId = if (expandedContactId == id) null else id },
          onOpenDetails = onOpenContactCard
        )

        ContactsSubView.GROUPS -> GroupsListView(
          groups = groups,
          cardBg = cardBg,
          iconCircleBg = iconCircleBg,
          textMuted = textMuted,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          onBack = { goBack() },
          onCreateGroup = { showCreateGroupDialog = true },
          onDeleteGroup = { group -> groupToDelete = group },
          onRenameGroup = { group ->
            selectedGroupId = group.id
            showRenameGroupDialog = true
          },
          onSelectGroup = { group ->
            selectedGroupId = group.id
            navigateTo(ContactsSubView.GROUP_DETAIL)
          }
        )

        ContactsSubView.GROUP_DETAIL -> GroupDetailView(
          group = selectedGroup,
          members = selectedGroupMembers,
          cardBg = cardBg,
          dividerColor = dividerColor,
          textMuted = textMuted,
          callPrimary = callPrimary,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          expandedContactId = expandedContactId,
          onBack = { goBack() },
          onAddMembers = { navigateTo(ContactsSubView.GROUP_MEMBERS) },
          onRename = { showRenameGroupDialog = true },
          onDeleteGroup = { selectedGroup?.let { groupToDelete = it } },
          onRemoveMember = { contact ->
            val groupId = selectedGroupId
            if (groupId != null) {
              ContactGroupsStore.toggleMember(context, groupId, contact.id)
              refreshData()
            }
          },
          onContactClick = onContactClick,
          onContactExpand = { id -> expandedContactId = if (expandedContactId == id) null else id },
          onOpenDetails = onOpenContactCard
        )

        ContactsSubView.GROUP_MEMBERS -> GroupMembersPickerView(
          group = selectedGroup,
          contacts = uniqueContacts,
          cardBg = cardBg,
          dividerColor = dividerColor,
          textMuted = textMuted,
          callPrimary = callPrimary,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          onBack = { refreshData(); goBack() },
          onAddMembers = { ids ->
            val groupId = selectedGroupId
            if (groupId != null) {
              val current = ContactGroupsStore.load(context)
                .firstOrNull { it.id == groupId }?.memberIds.orEmpty()
              ContactGroupsStore.setMembers(context, groupId, current + ids)
              refreshData()
            }
          },
          onRemoveMembers = { ids ->
            val groupId = selectedGroupId
            if (groupId != null) {
              val current = ContactGroupsStore.load(context)
                .firstOrNull { it.id == groupId }?.memberIds.orEmpty()
              ContactGroupsStore.setMembers(context, groupId, current - ids)
              refreshData()
            }
          }
        )

        ContactsSubView.TRASH -> TrashView(
          entries = trash,
          cardBg = cardBg,
          dividerColor = dividerColor,
          textMuted = textMuted,
          callPrimary = callPrimary,
          cardShape = cardShape,
          isM3E = isM3E,
          bottomContentPadding = bottomContentPadding,
          onBack = { goBack() },
          onRestore = { entry ->
            ContactsRepository.createContact(
              context = context,
              givenName = entry.name.substringBefore(' ').trim(),
              familyName = entry.name.substringAfter(' ', "").trim(),
              phones = entry.numbers,
              email = entry.email,
              photoBytes = ContactTrashStore.decodePhoto(entry)
            )
            ContactTrashStore.remove(context, entry.id)
            refreshData()
          },
          onDeleteForever = { entry ->
            ContactTrashStore.remove(context, entry.id)
            refreshData()
          },
          onClear = {
            ContactTrashStore.clear(context)
            refreshData()
          }
        )
      }
    }
  }

  if (showCreateGroupDialog) {
    GroupNameDialog(
      dialogTitle = "New group",
      confirmLabel = "Create",
      isM3E = isM3E,
      onDismiss = { showCreateGroupDialog = false },
      onConfirm = { title ->
        val created = ContactGroupsStore.create(context, title)
        refreshData()
        if (created != null) {
          selectedGroupId = created.id
          navigateTo(ContactsSubView.GROUP_DETAIL)
        }
      }
    )
  }

  if (showRenameGroupDialog) {
    val group = groups.firstOrNull { it.id == selectedGroupId }
    GroupNameDialog(
      dialogTitle = "Rename group",
      initialTitle = group?.title ?: "",
      confirmLabel = "Save",
      isM3E = isM3E,
      onDismiss = { showRenameGroupDialog = false },
      onConfirm = { title ->
        val groupId = selectedGroupId
        if (groupId != null) {
          ContactGroupsStore.rename(context, groupId, title)
          refreshData()
        }
      }
    )
  }

  if (showFavoritesPicker) {
    ContactPickerDialog(
      title = "Favorite contacts",
      subtitle = "Tap a contact to add or remove it from favorites",
      contacts = uniqueContacts,
      selectedIds = favorites.map { it.id }.toSet(),
      isM3E = isM3E,
      onToggle = { contact ->
        com.worklyindia.aivoice.openuiphone.repository.ContactsRepository.setFavorite(
          context,
          contact.id,
          !com.worklyindia.aivoice.openuiphone.repository.ContactsRepository.isFavorite(context, contact.id)
        )
        refreshData()
      },
      onDismiss = { showFavoritesPicker = false }
    )
  }

  groupToDelete?.let { group ->
    ConfirmActionDialog(
      title = "Delete group?",
      message = "The group “${group.title}” will be deleted. Contacts will remain in your address book.",
      onConfirm = {
        ContactGroupsStore.delete(context, group.id)
        if (selectedGroupId == group.id) {
          selectedGroupId = null
          if (currentView == ContactsSubView.GROUP_DETAIL || currentView == ContactsSubView.GROUP_MEMBERS) goBack()
        }
        refreshData()
      },
      onDismiss = { groupToDelete = null }
    )
  }
}

@Composable
private fun MainContactsView(
  contacts: List<ContactItem>,
  searchQuery: String,
  isSearchVisible: Boolean,
  expandedContactId: Long?,
  cardBg: Color,
  iconCircleBg: Color,
  dividerColor: Color,
  textMuted: Color,
  callPrimary: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  onSearchQueryChange: (String) -> Unit,
  onToggleSearch: () -> Unit,
  onRefresh: () -> Unit,
  onOpenSettings: () -> Unit,
  onRequestDefaultDialer: () -> Unit,
  onOpenAbout: () -> Unit,
  onAddContact: () -> Unit,
  onNavigateFavorites: () -> Unit,
  onNavigateGroups: () -> Unit,
  onNavigateTrash: () -> Unit,
  onContactClick: (number: String, name: String?, photoUri: String?) -> Unit,
  onContactExpand: (Long) -> Unit,
  onOpenDetails: (ContactItem) -> Unit,
  onDeleteSelected: (Set<Long>) -> Unit
) {
  val context = LocalContext.current
  var isMenuExpanded by remember { mutableStateOf(false) }
  var isStorageMenuExpanded by remember { mutableStateOf(false) }
  var selectionMode by remember { mutableStateOf(false) }
  val selectedContactIds = remember { mutableStateListOf<Long>() }

  val focusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current
  val focusManager = LocalFocusManager.current
  LaunchedEffect(isSearchVisible) {
    if (isSearchVisible) {
      kotlinx.coroutines.delay(120)
      focusRequester.requestFocus()
    } else {
      focusManager.clearFocus()
      keyboardController?.hide()
    }
  }

  val storage by com.worklyindia.aivoice.openuiphone.util.ContactsStorageStore.storage.collectAsState()
  val simAvailable = remember { com.worklyindia.aivoice.openuiphone.util.SimContactsStore.isAvailable(context) }
  val simOperatorName = remember {
    try {
      (context.getSystemService(android.content.Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager)
        ?.simOperatorName
        ?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
      null
    }
  }

  val filteredContacts = remember(contacts, searchQuery) {
    if (searchQuery.isBlank()) {
      contacts.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    } else {
      contacts.filter {
        it.name.contains(searchQuery, ignoreCase = true) || it.number.contains(searchQuery)
      }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
  }

  val groupedContacts = remember(filteredContacts) {
    filteredContacts.groupBy { contact ->
      val firstChar = contact.name.trim().firstOrNull()?.uppercaseChar()
      if (firstChar != null && firstChar.isLetter()) firstChar.toString() else "#"
    }
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      if (selectionMode) {
        Text("${selectedContactIds.size} selected", color = MaterialTheme.colorScheme.onBackground, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        IconButton(onClick = { selectionMode = false; selectedContactIds.clear() }) {
          Icon(Icons.Rounded.Close, contentDescription = "Cancel selection", tint = MaterialTheme.colorScheme.onBackground)
        }
        IconButton(enabled = selectedContactIds.isNotEmpty(), onClick = {
          val ids = selectedContactIds.toSet()
          android.app.AlertDialog.Builder(context)
            .setTitle("Delete ${ids.size} contacts?")
            .setMessage("Selected contacts will be moved to Trash. You can restore them later.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> onDeleteSelected(ids); selectedContactIds.clear(); selectionMode = false }
            .show()
        }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete selected contacts", tint = MaterialTheme.colorScheme.error) }
      } else {
      Text(
        text = stringResource(R.string.opui_app_name),
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f)
      )

      Box {
        IconButton(
          onClick = { isStorageMenuExpanded = true },
          modifier = Modifier.testTag("contacts_storage_selector")
        ) {
          Icon(
            imageVector = Icons.Rounded.SimCard,
            contentDescription = "Save new contacts to",
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(22.dp)
          )
        }

        DropdownMenu(
          expanded = isStorageMenuExpanded,
          onDismissRequest = { isStorageMenuExpanded = false },
          modifier = Modifier.background(MaterialTheme.colorScheme.background)
        ) {
          DropdownMenuItem(
            text = { Text("On this phone", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp) },
            leadingIcon = {
              if (storage == com.worklyindia.aivoice.openuiphone.util.ContactsStorage.DEVICE) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp)
                )
              }
            },
            onClick = {
              com.worklyindia.aivoice.openuiphone.util.ContactsStorageStore.set(
                context,
                com.worklyindia.aivoice.openuiphone.util.ContactsStorage.DEVICE
              )
              isStorageMenuExpanded = false
            }
          )
          DropdownMenuItem(
            text = {
              Text(
                text = if (simAvailable) {
                  "SIM" + (simOperatorName?.let { " · $it" } ?: "")
                } else {
                  "SIM unavailable"
                },
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp
              )
            },
            leadingIcon = {
              if (storage == com.worklyindia.aivoice.openuiphone.util.ContactsStorage.SIM) {
                Icon(
                  imageVector = Icons.Rounded.Check,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp)
                )
              }
            },
            enabled = simAvailable,
            onClick = {
              com.worklyindia.aivoice.openuiphone.util.ContactsStorageStore.set(
                context,
                com.worklyindia.aivoice.openuiphone.util.ContactsStorage.SIM
              )
              isStorageMenuExpanded = false
            }
          )
        }
      }

      IconButton(onClick = onAddContact) {
        Icon(
          imageVector = Icons.Rounded.Add,
          contentDescription = stringResource(R.string.opui_add_contact),
          tint = MaterialTheme.colorScheme.onBackground,
          modifier = Modifier.size(26.dp)
        )
      }

      IconButton(onClick = { selectionMode = true }) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = "Select contacts", tint = MaterialTheme.colorScheme.onBackground)
      }

      IconButton(onClick = onToggleSearch) {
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
            text = {
              Text(
                text = "Settings",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp
              )
            },
            onClick = {
              isMenuExpanded = false
              onOpenSettings()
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
              onOpenAbout()
            }
          )
        }
      }
      }
    }

    AnimatedVisibility(
      visible = isSearchVisible || searchQuery.isNotEmpty(),
      enter = expandVertically(
        animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow),
        expandFrom = Alignment.Top
      ) + fadeIn(animationSpec = tween(180)),
      exit = shrinkVertically(
        animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
        shrinkTowards = Alignment.Top
      ) + fadeOut(animationSpec = tween(120))
    ) {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        placeholder = { Text(stringResource(R.string.opui_search_contacts), color = textMuted, fontSize = 14.sp) },
        leadingIcon = {
          Icon(imageVector = Icons.Rounded.Search, contentDescription = null, tint = textMuted)
        },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(onClick = { onSearchQueryChange("") }) {
              Icon(imageVector = Icons.Rounded.Close, contentDescription = null, tint = textMuted, modifier = Modifier.size(18.dp))
            }
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 12.dp)
          .focusRequester(focusRequester)
          .testTag("contacts_search_input"),
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedContainerColor = cardBg,
          unfocusedContainerColor = cardBg,
          focusedBorderColor = MaterialTheme.colorScheme.primary,
          unfocusedBorderColor = Color.Transparent
        ),
        singleLine = true
      )
    }

    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
      if (searchQuery.isBlank()) {
        item(key = "tile_favorites") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(cardBg)
              .clickable(onClick = onNavigateFavorites)
              .padding(horizontal = 16.dp, vertical = 14.dp)
              .testTag("contacts_tile_favorites"),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(if (isM3E) RoundedCornerShape(12.dp) else CircleShape)
                .background(Color(0xFFFFB800)),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
              )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Favorite contacts",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
              )
            }

            Icon(
              imageVector = Icons.Rounded.ChevronRight,
              contentDescription = null,
              tint = textMuted,
              modifier = Modifier.size(20.dp)
            )
          }
        }

        item(key = "tile_groups") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(cardBg)
              .clickable(onClick = onNavigateGroups)
              .padding(horizontal = 16.dp, vertical = 14.dp)
              .testTag("contacts_tile_groups"),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(if (isM3E) RoundedCornerShape(12.dp) else CircleShape)
                .background(iconCircleBg),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.Group,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp)
              )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Contact groups",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
              )
            }

            Icon(
              imageVector = Icons.Rounded.ChevronRight,
              contentDescription = null,
              tint = textMuted,
              modifier = Modifier.size(20.dp)
            )
          }
        }

        item(key = "tile_trash") {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(cardShape)
              .background(cardBg)
              .clickable(onClick = onNavigateTrash)
              .padding(horizontal = 16.dp, vertical = 14.dp)
              .testTag("contacts_tile_trash"),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Box(
              modifier = Modifier
                .size(40.dp)
                .clip(if (isM3E) RoundedCornerShape(12.dp) else CircleShape)
                .background(MaterialTheme.colorScheme.error.copy(alpha = 0.15f)),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Rounded.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp)
              )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Trash",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
              )
            }

            Icon(
              imageVector = Icons.Rounded.ChevronRight,
              contentDescription = null,
              tint = textMuted,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }

      if (filteredContacts.isEmpty()) {
        item(key = "empty_contacts") {
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 24.dp)
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              Text(
                text = stringResource(R.string.opui_no_contacts),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
              )
              Spacer(modifier = Modifier.height(6.dp))
              Text(
                text = if (searchQuery.isBlank()) {
                  stringResource(R.string.opui_no_contacts_sub)
                } else {
                  stringResource(R.string.opui_no_results)
                },
                fontSize = 13.sp,
                color = textMuted,
                textAlign = TextAlign.Center
              )
            }
          }
        }
      }

      groupedContacts.forEach { (letter, contactsInGroup) ->
        item(key = "letter_header_$letter") {
          Text(
            text = letter,
            color = textMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
          )
        }

        item(key = "group_card_$letter") {
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              contactsInGroup.forEachIndexed { index, contact ->
                ContactRowItem(
                  contact = contact,
                  isExpanded = !selectionMode && expandedContactId == contact.id,
                  selectionMode = selectionMode,
                  isSelected = selectedContactIds.contains(contact.id),
                  onToggleSelection = { id -> if (selectedContactIds.contains(id)) selectedContactIds.remove(id) else selectedContactIds.add(id) },
                  callPrimary = callPrimary,
                  isM3E = isM3E,
                  onRowClick = { onContactExpand(contact.id) },
                  onCallClick = { onContactClick(contact.number, contact.name, contact.photoUri) },
                  onSmsClick = { SmsHelper.openSmsConversation(context, contact.number) },
                  onOpenDetails = { onOpenDetails(contact) }
                )
                if (index < contactsInGroup.size - 1) {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(start = 68.dp)
                      .height(0.5.dp)
                      .background(dividerColor)
                  )
                }
              }
            }
          }
        }
      }

      item(key = "contacts_bottom_spacer") {
        Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
      }
    }
  }
}

@Composable
private fun FavoritesContactsView(
  contacts: List<ContactItem>,
  cardBg: Color,
  dividerColor: Color,
  textMuted: Color,
  callPrimary: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  expandedContactId: Long?,
  onBack: () -> Unit,
  onAddFavorites: () -> Unit,
  onContactClick: (number: String, name: String?, photoUri: String?) -> Unit,
  onContactExpand: (Long) -> Unit,
  onOpenDetails: (ContactItem) -> Unit
) {
  val context = LocalContext.current

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      Spacer(modifier = Modifier.width(6.dp))

      Text(
        text = "Favorite contacts",
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f)
      )

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(Color(0xFFFFB800).copy(alpha = 0.16f))
          .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "${contacts.size}",
          color = Color(0xFFFFB800),
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold
        )
      }

      IconButton(
        onClick = onAddFavorites,
        modifier = Modifier.testTag("favorites_add_button")
      ) {
        Icon(
          imageVector = Icons.Rounded.PersonAdd,
          contentDescription = "Add to favorites",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }
    }

    if (contacts.isEmpty()) {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 24.dp)
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Icon(
            imageVector = Icons.Rounded.Star,
            contentDescription = null,
            tint = Color(0xFFFFB800),
            modifier = Modifier.size(52.dp)
          )
          Spacer(modifier = Modifier.height(16.dp))
          Text(
            text = "No favorite contacts yet",
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Tap below and choose contacts for quick access",
            fontSize = 13.sp,
            color = textMuted,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(18.dp))
          Button(
            onClick = onAddFavorites,
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(containerColor = callPrimary)
          ) {
            Text("Add contacts", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        item(key = "favorites_card") {
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              contacts.forEachIndexed { index, contact ->
                ContactRowItem(
                  contact = contact,
                  isExpanded = expandedContactId == contact.id,
                  callPrimary = callPrimary,
                  isM3E = isM3E,
                  onRowClick = { onContactExpand(contact.id) },
                  onCallClick = { onContactClick(contact.number, contact.name, contact.photoUri) },
                  onSmsClick = { SmsHelper.openSmsConversation(context, contact.number) },
                  onOpenDetails = { onOpenDetails(contact) }
                )
                if (index < contacts.size - 1) {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(start = 68.dp)
                      .height(0.5.dp)
                      .background(dividerColor)
                  )
                }
              }
            }
          }
        }

        item(key = "favorites_bottom_spacer") {
          Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
        }
      }
    }
  }
}

@Composable
private fun GroupsListView(
  groups: List<LocalContactGroup>,
  cardBg: Color,
  iconCircleBg: Color,
  textMuted: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  onBack: () -> Unit,
  onCreateGroup: () -> Unit,
  onDeleteGroup: (LocalContactGroup) -> Unit,
  onRenameGroup: (LocalContactGroup) -> Unit,
  onSelectGroup: (LocalContactGroup) -> Unit
) {
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      Spacer(modifier = Modifier.width(6.dp))

      Text(
        text = "Contact groups",
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f)
      )

      IconButton(
        onClick = onCreateGroup,
        modifier = Modifier.testTag("groups_create_button")
      ) {
        Icon(
          imageVector = Icons.Rounded.Add,
          contentDescription = "Create group",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }
    }

    if (groups.isEmpty()) {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 20.dp)
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(28.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Icon(
            imageVector = Icons.Rounded.Group,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(52.dp)
          )
          Spacer(modifier = Modifier.height(14.dp))
          Text(
            text = "No groups yet",
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Create a group, such as “Family” or “Work”, and add contacts to it",
            fontSize = 13.sp,
            color = textMuted,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(18.dp))
          Button(onClick = onCreateGroup, shape = RoundedCornerShape(20.dp)) {
            Text("Create group", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        items(groups, key = { it.id }) { group ->
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier.fillMaxWidth()
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onSelectGroup(group) }
                .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Box(
                modifier = Modifier
                  .size(44.dp)
                  .clip(if (isM3E) RoundedCornerShape(14.dp) else CircleShape)
                  .background(iconCircleBg),
                contentAlignment = Alignment.Center
              ) {
                Icon(
                  imageVector = Icons.Rounded.Group,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(22.dp)
                )
              }

              Spacer(modifier = Modifier.width(14.dp))

              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = group.title,
                  fontSize = 17.sp,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                  text = "${group.memberCount} contacts",
                  fontSize = 13.sp,
                  color = textMuted
                )
              }

              IconButton(
                onClick = { onRenameGroup(group) },
                modifier = Modifier.testTag("group_rename_${group.id}")
              ) {
                Icon(
                  imageVector = Icons.Rounded.Edit,
                  contentDescription = "Rename group",
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(20.dp)
                )
              }

              IconButton(
                onClick = { onDeleteGroup(group) },
                modifier = Modifier.testTag("group_delete_${group.id}")
              ) {
                Icon(
                  imageVector = Icons.Rounded.Delete,
                  contentDescription = "Delete group",
                  tint = MaterialTheme.colorScheme.error,
                  modifier = Modifier.size(20.dp)
                )
              }
            }
          }
        }

        item(key = "groups_bottom_spacer") {
          Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
        }
      }
    }
  }
}

@Composable
private fun GroupDetailView(
  group: LocalContactGroup?,
  members: List<ContactItem>,
  cardBg: Color,
  dividerColor: Color,
  textMuted: Color,
  callPrimary: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  expandedContactId: Long?,
  onBack: () -> Unit,
  onAddMembers: () -> Unit,
  onRename: () -> Unit,
  onDeleteGroup: () -> Unit,
  onRemoveMember: (ContactItem) -> Unit,
  onContactClick: (number: String, name: String?, photoUri: String?) -> Unit,
  onContactExpand: (Long) -> Unit,
  onOpenDetails: (ContactItem) -> Unit
) {
  val context = LocalContext.current
  val groupTitle = group?.title ?: "Group"

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      Spacer(modifier = Modifier.width(6.dp))

      Text(
        text = groupTitle,
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f)
      )

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
          .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "${members.size}",
          color = MaterialTheme.colorScheme.primary,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold
        )
      }

      IconButton(onClick = onAddMembers, modifier = Modifier.testTag("group_add_members")) {
        Icon(
          imageVector = Icons.Rounded.PersonAdd,
          contentDescription = "Add contacts",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      IconButton(onClick = onRename, modifier = Modifier.testTag("group_detail_rename")) {
        Icon(
          imageVector = Icons.Rounded.Edit,
          contentDescription = "Rename group",
          tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }

      IconButton(onClick = onDeleteGroup, modifier = Modifier.testTag("group_detail_delete")) {
        Icon(
          imageVector = Icons.Rounded.Delete,
          contentDescription = "Delete group",
          tint = MaterialTheme.colorScheme.error
        )
      }
    }

    if (members.isEmpty()) {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 20.dp)
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(28.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Icon(
            imageVector = Icons.Rounded.Contacts,
            contentDescription = null,
            tint = textMuted,
            modifier = Modifier.size(52.dp)
          )
          Spacer(modifier = Modifier.height(14.dp))
          Text(
            text = "There are no contacts in “$groupTitle”",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(16.dp))
          Button(onClick = onAddMembers, shape = RoundedCornerShape(20.dp)) {
            Text("Add contacts", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        item(key = "group_members_card") {
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              members.forEachIndexed { index, contact ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Box(modifier = Modifier.weight(1f)) {
                    ContactRowItem(
                      contact = contact,
                      isExpanded = expandedContactId == contact.id,
                      callPrimary = callPrimary,
                      isM3E = isM3E,
                      onRowClick = { onContactExpand(contact.id) },
                      onCallClick = { onContactClick(contact.number, contact.name, contact.photoUri) },
                      onSmsClick = { SmsHelper.openSmsConversation(context, contact.number) },
                      onOpenDetails = { onOpenDetails(contact) }
                    )
                  }
                  IconButton(onClick = { onRemoveMember(contact) }) {
                    Icon(
                      imageVector = Icons.Rounded.Close,
                      contentDescription = "Remove from group",
                      tint = textMuted,
                      modifier = Modifier.size(18.dp)
                    )
                  }
                }
                if (index < members.size - 1) {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(start = 68.dp, end = 16.dp)
                      .height(0.5.dp)
                      .background(dividerColor)
                  )
                }
              }
            }
          }
        }

        item(key = "group_bottom_spacer") {
          Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
        }
      }
    }
  }
}

@Composable
private fun GroupMembersPickerView(
  group: LocalContactGroup?,
  contacts: List<ContactItem>,
  cardBg: Color,
  dividerColor: Color,
  textMuted: Color,
  callPrimary: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  onBack: () -> Unit,
  onAddMembers: (Set<Long>) -> Unit,
  onRemoveMembers: (Set<Long>) -> Unit
) {
  var query by remember { mutableStateOf("") }
  var selection by remember(group?.id) { mutableStateOf<Set<Long>>(emptySet()) }

  val memberIds = group?.memberIds?.toSet() ?: emptySet()

  val filtered = remember(contacts, query) {
    val base = if (query.isBlank()) {
      contacts
    } else {
      contacts.filter {
        it.name.contains(query, ignoreCase = true) || it.number.contains(query)
      }
    }
    base.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
  }

  val toAdd = selection.filter { !memberIds.contains(it) }.toSet()
  val toRemove = selection.filter { memberIds.contains(it) }.toSet()

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 0.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack, modifier = Modifier.testTag("group_members_back")) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      Spacer(modifier = Modifier.width(6.dp))

      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = group?.title ?: "Group",
          color = MaterialTheme.colorScheme.onBackground,
          fontSize = 18.sp,
          fontWeight = FontWeight.Bold
        )
        Text(
          text = "Select contacts, then tap “Add” or “Remove”",
          color = textMuted,
          fontSize = 12.sp
        )
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
          .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "${memberIds.size}",
          color = MaterialTheme.colorScheme.primary,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold
        )
      }
    }

    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      placeholder = { Text("Search contacts", color = textMuted, fontSize = 14.sp) },
      leadingIcon = {
        Icon(imageVector = Icons.Rounded.Search, contentDescription = null, tint = textMuted)
      },
      trailingIcon = {
        if (query.isNotEmpty()) {
          IconButton(onClick = { query = "" }) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = null,
              tint = textMuted,
              modifier = Modifier.size(18.dp)
            )
          }
        }
      },
      singleLine = true,
      shape = RoundedCornerShape(16.dp),
      colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = cardBg,
        unfocusedContainerColor = cardBg,
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = Color.Transparent
      ),
      modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 12.dp)
        .testTag("group_members_search")
    )

    if (filtered.isEmpty()) {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier.fillMaxWidth()
      ) {
        Text(
          text = "No contacts found",
          fontSize = 14.sp,
          color = textMuted,
          textAlign = TextAlign.Center,
          modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp)
        )
      }
    } else {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
      ) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
          items(filtered, key = { it.id }) { contact ->
            val isMember = memberIds.contains(contact.id)
            val isSelected = selection.contains(contact.id)

            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  selection = if (isSelected) selection - contact.id else selection + contact.id
                }
                .padding(horizontal = 16.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              ContactAvatar(
                name = contact.name,
                photoUri = contact.photoUri,
                number = contact.number,
                size = 40.dp,
                shape = if (isM3E) RoundedCornerShape(12.dp) else CircleShape
              )

              Spacer(modifier = Modifier.width(14.dp))

              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = contact.name,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium,
                  color = MaterialTheme.colorScheme.onBackground
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                  if (contact.number.isNotBlank()) {
                    Text(
                      text = contact.number,
                      fontSize = 12.sp,
                      color = textMuted
                    )
                  }
                  if (isMember) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(callPrimary.copy(alpha = 0.16f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                      Text(
                        text = "in group",
                        fontSize = 10.sp,
                        color = callPrimary,
                        fontWeight = FontWeight.SemiBold
                      )
                    }
                  }
                }
              }

              Icon(
                imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) callPrimary else textMuted,
                modifier = Modifier.size(24.dp)
              )
            }
          }
        }
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 10.dp, bottom = bottomContentPadding + 8.dp),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      Button(
        onClick = {
          onAddMembers(toAdd)
          selection = selection - toAdd
        },
        enabled = toAdd.isNotEmpty(),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
          .weight(1f)
          .testTag("group_members_add")
      ) {
        Icon(
          imageVector = Icons.Rounded.PersonAdd,
          contentDescription = null,
          modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text("Add" + if (toAdd.isNotEmpty()) " (${toAdd.size})" else "")
      }

      Button(
        onClick = {
          onRemoveMembers(toRemove)
          selection = selection - toRemove
        },
        enabled = toRemove.isNotEmpty(),
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.errorContainer,
          contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = Modifier
          .weight(1f)
          .testTag("group_members_remove")
      ) {
        Icon(
          imageVector = Icons.Rounded.Delete,
          contentDescription = null,
          modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text("Remove" + if (toRemove.isNotEmpty()) " (${toRemove.size})" else "")
      }
    }
  }
}

@Composable
private fun TrashView(
  entries: List<TrashedContact>,
  cardBg: Color,
  dividerColor: Color,
  textMuted: Color,
  callPrimary: Color,
  cardShape: RoundedCornerShape,
  isM3E: Boolean,
  bottomContentPadding: Dp,
  onBack: () -> Unit,
  onRestore: (TrashedContact) -> Unit,
  onDeleteForever: (TrashedContact) -> Unit,
  onClear: () -> Unit
) {
  var showClearDialog by remember { mutableStateOf(false) }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 18.dp)
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(44.dp),
      verticalAlignment = Alignment.CenterVertically
    ) {
      IconButton(onClick = onBack) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = MaterialTheme.colorScheme.onBackground
        )
      }

      Spacer(modifier = Modifier.width(6.dp))

      Text(
        text = "Trash",
        color = MaterialTheme.colorScheme.onBackground,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f)
      )

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(12.dp))
          .background(MaterialTheme.colorScheme.error.copy(alpha = 0.16f))
          .padding(horizontal = 10.dp, vertical = 4.dp)
      ) {
        Text(
          text = "${entries.size}",
          color = MaterialTheme.colorScheme.error,
          fontSize = 13.sp,
          fontWeight = FontWeight.Bold
        )
      }

      if (entries.isNotEmpty()) {
        IconButton(
          onClick = { showClearDialog = true },
          modifier = Modifier.testTag("trash_clear")
        ) {
          Icon(
            imageVector = Icons.Rounded.Delete,
            contentDescription = "Empty trash",
            tint = MaterialTheme.colorScheme.error
          )
        }
      }
    }

    if (entries.isEmpty()) {
      Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        modifier = Modifier
          .fillMaxWidth()
          .padding(top = 20.dp)
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(28.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Icon(
            imageVector = Icons.Rounded.Delete,
            contentDescription = null,
            tint = textMuted,
            modifier = Modifier.size(52.dp)
          )
          Spacer(modifier = Modifier.height(14.dp))
          Text(
            text = "Trash is empty",
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "Deleted contacts stay here until you restore them",
            fontSize = 13.sp,
            color = textMuted,
            textAlign = TextAlign.Center
          )
        }
      }
    } else {

      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        item(key = "trash_card") {
          Card(
            shape = cardShape,
            colors = CardDefaults.cardColors(containerColor = cardBg),
            modifier = Modifier.fillMaxWidth()
          ) {
            Column(modifier = Modifier.fillMaxWidth()) {
              entries.forEachIndexed { index, entry ->
                Row(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  TrashAvatar(entry = entry, isM3E = isM3E)

                  Spacer(modifier = Modifier.width(14.dp))

                  Column(modifier = Modifier.weight(1f)) {
                    Text(
                      text = entry.name,
                      fontSize = 16.sp,
                      fontWeight = FontWeight.Medium,
                      color = MaterialTheme.colorScheme.onBackground
                    )
                    if (entry.numbers.isNotEmpty()) {
                      Text(
                        text = entry.numbers.joinToString(", "),
                        fontSize = 12.sp,
                        color = textMuted
                      )
                    }
                  }

                  IconButton(
                    onClick = { onRestore(entry) },
                    modifier = Modifier.testTag("trash_restore_${entry.id}")
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Restore,
                      contentDescription = "Restore",
                      tint = callPrimary,
                      modifier = Modifier.size(22.dp)
                    )
                  }

                  IconButton(
                    onClick = { onDeleteForever(entry) },
                    modifier = Modifier.testTag("trash_delete_${entry.id}")
                  ) {
                    Icon(
                      imageVector = Icons.Rounded.Delete,
                      contentDescription = "Delete permanently",
                      tint = MaterialTheme.colorScheme.error,
                      modifier = Modifier.size(20.dp)
                    )
                  }
                }
                if (index < entries.size - 1) {
                  Box(
                    modifier = Modifier
                      .fillMaxWidth()
                      .padding(start = 70.dp, end = 16.dp)
                      .height(0.5.dp)
                      .background(dividerColor)
                  )
                }
              }
            }
          }
        }

        item(key = "trash_bottom_spacer") {
          Spacer(modifier = Modifier.height(bottomContentPadding + 20.dp))
        }
      }
    }
  }

  if (showClearDialog) {
    ConfirmActionDialog(
      title = "Empty trash?",
      message = "All deleted contacts will be permanently erased.",
      confirmLabel = "Empty trash",
      onConfirm = { onClear() },
      onDismiss = { showClearDialog = false }
    )
  }
}

@Composable
private fun TrashAvatar(entry: TrashedContact, isM3E: Boolean) {
  val bitmap = remember(entry.id, entry.photoBase64) {
    val bytes = ContactTrashStore.decodePhoto(entry) ?: return@remember null
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
  }
  val shape = if (isM3E) RoundedCornerShape(12.dp) else CircleShape

  if (bitmap != null) {
    androidx.compose.foundation.Image(
      bitmap = bitmap.asImageBitmap(),
      contentDescription = entry.name,
      contentScale = androidx.compose.ui.layout.ContentScale.Crop,
      modifier = Modifier
        .size(40.dp)
        .clip(shape)
    )
  } else {
    Box(
      modifier = Modifier
        .size(40.dp)
        .clip(shape)
        .background(avatarColorFor(entry.name)),
      contentAlignment = Alignment.Center
    ) {
      Text(
        text = contactInitials(entry.name),
        color = Color.White,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

@Composable
private fun ContactRowItem(
  contact: ContactItem,
  isExpanded: Boolean,
  selectionMode: Boolean = false,
  isSelected: Boolean = false,
  onToggleSelection: (Long) -> Unit = {},
  callPrimary: Color,
  isM3E: Boolean,
  onRowClick: () -> Unit,
  onCallClick: () -> Unit,
  onSmsClick: () -> Unit,
  onOpenDetails: () -> Unit,
  modifier: Modifier = Modifier
) {
  val isDark = isSystemInDarkTheme()
  val buttonBg = if (isM3E) {
    MaterialTheme.colorScheme.surfaceContainerHighest
  } else if (isDark) {
    Color(0xFF2A2A30)
  } else {
    Color(0xFFE5E5EA)
  }
  val expandedBg = if (isM3E) {
    MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
  } else if (isDark) {
    Color(0xFF1E1E24)
  } else {
    Color(0xFFF5F5FA)
  }

  val rowBackground by animateColorAsState(
    targetValue = if (isExpanded) expandedBg else Color.Transparent,
    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    label = "contact_row_bg"
  )

  val verticalPadding by animateDpAsState(
    targetValue = if (isExpanded) 16.dp else 12.dp,
    animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
    label = "contact_row_padding"
  )

  Column(
    modifier = modifier
      .fillMaxWidth()
      .background(rowBackground)
      .clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = androidx.compose.material3.ripple(
          color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.1f)
        ),
        onClick = { if (selectionMode) onToggleSelection(contact.id) else onRowClick() }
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
      label = "contact_row_expand"
    ) { expanded ->
      if (!expanded) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          if (selectionMode) {
            Checkbox(checked = isSelected, onCheckedChange = { onToggleSelection(contact.id) }, modifier = Modifier.testTag("contact_select_${contact.id}"))
            Spacer(modifier = Modifier.width(8.dp))
          }
          ContactAvatar(
            name = contact.name,
            photoUri = contact.photoUri,
                number = contact.number,
            size = 40.dp,
            shape = if (isM3E) RoundedCornerShape(12.dp) else CircleShape
          )

          Spacer(modifier = Modifier.width(14.dp))

          Text(
            text = contact.name,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
          )

          if (contact.isFavorite) {
            Icon(
              imageVector = Icons.Rounded.Star,
              contentDescription = null,
              tint = Color(0xFFFFB800),
              modifier = Modifier.size(16.dp)
            )
          }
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
                text = contact.name,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = "${stringResource(R.string.opui_mobile)} • ${contact.number}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
              )
            }

            ContactAvatar(
              name = contact.name,
              photoUri = contact.photoUri,
                number = contact.number,
              size = 44.dp,
              shape = if (isM3E) RoundedCornerShape(14.dp) else CircleShape
            )
          }

          Spacer(modifier = Modifier.height(18.dp))

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
          ) {
            RowActionButton(
              icon = Icons.Rounded.Phone,
              description = stringResource(R.string.opui_call),
              tint = callPrimary,
              background = buttonBg,
              onClick = onCallClick
            )
            RowActionButton(
              icon = Icons.Rounded.ChatBubble,
              description = stringResource(R.string.opui_message),
              tint = Color(0xFF2A7FF6),
              background = buttonBg,
              onClick = onSmsClick
            )
            RowActionButton(
              icon = Icons.Rounded.FormatListBulleted,
              description = stringResource(R.string.opui_info),
              tint = MaterialTheme.colorScheme.onBackground,
              background = buttonBg,
              onClick = onOpenDetails
            )
          }
        }
      }
    }
  }
}

@Composable
private fun RowActionButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  description: String,
  tint: Color,
  background: Color,
  onClick: () -> Unit
) {
  Box(
    modifier = Modifier
      .size(48.dp)
      .clip(CircleShape)
      .background(background)
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center
  ) {
    Icon(
      imageVector = icon,
      contentDescription = description,
      tint = tint,
      modifier = Modifier.size(21.dp)
    )
  }
}

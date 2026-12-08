package com.worklyindia.aivoice.openuiphone.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.worklyindia.aivoice.openuiphone.model.ContactItem

@Composable
fun GroupNameDialog(
  dialogTitle: String = "New group",
  initialTitle: String = "",
  confirmLabel: String = "Create",
  isM3E: Boolean = false,
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit
) {
  var title by remember(dialogTitle, initialTitle) { mutableStateOf(initialTitle) }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(if (isM3E) 28.dp else 24.dp),
      color = MaterialTheme.colorScheme.background,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 4.dp)
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(24.dp)
      ) {
        Text(
          text = dialogTitle,
          fontSize = 20.sp,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
          value = title,
          onValueChange = { title = it },
          label = { Text("Group name") },
          singleLine = true,
          shape = RoundedCornerShape(16.dp),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("group_name_input")
        )
        Spacer(modifier = Modifier.height(20.dp))
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically
        ) {
          TextButton(onClick = onDismiss) { Text("Cancel") }
          Spacer(modifier = Modifier.width(8.dp))
          Button(
            onClick = {
              if (title.isNotBlank()) {
                onConfirm(title.trim())
                onDismiss()
              }
            },
            enabled = title.isNotBlank(),
            shape = RoundedCornerShape(20.dp)
          ) {
            Text(confirmLabel)
          }
        }
      }
    }
  }
}

@Composable
fun ConfirmActionDialog(
  title: String,
  message: String,
  confirmLabel: String = "Delete",
  onConfirm: () -> Unit,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(text = title, fontWeight = FontWeight.Bold) },
    text = { Text(text = message) },
    confirmButton = {
      TextButton(
        onClick = {
          onConfirm()
          onDismiss()
        }
      ) {
        Text(
          text = confirmLabel,
          color = MaterialTheme.colorScheme.error,
          fontWeight = FontWeight.SemiBold
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
    containerColor = MaterialTheme.colorScheme.background,
    titleContentColor = MaterialTheme.colorScheme.onBackground,
    textContentColor = MaterialTheme.colorScheme.onBackground
  )
}

@Composable
fun ContactPickerDialog(
  title: String,
  subtitle: String,
  contacts: List<ContactItem>,
  selectedIds: Set<Long>,
  isM3E: Boolean = false,
  onToggle: (ContactItem) -> Unit,
  onDismiss: () -> Unit
) {
  var query by remember { mutableStateOf("") }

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

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = if (isM3E) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 4.dp)
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp)) {
          Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = subtitle,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
          Spacer(modifier = Modifier.height(12.dp))
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search contacts", fontSize = 14.sp) },
            leadingIcon = {
              Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
              )
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("contact_picker_search")
          )
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
          items(filtered, key = { it.id }) { contact ->
            val selected = selectedIds.contains(contact.id)
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggle(contact) }
                .padding(horizontal = 20.dp, vertical = 9.dp),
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
                  color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                  text = contact.number,
                  fontSize = 12.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
              Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.AddCircleOutline,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
              )
            }
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.End
        ) {
          TextButton(onClick = onDismiss) {
            Text("Done", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

@Composable
fun ContactSinglePickerDialog(
  title: String,
  contacts: List<ContactItem>,
  onSelect: (ContactItem) -> Unit,
  onDismiss: () -> Unit
) {
  var query by remember { mutableStateOf("") }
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

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.background,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 4.dp)
    ) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp)) {
          Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
          )
          Spacer(modifier = Modifier.height(10.dp))
          OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search contacts", fontSize = 14.sp) },
            leadingIcon = {
              Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
              )
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
          )
        }

        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
          items(filtered, key = { it.id }) { contact ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onSelect(contact)
                  onDismiss()
                }
                .padding(horizontal = 20.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              ContactAvatar(
                name = contact.name,
                photoUri = contact.photoUri,
                size = 40.dp,
                shape = CircleShape,
                number = contact.number
              )
              Spacer(modifier = Modifier.width(14.dp))
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = contact.name,
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Medium,
                  color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                  text = contact.number,
                  fontSize = 12.sp,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          }
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
          horizontalArrangement = Arrangement.End
        ) {
          TextButton(onClick = onDismiss) { Text("Cancel") }
        }
      }
    }
  }
}

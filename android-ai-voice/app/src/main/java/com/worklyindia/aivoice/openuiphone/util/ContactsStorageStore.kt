package com.worklyindia.aivoice.openuiphone.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where newly created contacts are stored. */
enum class ContactsStorage(val title: String, val subtitle: String) {
  DEVICE(
    "Телефон (локально)",
    "Контакты хранятся в памяти устройства. Пропадут при сбросе до заводских настроек."
  ),
  SIM(
    "SIM / eSIM",
    "Контакты записываются на SIM-карту и переживают сброс и перепрошивку. Зависит от оператора и устройства."
  )
}

object ContactsStorageStore {
  private const val PREFS = "openui_contacts_storage"
  private const val KEY = "storage"

  private val _storage = MutableStateFlow(ContactsStorage.DEVICE)
  val storage = _storage.asStateFlow()

  fun init(context: Context) {
    _storage.value = try {
      val saved = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY, ContactsStorage.DEVICE.name)
      ContactsStorage.valueOf(saved ?: ContactsStorage.DEVICE.name)
    } catch (_: Exception) {
      ContactsStorage.DEVICE
    }
  }

  fun set(context: Context, value: ContactsStorage) {
    _storage.value = value
    try {
      context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY, value.name)
        .apply()
    } catch (_: Exception) {}
  }
}

/**
 * Best-effort access to the SIM/eSIM phone book (ADN). Writing to the SIM is
 * controlled by Android and the carrier: on some devices only reading is
 * allowed, so every call reports success/failure instead of throwing.
 */
object SimContactsStore {
  private val adnUris = listOf(
    Uri.parse("content://icc/adn"),
    Uri.parse("content://sim/adn")
  )

  fun isAvailable(context: Context): Boolean = adnUris.any { uri ->
    try {
      context.contentResolver.query(uri, arrayOf("name", "number"), null, null, null)?.use { true } ?: false
    } catch (_: Exception) {
      false
    }
  }

  fun add(context: Context, name: String, number: String): Boolean {
    if (number.isBlank()) return false
    for (uri in adnUris) {
      try {
        val values = ContentValues().apply {
          put("tag", name)
          put("name", name)
          put("number", number)
        }
        context.contentResolver.insert(uri, values)?.let { return true }
      } catch (_: Exception) {}
    }
    return false
  }

  fun update(context: Context, oldNumber: String, newNumber: String, name: String): Boolean {
    val values = ContentValues().apply {
      put("tag", name)
      put("name", name)
      put("number", newNumber)
    }
    for (uri in adnUris) {
      try {
        val updated = context.contentResolver.update(
          uri,
          values,
          "number=?",
          arrayOf(oldNumber)
        )
        if (updated > 0) return true
      } catch (_: Exception) {}
    }
    return false
  }

  /** Reads the SIM phone book back to verify that the record really exists. */
  fun contains(context: Context, number: String): Boolean {
    val target = number.filter { it.isDigit() }.takeLast(9)
    if (target.length < 5) return false
    for (uri in adnUris) {
      try {
        context.contentResolver.query(uri, arrayOf("number"), null, null, null)?.use { cursor ->
          while (cursor.moveToNext()) {
            val value = cursor.getString(0) ?: continue
            if (value.filter { it.isDigit() }.takeLast(9) == target) return true
          }
        }
      } catch (_: Exception) {}
    }
    return false
  }

  /**
   * Mirrors the contact into the ContactsProvider "SIM" account used by the
   * stock contacts app. Not verified: the actual UICC write is performed by the
   * system contacts sync adapter and depends on the carrier.
   */
  fun addViaContactsProvider(context: Context, name: String, number: String): Boolean {
    return try {
      val resolver = context.contentResolver
      val rawUri = resolver.insert(
        RawContacts.CONTENT_URI,
        ContentValues().apply {
          put(RawContacts.ACCOUNT_TYPE, "com.android.contacts.sim")
          put(RawContacts.ACCOUNT_NAME, "SIM")
        }
      ) ?: return false
      val rawId = rawUri.lastPathSegment?.toLongOrNull() ?: return false
      resolver.insert(
        Data.CONTENT_URI,
        ContentValues().apply {
          put(Data.RAW_CONTACT_ID, rawId)
          put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
          put(StructuredName.DISPLAY_NAME, name)
        }
      )
      resolver.insert(
        Data.CONTENT_URI,
        ContentValues().apply {
          put(Data.RAW_CONTACT_ID, rawId)
          put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
          put(Phone.NUMBER, number)
          put(Phone.TYPE, Phone.TYPE_MOBILE)
        }
      )
      true
    } catch (_: Exception) {
      false
    }
  }

  fun delete(context: Context, number: String): Boolean {
    for (uri in adnUris) {
      try {
        val deleted = context.contentResolver.delete(uri, "number=?", arrayOf(number))
        if (deleted > 0) return true
      } catch (_: Exception) {}
    }
    return false
  }
}

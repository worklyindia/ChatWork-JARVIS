package com.worklyindia.aivoice.openuiphone.repository

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import com.worklyindia.aivoice.openuiphone.model.ContactItem
import com.worklyindia.aivoice.openuiphone.util.AppContactPhotoStore
import com.worklyindia.aivoice.openuiphone.util.ContactsStorage
import com.worklyindia.aivoice.openuiphone.util.SimContactsStore

data class ContactPhoneEntry(
  val dataId: Long,
  val number: String,
  val label: String,
  val type: Int = Phone.TYPE_MOBILE
)

data class ContactExtraEntry(val label: String, val value: String)

data class ContactDetails(
  val contactId: Long,
  val rawContactId: Long,
  val name: String,
  val givenName: String,
  val familyName: String,
  val photoUri: String?,
  val isFavorite: Boolean,
  val phones: List<ContactPhoneEntry>,
  val email: String,
  val extraDetails: List<ContactExtraEntry> = emptyList()
)

/** Phone number draft used by the contact editor. dataId = -1 means "new number". */
enum class CreateContactResult { SAVED_LOCAL, SAVED_LOCAL_AND_SIM, FAILED }

data class ContactPhoneDraft(
  val dataId: Long = -1L,
  val number: String = "",
  val label: String = "Mobile"
)

/**
 * Thin wrapper around the system ContactsProvider. Everything is stored in the
 * user's own phone book — nothing leaves the device.
 */
object ContactsRepository {

  fun loadDetails(context: Context, contactId: Long): ContactDetails? {
    val resolver = context.contentResolver
    var name = ""
    var starred = false
    var photoUri: String? = null

    try {
      resolver.query(
        Contacts.CONTENT_URI,
        arrayOf(Contacts._ID, Contacts.DISPLAY_NAME, Contacts.STARRED, Contacts.PHOTO_URI),
        "${Contacts._ID}=?",
        arrayOf(contactId.toString()),
        null
      )?.use { c ->
        if (c.moveToFirst()) {
          name = c.getString(1) ?: ""
          starred = c.getInt(2) == 1
          photoUri = c.getString(3)
        }
      }
    } catch (_: Exception) {}

    val rawId = firstRawContactId(context, contactId)

    val phones = mutableListOf<ContactPhoneEntry>()
    var email = ""
    val extraDetails = mutableListOf<ContactExtraEntry>()
    var given = ""
    var family = ""

    try {
      resolver.query(
        Data.CONTENT_URI,
        arrayOf(Data._ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3, Data.DATA4),
        "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE} IN (?,?,?,?,?,?)",
        arrayOf(
          contactId.toString(),
          Phone.CONTENT_ITEM_TYPE,
          Email.CONTENT_ITEM_TYPE,
          StructuredName.CONTENT_ITEM_TYPE,
          Note.CONTENT_ITEM_TYPE,
          StructuredPostal.CONTENT_ITEM_TYPE,
          Organization.CONTENT_ITEM_TYPE
        ),
        null
      )?.use { c ->
        while (c.moveToNext()) {
          val dataId = c.getLong(0)
          val mime = c.getString(1) ?: continue
          val d1 = c.getString(2)
          val d2 = c.getString(3)
          val d3 = c.getString(4)
          when (mime) {
            Phone.CONTENT_ITEM_TYPE -> {
              if (!d1.isNullOrBlank()) {
                val type = d2?.toIntOrNull() ?: Phone.TYPE_MOBILE
                phones.add(ContactPhoneEntry(dataId, d1, phoneTypeLabel(type, d3), type))
              }
            }
            Email.CONTENT_ITEM_TYPE -> {
              if (email.isBlank() && !d1.isNullOrBlank()) email = d1
            }
            StructuredName.CONTENT_ITEM_TYPE -> {
              given = d2 ?: ""
              family = d3 ?: ""
            }
            Note.CONTENT_ITEM_TYPE -> {
              d1?.takeIf { it.isNotBlank() }?.let { extraDetails.add(ContactExtraEntry("Notes", it)) }
            }
            StructuredPostal.CONTENT_ITEM_TYPE -> {
              d1?.takeIf { it.isNotBlank() }?.let { extraDetails.add(ContactExtraEntry("Address", it)) }
            }
            Organization.CONTENT_ITEM_TYPE -> {
              d1?.takeIf { it.isNotBlank() }?.let { extraDetails.add(ContactExtraEntry("Organization", it)) }
              c.getString(5)?.takeIf { it.isNotBlank() }?.let { extraDetails.add(ContactExtraEntry("Job title", it)) }
            }
          }
        }
      }
    } catch (_: Exception) {}

    val displayName = name.ifBlank {
      listOf(given, family).filter { it.isNotBlank() }.joinToString(" ")
    }
    if (displayName.isBlank() && phones.isEmpty()) return null

    return ContactDetails(
      contactId = contactId,
      rawContactId = rawId,
      name = displayName,
      givenName = given.ifBlank { displayName.substringBefore(' ', "").trim() },
      familyName = family.ifBlank { displayName.substringAfter(' ', "").trim() },
      photoUri = photoUri,
      isFavorite = starred,
      phones = phones,
      email = email,
      extraDetails = extraDetails
    )
  }

  private fun phoneTypeLabel(type: Int, custom: String?): String = when (type) {
    Phone.TYPE_MOBILE -> "Mobile"
    Phone.TYPE_HOME -> "Home"
    Phone.TYPE_WORK -> "Work"
    Phone.TYPE_FAX_HOME, Phone.TYPE_FAX_WORK -> "Fax"
    Phone.TYPE_MAIN -> "Main"
    Phone.TYPE_OTHER -> "Other"
    Phone.TYPE_CUSTOM -> custom?.takeIf { it.isNotBlank() } ?: "Other"
    else -> "Mobile"
  }

  fun firstRawContactId(context: Context, contactId: Long): Long {
    try {
      context.contentResolver.query(
        RawContacts.CONTENT_URI,
        arrayOf(RawContacts._ID),
        "${RawContacts.CONTACT_ID}=? AND ${RawContacts.DELETED}=0",
        arrayOf(contactId.toString()),
        null
      )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
    } catch (_: Exception) {}
    return -1L
  }

  fun isFavorite(context: Context, contactId: Long): Boolean = try {
    var starred = false
    context.contentResolver.query(
      Contacts.CONTENT_URI,
      arrayOf(Contacts.STARRED),
      "${Contacts._ID}=?",
      arrayOf(contactId.toString()),
      null
    )?.use { c -> if (c.moveToFirst()) starred = c.getInt(0) == 1 }
    starred
  } catch (_: Exception) {
    false
  }

  fun setFavorite(context: Context, contactId: Long, favorite: Boolean): Boolean = try {
    val values = ContentValues().apply {
      put(RawContacts.STARRED, if (favorite) 1 else 0)
    }
    context.contentResolver.update(
      RawContacts.CONTENT_URI,
      values,
      "${RawContacts.CONTACT_ID}=?",
      arrayOf(contactId.toString())
    ) > 0
  } catch (_: Exception) {
    false
  }

  /** Deletes only the selected phone-number rows, never the whole contact. */
  fun deletePhoneNumbers(context: Context, contactId: Long, dataIds: Set<Long>): Int {
    if (dataIds.isEmpty()) return 0
    return try {
      val placeholders = dataIds.joinToString(",") { "?" }
      val args = arrayOf(contactId.toString(), *dataIds.map { it.toString() }.toTypedArray())
      context.contentResolver.delete(
        Data.CONTENT_URI,
        "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=? AND ${Data._ID} IN ($placeholders)",
        arrayOf(contactId.toString(), Phone.CONTENT_ITEM_TYPE, *dataIds.map { it.toString() }.toTypedArray())
      )
    } catch (_: Exception) {
      0
    }
  }

  fun deleteContact(context: Context, contactId: Long): Boolean = try {
    context.contentResolver.delete(
      RawContacts.CONTENT_URI,
      "${RawContacts.CONTACT_ID}=?",
      arrayOf(contactId.toString())
    ) > 0
  } catch (_: Exception) {
    false
  }

  fun encodeContactPhoto(context: Context, photoUri: Uri): ByteArray? {
    return try {
      val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
      context.contentResolver.openInputStream(photoUri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, bounds)
      }
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

      val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
      var sample = 1
      while (maxSide / sample > 512) sample *= 2

      val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
      val bitmap = context.contentResolver.openInputStream(photoUri)?.use {
        android.graphics.BitmapFactory.decodeStream(it, null, options)
      } ?: return null

      val output = java.io.ByteArrayOutputStream()
      bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, output)
      bitmap.recycle()
      output.toByteArray()
    } catch (_: Exception) {
      null
    }
  }

  fun savePhoto(context: Context, contactId: Long, photoUri: Uri): Boolean {
    return try {
      val bytes = encodeContactPhoto(context, photoUri)
      if (bytes == null || bytes.isEmpty()) {
        false
      } else {
        val rawId = firstRawContactId(context, contactId)
        if (rawId <= 0) {
          false
        } else {
          val resolver = context.contentResolver
          resolver.delete(
            Data.CONTENT_URI,
            "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
            arrayOf(rawId.toString(), Photo.CONTENT_ITEM_TYPE)
          )
          val values = ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Photo.CONTENT_ITEM_TYPE)
            put(Data.IS_SUPER_PRIMARY, 1)
            put(Photo.PHOTO, bytes)
          }
          resolver.insert(Data.CONTENT_URI, values) != null
        }
      }
    } catch (_: Exception) {
      false
    }
  }

  fun removePhoto(context: Context, contactId: Long): Boolean {
    return try {
      val rawId = firstRawContactId(context, contactId)
      if (rawId <= 0) {
        false
      } else {
        context.contentResolver.delete(
          Data.CONTENT_URI,
          "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
          arrayOf(rawId.toString(), Photo.CONTENT_ITEM_TYPE)
        ) > 0
      }
    } catch (_: Exception) {
      false
    }
  }

  fun saveContact(
    context: Context,
    contactId: Long,
    givenName: String,
    familyName: String,
    phones: List<ContactPhoneDraft>,
    email: String
  ): Boolean {
    val resolver = context.contentResolver
    val rawId = firstRawContactId(context, contactId)
    if (rawId <= 0) return false
    val fullName = listOf(givenName.trim(), familyName.trim())
      .filter { it.isNotBlank() }
      .joinToString(" ")

    return try {
      val nameValues = ContentValues().apply {
        put(StructuredName.DISPLAY_NAME, fullName)
        put(StructuredName.GIVEN_NAME, givenName.trim())
        put(StructuredName.FAMILY_NAME, familyName.trim())
      }
      val updated = resolver.update(
        Data.CONTENT_URI,
        nameValues,
        "${Data.RAW_CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
        arrayOf(rawId.toString(), StructuredName.CONTENT_ITEM_TYPE)
      )
      if (updated == 0) {
        val insert = ContentValues().apply {
          put(Data.RAW_CONTACT_ID, rawId)
          put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
          put(StructuredName.DISPLAY_NAME, fullName)
          put(StructuredName.GIVEN_NAME, givenName.trim())
          put(StructuredName.FAMILY_NAME, familyName.trim())
        }
        resolver.insert(Data.CONTENT_URI, insert)
      }

      val existing = currentDataIds(context, contactId, Phone.CONTENT_ITEM_TYPE)
      val kept = phones.mapNotNull { it.dataId.takeIf { id -> id > 0 } }.toSet()
      for (removed in existing - kept) {
        resolver.delete(Data.CONTENT_URI, "${Data._ID}=?", arrayOf(removed.toString()))
      }
      for (draft in phones) {
        val number = draft.number.trim()
        if (number.isEmpty()) continue
        if (draft.dataId > 0) {
          val values = ContentValues().apply {
            put(Phone.NUMBER, number)
            put(Phone.TYPE, Phone.TYPE_MOBILE)
          }
          resolver.update(Data.CONTENT_URI, values, "${Data._ID}=?", arrayOf(draft.dataId.toString()))
        } else {
          val values = ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
            put(Phone.NUMBER, number)
            put(Phone.TYPE, Phone.TYPE_MOBILE)
          }
          resolver.insert(Data.CONTENT_URI, values)
        }
      }

      saveEmail(context, contactId, rawId, email)
      true
    } catch (_: Exception) {
      false
    }
  }

  private fun currentDataIds(context: Context, contactId: Long, mimeType: String): Set<Long> {
    val ids = mutableSetOf<Long>()
    try {
      context.contentResolver.query(
        Data.CONTENT_URI,
        arrayOf(Data._ID),
        "${Data.CONTACT_ID}=? AND ${Data.MIMETYPE}=?",
        arrayOf(contactId.toString(), mimeType),
        null
      )?.use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
    } catch (_: Exception) {}
    return ids
  }

  private fun saveEmail(context: Context, contactId: Long, rawId: Long, email: String) {
    val resolver = context.contentResolver
    val trimmed = email.trim()
    val existingIds = currentDataIds(context, contactId, Email.CONTENT_ITEM_TYPE).toList()
    try {
      when {
        trimmed.isEmpty() -> existingIds.forEach { id ->
          resolver.delete(Data.CONTENT_URI, "${Data._ID}=?", arrayOf(id.toString()))
        }
        existingIds.isNotEmpty() -> {
          val values = ContentValues().apply {
            put(Email.DATA, trimmed)
            put(Email.TYPE, Email.TYPE_MOBILE)
          }
          resolver.update(Data.CONTENT_URI, values, "${Data._ID}=?", arrayOf(existingIds.first().toString()))
          existingIds.drop(1).forEach { id ->
            resolver.delete(Data.CONTENT_URI, "${Data._ID}=?", arrayOf(id.toString()))
          }
        }
        else -> {
          val values = ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
            put(Email.DATA, trimmed)
            put(Email.TYPE, Email.TYPE_MOBILE)
          }
          resolver.insert(Data.CONTENT_URI, values)
        }
      }
    } catch (_: Exception) {}
  }

  fun addPhoneToContact(context: Context, contactId: Long, number: String): Boolean {
    val clean = number.trim()
    if (clean.isEmpty()) return false
    val rawId = firstRawContactId(context, contactId)
    if (rawId <= 0) return false
    return try {
      val values = ContentValues().apply {
        put(Data.RAW_CONTACT_ID, rawId)
        put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
        put(Phone.NUMBER, clean)
        put(Phone.TYPE, Phone.TYPE_MOBILE)
      }
      context.contentResolver.insert(Data.CONTENT_URI, values) != null
    } catch (_: Exception) {
      false
    }
  }

  // ---------------------------------------------------------------------------
  // Lookup helpers
  // ---------------------------------------------------------------------------

  /**
   * Creates a new contact in the phone book or on the SIM card, depending on the
   * user's storage preference. Returns true when the contact was written.
   */
  fun createContact(
    context: Context,
    givenName: String,
    familyName: String,
    phones: List<String>,
    email: String,
    photoBytes: ByteArray? = null,
    storage: ContactsStorage = ContactsStorage.DEVICE
  ): CreateContactResult {
    val cleanPhones = phones.map { it.trim() }.filter { it.isNotEmpty() }
    val fullName = listOf(givenName.trim(), familyName.trim())
      .filter { it.isNotBlank() }
      .joinToString(" ")
    if (fullName.isBlank() && cleanPhones.isEmpty() && email.isBlank()) return CreateContactResult.FAILED

    var savedOnSim = false
    if (storage == ContactsStorage.SIM) {
      val simName = fullName.ifBlank { cleanPhones.firstOrNull().orEmpty() }
      savedOnSim = cleanPhones.any { number ->
        SimContactsStore.add(context, simName, number) && SimContactsStore.contains(context, number)
      }
      // Second (unverified) attempt through the ContactsProvider SIM account
      // used by the AOSP/Google contacts app; it mirrors entries onto the UICC.
      // We never report it as a verified SIM save.
      cleanPhones.forEach { number ->
        SimContactsStore.addViaContactsProvider(context, simName, number)
      }
      // Even when the SIM accepted the record we also create a local contact:
      // SIM records carry no photo and (on many devices) are not visible to
      // ContactsProvider/Telecom, so names would not resolve during calls.
    }

    return try {
      val resolver = context.contentResolver
      val rawValues = ContentValues().apply {
        put(RawContacts.ACCOUNT_TYPE, null as String?)
        put(RawContacts.ACCOUNT_NAME, null as String?)
        put(RawContacts.AGGREGATION_MODE, RawContacts.AGGREGATION_MODE_DEFAULT)
      }
      val rawUri = resolver.insert(RawContacts.CONTENT_URI, rawValues)
        ?: return CreateContactResult.FAILED
      val rawId = rawUri.lastPathSegment?.toLongOrNull()
        ?: return CreateContactResult.FAILED

      // Force ContactsProvider to build the aggregate Contacts row right away,
      // otherwise the new contact stays invisible for PhoneLookup/Telecom.
      try {
        resolver.update(
          android.content.ContentUris.withAppendedId(RawContacts.CONTENT_URI, rawId),
          ContentValues().apply {
            put(RawContacts.AGGREGATION_MODE, RawContacts.AGGREGATION_MODE_DEFAULT)
          },
          null,
          null
        )
      } catch (_: Exception) {}

      val nameValues = ContentValues().apply {
        put(Data.RAW_CONTACT_ID, rawId)
        put(Data.MIMETYPE, StructuredName.CONTENT_ITEM_TYPE)
        put(StructuredName.DISPLAY_NAME, fullName)
        put(StructuredName.GIVEN_NAME, givenName.trim())
        put(StructuredName.FAMILY_NAME, familyName.trim())
      }
      resolver.insert(Data.CONTENT_URI, nameValues)

      cleanPhones.forEach { number ->
        resolver.insert(
          Data.CONTENT_URI,
          ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Phone.CONTENT_ITEM_TYPE)
            put(Phone.NUMBER, number)
            put(Phone.TYPE, Phone.TYPE_MOBILE)
          }
        )
      }

      if (email.isNotBlank()) {
        resolver.insert(
          Data.CONTENT_URI,
          ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Email.CONTENT_ITEM_TYPE)
            put(Email.DATA, email.trim())
            put(Email.TYPE, Email.TYPE_MOBILE)
          }
        )
      }

      if (photoBytes != null && photoBytes.isNotEmpty()) {
        resolver.insert(
          Data.CONTENT_URI,
          ContentValues().apply {
            put(Data.RAW_CONTACT_ID, rawId)
            put(Data.MIMETYPE, Photo.CONTENT_ITEM_TYPE)
            put(Data.IS_SUPER_PRIMARY, 1)
            put(Photo.PHOTO, photoBytes)
          }
        )
      }

      photoBytes?.let { bytes ->
        cleanPhones.firstOrNull()?.let { AppContactPhotoStore.save(context, it, bytes) }
      }
      if (savedOnSim) CreateContactResult.SAVED_LOCAL_AND_SIM else CreateContactResult.SAVED_LOCAL
    } catch (_: Exception) {
      if (savedOnSim) CreateContactResult.SAVED_LOCAL_AND_SIM else CreateContactResult.FAILED
    }
  }

  fun loadContactItem(context: Context, contactId: Long): ContactItem? {
    val details = loadDetails(context, contactId) ?: return null
    return ContactItem(
      id = contactId,
      name = details.name,
      number = details.phones.firstOrNull()?.number ?: "",
      isFavorite = details.isFavorite,
      photoUri = details.photoUri
    )
  }

  /**
   * Finds the phone book contact that owns [number]. Used to open the very same
   * contact card from the call history as from the contacts list.
   */
  fun findContactForNumber(context: Context, number: String): ContactItem? {
    if (number.isBlank()) return null
    val digits = number.filter { it.isDigit() }
    if (digits.isEmpty()) return null

    try {
      val uri = Uri.withAppendedPath(
        ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
        Uri.encode(number)
      )
      context.contentResolver.query(
        uri,
        arrayOf(ContactsContract.PhoneLookup._ID),
        null,
        null,
        null
      )?.use { cursor ->
        if (cursor.moveToFirst()) {
          loadContactItem(context, cursor.getLong(0))?.let { return it }
        }
      }
    } catch (_: Exception) {}

    try {
      context.contentResolver.query(
        Phone.CONTENT_URI,
        arrayOf(Phone.CONTACT_ID, Phone.NUMBER),
        null,
        null,
        null
      )?.use { cursor ->
        while (cursor.moveToNext()) {
          val candidate = cursor.getString(1)?.filter { it.isDigit() }
          if (candidate.isNullOrEmpty()) continue
          val matches = candidate == digits ||
            (candidate.length >= 7 && digits.length >= 7 && candidate.endsWith(digits.takeLast(7)))
          if (matches) {
            loadContactItem(context, cursor.getLong(0))?.let { return it }
          }
        }
      }
    } catch (_: Exception) {}

    return null
  }
}

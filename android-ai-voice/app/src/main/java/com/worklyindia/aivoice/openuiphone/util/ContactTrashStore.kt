package com.worklyindia.aivoice.openuiphone.util

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

data class TrashedContact(
  val id: Long,
  val name: String,
  val numbers: List<String>,
  val email: String,
  val photoBase64: String?,
  val deletedAt: Long
)

/**
 * Soft-delete bin for contacts. Deleted contacts are kept locally (with a small
 * preview photo) so they can be restored without touching any cloud service.
 */
object ContactTrashStore {
  private const val PREFS = "openui_contact_trash"
  private const val KEY = "trash"
  private const val MAX_ITEMS = 200

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun load(context: Context): List<TrashedContact> {
    val raw = try {
      prefs(context).getString(KEY, null)
    } catch (_: Exception) {
      null
    } ?: return emptyList()

    return try {
      val array = JSONArray(raw)
      val result = mutableListOf<TrashedContact>()
      for (index in 0 until array.length()) {
        val obj = array.optJSONObject(index) ?: continue
        val id = obj.optLong("id", -1L)
        val name = obj.optString("name", "")
        if (id <= 0 || name.isBlank()) continue
        val numbersArray = obj.optJSONArray("numbers") ?: JSONArray()
        val numbers = mutableListOf<String>()
        for (numberIndex in 0 until numbersArray.length()) {
          val number = numbersArray.optString(numberIndex, "")
          if (number.isNotBlank()) numbers.add(number)
        }
        result.add(
          TrashedContact(
            id = id,
            name = name,
            numbers = numbers,
            email = obj.optString("email", ""),
            photoBase64 = obj.optString("photo", "").takeIf { it.isNotBlank() },
            deletedAt = obj.optLong("deletedAt", 0L)
          )
        )
      }
      result.sortedByDescending { it.deletedAt }
    } catch (_: Exception) {
      emptyList()
    }
  }

  private fun persist(context: Context, entries: List<TrashedContact>) {
    try {
      val array = JSONArray()
      entries.take(MAX_ITEMS).forEach { entry ->
        val obj = JSONObject()
        obj.put("id", entry.id)
        obj.put("name", entry.name)
        val numbers = JSONArray()
        entry.numbers.forEach { numbers.put(it) }
        obj.put("numbers", numbers)
        obj.put("email", entry.email)
        if (entry.photoBase64 != null) obj.put("photo", entry.photoBase64)
        obj.put("deletedAt", entry.deletedAt)
        array.put(obj)
      }
      prefs(context).edit().putString(KEY, array.toString()).apply()
    } catch (_: Exception) {}
  }

  fun add(
    context: Context,
    name: String,
    numbers: List<String>,
    email: String,
    photoBytes: ByteArray?
  ) {
    val entries = load(context).toMutableList()
    val id = (entries.maxOfOrNull { it.id } ?: 0L) + 1L
    val photo = try {
      photoBytes?.takeIf { it.isNotEmpty() }?.let {
        Base64.encodeToString(it, Base64.NO_WRAP)
      }
    } catch (_: Exception) {
      null
    }
    entries.add(
      TrashedContact(
        id = id,
        name = name.ifBlank { numbers.firstOrNull() ?: "Без имени" },
        numbers = numbers.distinct(),
        email = email,
        photoBase64 = photo,
        deletedAt = System.currentTimeMillis()
      )
    )
    persist(context, entries)
  }

  fun remove(context: Context, entryId: Long) {
    val entries = load(context).toMutableList()
    if (entries.removeAll { it.id == entryId }) persist(context, entries)
  }

  fun clear(context: Context) {
    persist(context, emptyList())
  }

  fun decodePhoto(entry: TrashedContact): ByteArray? {
    val encoded = entry.photoBase64 ?: return null
    return try {
      Base64.decode(encoded, Base64.NO_WRAP)
    } catch (_: Exception) {
      null
    }
  }
}

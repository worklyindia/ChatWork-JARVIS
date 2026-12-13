package com.worklyindia.aivoice.openuiphone.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Photos of contacts that the system provider cannot keep (SIM/eSIM contacts) or
 * that the user picked manually. Stored inside app private storage, so OpenUI
 * Phone still shows them even when the phone book entry has no picture.
 */
object AppContactPhotoStore {
  private const val DIR_NAME = "contact_photos"
  private val _version = MutableStateFlow(0)
  val version = _version.asStateFlow()

  private fun directory(context: Context): File {
    val dir = File(context.applicationContext.filesDir, DIR_NAME)
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  private fun file(context: Context, number: String): File {
    val key = BlockedNumbers.canonical(number).ifBlank {
      number.filter { it.isDigit() }.ifBlank { "unknown" }
    }
    return File(directory(context), "$key.jpg")
  }

  fun save(context: Context, number: String, bytes: ByteArray): Boolean {
    if (number.isBlank() || bytes.isEmpty()) return false
    return try {
      file(context, number).writeBytes(bytes)
      _version.value++
      true
    } catch (_: Exception) {
      false
    }
  }

  fun hasPhoto(context: Context, number: String): Boolean {
    if (number.isBlank()) return false
    return try {
      file(context, number).exists()
    } catch (_: Exception) {
      false
    }
  }

  fun loadBitmap(context: Context, number: String): Bitmap? {
    if (number.isBlank()) return null
    return try {
      val file = file(context, number)
      if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    } catch (_: Exception) {
      null
    }
  }

  fun delete(context: Context, number: String) {
    try {
      if (file(context, number).delete()) _version.value++
    } catch (_: Exception) {}
  }
}

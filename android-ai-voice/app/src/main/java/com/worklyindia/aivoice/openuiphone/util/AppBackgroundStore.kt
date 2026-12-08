package com.worklyindia.aivoice.openuiphone.util

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

enum class AppBackgroundType { NONE, IMAGE, GIF, VIDEO }

/**
 * User-selected picture (or animated GIF) used as the background of the whole
 * app. Everything is copied into app private storage, so it keeps working even
 * if the original photo is removed from the gallery.
 */
object AppBackgroundStore {
  private const val PREFS = "openui_app_background"
  private const val KEY_TYPE = "type"
  private const val FILE_IMAGE = "app_background.jpg"
  private const val FILE_GIF = "app_background.gif"
  private const val FILE_VIDEO = "app_background_video"

  private val _version = MutableStateFlow(0)
  val version = _version.asStateFlow()

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  fun type(context: Context): AppBackgroundType = try {
    val saved = prefs(context).getString(KEY_TYPE, AppBackgroundType.NONE.name)
    AppBackgroundType.valueOf(saved ?: AppBackgroundType.NONE.name)
  } catch (_: Exception) {
    AppBackgroundType.NONE
  }

  fun file(context: Context): File? {
    val type = type(context)
    val name = when (type) {
      AppBackgroundType.IMAGE -> FILE_IMAGE
      AppBackgroundType.GIF -> FILE_GIF
      AppBackgroundType.VIDEO -> FILE_VIDEO
      AppBackgroundType.NONE -> return null
    }
    val file = File(context.applicationContext.filesDir, name)
    return if (file.exists() && file.length() > 0) file else null
  }

  fun saveBitmap(context: Context, bitmap: Bitmap): Boolean {
    return try {
      val file = File(context.applicationContext.filesDir, FILE_IMAGE)
      file.outputStream().use { stream ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)
      }
      prefs(context).edit().putString(KEY_TYPE, AppBackgroundType.IMAGE.name).apply()
      File(context.applicationContext.filesDir, FILE_GIF).delete()
      File(context.applicationContext.filesDir, FILE_VIDEO).delete()
      _version.value++
      true
    } catch (_: Exception) {
      false
    }
  }

  fun saveGif(context: Context, uri: Uri): Boolean {
    return try {
      val file = File(context.applicationContext.filesDir, FILE_GIF)
      context.contentResolver.openInputStream(uri)?.use { input ->
        file.outputStream().use { output -> input.copyTo(output) }
      } ?: return false
      prefs(context).edit().putString(KEY_TYPE, AppBackgroundType.GIF.name).apply()
      File(context.applicationContext.filesDir, FILE_IMAGE).delete()
      File(context.applicationContext.filesDir, FILE_VIDEO).delete()
      _version.value++
      true
    } catch (_: Exception) {
      false
    }
  }

  fun saveVideo(context: Context, uri: Uri): Boolean {
    return try {
      val file = File(context.applicationContext.filesDir, FILE_VIDEO)
      context.contentResolver.openInputStream(uri)?.use { input ->
        file.outputStream().use { output -> input.copyTo(output) }
      } ?: return false
      prefs(context).edit().putString(KEY_TYPE, AppBackgroundType.VIDEO.name).apply()
      File(context.applicationContext.filesDir, FILE_IMAGE).delete()
      File(context.applicationContext.filesDir, FILE_GIF).delete()
      _version.value++
      true
    } catch (_: Exception) {
      false
    }
  }

  /** Detects a GIF/VIDEO by content (not only by MIME, which is often null). */
  fun detectType(context: Context, uri: Uri): AppBackgroundType {
    val mime = try {
      context.contentResolver.getType(uri)
    } catch (_: Exception) {
      null
    }
    if (mime == "image/gif") return AppBackgroundType.GIF
    if (mime != null && mime.startsWith("video/")) return AppBackgroundType.VIDEO

    val header = ByteArray(16)
    val read = try {
      context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: 0
    } catch (_: Exception) {
      0
    }
    if (read >= 6) {
      val signature = String(header, 0, 6, Charsets.US_ASCII)
      if (signature == "GIF87a" || signature == "GIF89a") return AppBackgroundType.GIF
    }
    if (read >= 12) {
      val ftyp = String(header, 4, 4, Charsets.US_ASCII)
      if (ftyp == "ftyp") return AppBackgroundType.VIDEO
    }
    if (read >= 4) {
      val isEbml = header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
        header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
      if (isEbml) return AppBackgroundType.VIDEO
    }
    return AppBackgroundType.IMAGE
  }

  fun clear(context: Context) {
    try {
      File(context.applicationContext.filesDir, FILE_IMAGE).delete()
      File(context.applicationContext.filesDir, FILE_GIF).delete()
      File(context.applicationContext.filesDir, FILE_VIDEO).delete()
      prefs(context).edit().putString(KEY_TYPE, AppBackgroundType.NONE.name).apply()
      _version.value++
    } catch (_: Exception) {}
  }
}

package com.worklyindia.aivoice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream

/** Device-local meeting roster profiles. The Host is permanent; deleting a photo never removes a member. */
object TeamMeetingProfiles {
    data class Member(val id: String, val defaultName: String, val role: String, val voice: String)

    val members = listOf(
        Member("host", "Host", "HOST", "Host voice · Android"),
        Member("manager", "Manager", "Team Manager", "Supertonic V3 · M1"),
        Member("research", "Research", "Research specialist", "Supertonic V3 · M2"),
        Member("script", "Script", "Script specialist", "Supertonic V3 · M3"),
        Member("voice", "Voice", "Voice specialist", "Supertonic V3 · M4"),
        Member("visual", "Visual", "Visual specialist", "Supertonic V3 · M5"),
        Member("editor", "Editor", "Editor specialist", "Supertonic V3 · F1"),
        Member("seo", "SEO", "SEO specialist", "Supertonic V3 · F2"),
        Member("posting_time", "Posting Time", "Posting Time specialist", "Supertonic V3 · F3"),
        Member("publishing", "Publishing", "Publishing specialist", "Supertonic V3 · F4"),
        Member("growth", "DM & Growth", "DM & Growth specialist", "Supertonic V3 · F5")
    )

    private const val PREFS = "chatwork_team_meeting_profiles"
    private fun root(context: Context) = File(context.filesDir, "meeting_profiles").apply { mkdirs() }
    fun displayName(context: Context, id: String, fallback: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("name_$id", fallback)?.trim().orEmpty().ifBlank { fallback }

    fun saveDisplayName(context: Context, id: String, value: String) {
        require(id == "host") { "Only the Host display name is editable here." }
        val clean = value.trim()
        require(clean.isNotBlank() && clean.length <= 32) { "Enter a Host name up to 32 characters." }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("name_host", clean).commit()) {
            "Could not save the Host name."
        }
    }

    fun avatarFile(context: Context, id: String): File = File(root(context), "$id.jpg")
    fun hasAvatar(context: Context, id: String): Boolean = avatarFile(context, id).let { it.isFile && it.length() > 0L }

    fun saveAvatar(context: Context, id: String, bitmap: Bitmap) {
        val target = avatarFile(context, id)
        val temporary = File(target.parentFile, "$id.jpg.tmp")
        FileOutputStream(temporary).use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) { "Could not encode the profile image." }
            output.flush()
        }
        if (target.exists()) check(target.delete()) { "Could not replace the previous profile image." }
        check(temporary.renameTo(target)) { "Could not save the profile image." }
    }

    fun deleteAvatar(context: Context, id: String) {
        val file = avatarFile(context, id)
        if (file.exists()) check(file.delete()) { "Could not delete this profile image." }
    }

    fun voiceFor(id: String): String = members.firstOrNull { it.id == id }?.voice ?: "Host voice · Android"
    fun voiceId(id: String): String? = when (id) {
        "manager" -> "M1"
        "research" -> "M2"
        "script" -> "M3"
        "voice" -> "M4"
        "visual" -> "M5"
        "editor" -> "F1"
        "seo" -> "F2"
        "posting_time" -> "F3"
        "publishing" -> "F4"
        "growth" -> "F5"
        else -> null
    }

    fun decodeScaled(context: Context, uri: android.net.Uri, maxSide: Int = 1400): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Could not open the selected image.")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "The selected file is not a valid image." }
        var sample = 1
        while (bounds.outWidth / sample > maxSide * 2 || bounds.outHeight / sample > maxSide * 2) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IllegalStateException("Could not decode the selected image.")
    }

    fun centerCropSquare(source: Bitmap, side: Int = 640): Bitmap {
        val crop = minOf(source.width, source.height)
        val x = (source.width - crop) / 2
        val y = (source.height - crop) / 2
        val square = Bitmap.createBitmap(source, x, y, crop, crop)
        if (square.width == side && square.height == side) return square
        val scaled = Bitmap.createScaledBitmap(square, side, side, true)
        if (scaled !== square) square.recycle()
        return scaled
    }
}

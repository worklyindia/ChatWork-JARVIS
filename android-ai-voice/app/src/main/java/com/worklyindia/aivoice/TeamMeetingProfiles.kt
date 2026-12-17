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

    private val voiceSlots = mapOf(
        "manager" to 1, "research" to 2, "script" to 3, "voice" to 4, "visual" to 5,
        "editor" to 1, "seo" to 2, "posting_time" to 3, "publishing" to 4, "growth" to 5
    )

    /** Gender preference is local to this device and can be changed independently per AI member. */
    fun gender(context: Context, id: String): String {
        val default = if (id in setOf("manager", "research", "script", "voice", "visual")) "boy" else "girl"
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("gender_$id", default) ?: default
    }

    fun saveGender(context: Context, id: String, value: String) {
        require(id in voiceSlots) { "Only AI meeting members have a selectable generated voice." }
        require(value == "boy" || value == "girl") { "Choose Boy or Girl voice." }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("gender_$id", value).remove("tts_voice_$id").commit()) { "Could not save voice gender." }
    }

    fun voiceFor(context: Context, id: String): String {
        val modelLabel = when (model(context, id)) {
            "indic" -> "Indic Tiny TTS"
            "itantra" -> "iTantra VITS"
            "mithi" -> "Mithi v1 Edge"
            "mobile" -> "Phone TTS"
            else -> "Supertonic V3"
        }
        val voice = selectedVoice(context, id)
        return modelLabel + " · " + voice + " · " + if (gender(context, id) == "boy") "Masculine speaking style" else "Feminine speaking style"
    }

    fun voiceId(context: Context, id: String): String? {
        val slot = voiceSlots[id] ?: return null
        return (if (gender(context, id) == "boy") "M" else "F") + slot
    }

    private fun defaultModel(context: Context): String = runCatching {
        val config = JarvisSettingsStore.read(context)
        if (runCatching { JarvisMediaApiStore.selected(context, JarvisMediaApiStore.Category.TTS) }.getOrNull() != null) return@runCatching "mobile"
        config.ttsModel.takeIf { it in setOf("supertonic", "indic", "itantra", "mithi", "mobile") }
            ?: if (config.ttsEngine == "mobile") "mobile" else "mobile"
    }.getOrDefault("mobile")

    fun model(context: Context, id: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("tts_model_$id", null)?.takeIf { it in setOf("supertonic", "indic", "itantra", "mithi", "mobile") }
            ?: defaultModel(context)

    fun language(context: Context, id: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("tts_language_$id", null)?.takeIf { it in setOf("hi", "en", "gu") }
            ?: runCatching { JarvisSettingsStore.read(context).ttsLanguage }.getOrDefault("hi").takeIf { it in setOf("hi", "en", "gu") } ?: "hi"

    fun selectedVoice(context: Context, id: String): String {
        val selected = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tts_voice_$id", null)
        val male = gender(context, id) == "boy"
        return selected ?: when (model(context, id)) {
            "indic" -> if (male) "male" else "female"
            "itantra" -> "default"
            "mithi" -> if (male) "Satvik" else "Charvi"
            "mobile" -> "system"
            else -> (if (male) "M" else "F") + (voiceSlots[id] ?: 1)
        }
    }

    fun saveSpeechProfile(context: Context, id: String, model: String, language: String, voice: String, gender: String) {
        require(id in voiceSlots) { "Only AI meeting members have a configurable generated voice." }
        require(model in setOf("supertonic", "indic", "itantra", "mithi", "mobile")) { "Choose a supported meeting voice model." }
        require(language in setOf("hi", "en", "gu")) { "Choose Hindi, English or Gujarati." }
        require(voice in listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5",
            "male", "female", "default", "system", "Satvik", "Anirban", "Nakul", "Vasant", "Siddhant",
            "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi")) { "Choose a valid meeting voice." }
        require(gender in setOf("boy", "girl")) { "Choose boy or girl voice." }
        val voiceGender = gender
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("gender_$id", voiceGender)
            .putString("tts_model_$id", model)
            .putString("tts_language_$id", language)
            .putString("tts_voice_$id", voice)
            .commit()) { "Could not save this member's voice settings." }
    }

    /** Default voice mapping retained for call sites that only need the original preset. */
    fun voiceId(id: String): String? = when (id) {
        "manager" -> "M1"; "research" -> "M2"; "script" -> "M3"; "voice" -> "M4"; "visual" -> "M5"
        "editor" -> "F1"; "seo" -> "F2"; "posting_time" -> "F3"; "publishing" -> "F4"; "growth" -> "F5"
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

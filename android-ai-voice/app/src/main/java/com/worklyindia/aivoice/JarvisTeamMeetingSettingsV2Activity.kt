package com.worklyindia.aivoice

import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import android.graphics.drawable.GradientDrawable
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Fresh, defensive Meeting Settings screen. Profile data remains device-local. */
class JarvisTeamMeetingSettingsV2Activity : ComponentActivity() {
    private var dark = false
    private var activeMember = "host"
    private val avatars = linkedMapOf<String, ImageView>()
    private val installedPackCache = mutableMapOf<String, Boolean>()
    private val speechDownloads by lazy { SpeechPackDownloadManager(applicationContext) }
    private val fg get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val muted get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()
    private val bg get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val cardColor get() = if (dark) 0xFF171C24.toInt() else 0xFFFFFFFF.toInt()

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val source = TeamMeetingProfiles.decodeScaled(this, uri, 900)
            val square = TeamMeetingProfiles.centerCropSquare(source, 512)
            TeamMeetingProfiles.saveAvatar(this, activeMember, square)
            if (square !== source) square.recycle()
            source.recycle()
            refreshAvatar(activeMember)
            toast("Profile photo saved.")
        }.onFailure { toast(it.message ?: "Could not save profile photo.") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        runCatching {
            ChatWorkTheme.applyWindow(this)
            window.statusBarColor = bg
            window.navigationBarColor = bg
            render()
        }.onFailure { error ->
            renderFailure(error)
        }
    }

    private fun render() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(16), dp(8)) }
        val back = TextView(this).apply { text = "‹"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(fg); contentDescription = "Back"; setOnClickListener { finish() } }
        header.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(text("Meeting Settings", 19, fg, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        root.addView(android.view.View(this).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(28)) }
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        ChatWorkTheme.applyContentInsets(this)
        TeamMeetingProfiles.members.forEach { member ->
            runCatching { addMemberCard(list, member) }
                .onFailure { error ->
                    val warning = text(member.defaultName + " settings could not be loaded: " + (error.message ?: error.javaClass.simpleName), 13, 0xFFD45B55.toInt(), false)
                    list.addView(warning)
                }
        }
    }

    private fun addMemberCard(list: LinearLayout, member: TeamMeetingProfiles.Member) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(cardColor); setStroke(dp(1), if (dark) 0xFF303B4B.toInt() else 0xFFDCE3EB.toInt()) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val avatar = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dark) 0xFF29384D.toInt() else 0xFFE5EAF1.toInt()) }
            clipToOutline = true
            contentDescription = member.defaultName + " profile photo"
        }
        avatars[member.id] = avatar
        refreshAvatar(member.id)
        top.addView(avatar, LinearLayout.LayoutParams(dp(56), dp(56)))
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
        titleColumn.addView(text(if (member.id == "host") "HOST · PERMANENT" else member.role.uppercase(), 10, muted, true))
        titleColumn.addView(text(TeamMeetingProfiles.displayName(this, member.id, member.defaultName), 16, fg, true))
        val speechSummary = if (member.id != "host") text(
            runCatching { TeamMeetingProfiles.voiceFor(this, member.id) }.getOrDefault("Phone TTS"),
            12, muted, false
        ).also { titleColumn.addView(it) } else null
        top.addView(titleColumn, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(top)

        if (member.id == "host") {
            card.addView(text("HOST NAME", 10, muted, true))
            val name = EditText(this).apply {
                setSingleLine(true); setText(TeamMeetingProfiles.displayName(this@JarvisTeamMeetingSettingsV2Activity, "host", "Host"))
                setTextColor(fg); setHintTextColor(muted); hint = "Host name"
            }
            card.addView(name, LinearLayout.LayoutParams(-1, dp(48)))
            card.addView(actionButton("Save Host Name") {
                runCatching { TeamMeetingProfiles.saveDisplayName(this, "host", name.text.toString()) }
                    .onSuccess { toast("Host name updated.") }.onFailure { name.error = it.message }
            })
        } else {
            addSpeechControls(card, member.id, speechSummary)
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(actionButton("Upload photo") { activeMember = member.id; picker.launch("image/*") },
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) })
        actions.addView(actionButton("Delete photo") {
            runCatching { TeamMeetingProfiles.deleteAvatar(this, member.id); refreshAvatar(member.id) }
                .onSuccess { toast("Photo deleted. Member remains in the meeting.") }
                .onFailure { toast(it.message ?: "Delete failed.") }
        }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) })
        card.addView(actions, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun addSpeechControls(card: LinearLayout, id: String, summary: TextView?) {
        val langs = listOf("Hindi" to "hi", "English" to "en", "Gujarati" to "gu")
        val genders = listOf("Masculine style" to "boy", "Feminine style" to "girl")
        fun installed(pack: SpeechModelCatalog.Pack): Boolean = installedPackCache.getOrPut(pack.id) {
            runCatching { speechDownloads.snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE }
                .getOrDefault(false)
        }
        fun availableModels(languageCode: String): List<Pair<String, String>> = buildList {
            if (installed(SpeechModelCatalog.supertonic3())) add("Supertonic V3" to "supertonic")
            if (installed(SpeechModelCatalog.indicTinyTts(languageCode))) add("Indic Tiny TTS" to "indic")
            if (installed(SpeechModelCatalog.itantraVits(languageCode))) add("iTantra VITS" to "itantra")
            if (installed(SpeechModelCatalog.mithiV1Edge())) add("Mithi v1 Edge" to "mithi")
            add("Phone TTS" to "mobile")
        }
        fun makeSpinner(label: String, values: List<String>, selected: Int): Spinner {
            card.addView(text(label, 10, muted, true))
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsV2Activity, android.R.layout.simple_spinner_dropdown_item, values)
                setSelection(selected.coerceIn(0, (values.size - 1).coerceAtLeast(0)), false)
                card.addView(this, LinearLayout.LayoutParams(-1, dp(44)))
            }
        }
        val language = makeSpinner("LANGUAGE", langs.map { it.first }, langs.indexOfFirst { it.second == TeamMeetingProfiles.language(this, id) }.coerceAtLeast(0))
        var models = availableModels(langs[language.selectedItemPosition.coerceIn(0, langs.lastIndex)].second)
        val savedModel = TeamMeetingProfiles.model(this, id)
        val modelIndex = models.indexOfFirst { it.second == savedModel }.let { if (it >= 0) it else models.lastIndex }
        val model = makeSpinner("TEXT TO VOICE MODEL", models.map { it.first }, modelIndex)
        val gender = makeSpinner("AI SPEAKING STYLE", genders.map { it.first }, genders.indexOfFirst { it.second == TeamMeetingProfiles.gender(this, id) }.coerceAtLeast(0))
        card.addView(text("VOICE SELECT", 10, muted, true))
        val voice = Spinner(this)
        card.addView(voice, LinearLayout.LayoutParams(-1, dp(44)))
        var voiceOptions: List<Pair<String, String>> = emptyList()
        var bindingControls = true
        fun refreshVoiceOptions() {
            val modelId = models.getOrNull(model.selectedItemPosition)?.second ?: "mobile"
            val genderId = genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second
            voiceOptions = when (modelId) {
                "indic" -> listOf(if (genderId == "boy") "Male" to "male" else "Female" to "female")
                "itantra" -> listOf("Default VITS voice" to "default")
                "mithi" -> if (genderId == "boy") listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant").map { it to it } else listOf("Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi").map { it to it }
                "mobile" -> listOf("System voice" to "system")
                else -> (1..5).map { (if (genderId == "boy") "M" else "F") + it }.map { it to it }
            }
            voice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voiceOptions.map { it.first })
            val saved = TeamMeetingProfiles.selectedVoice(this, id)
            val selectedIndex = voiceOptions.indexOfFirst { it.second == saved }.let { if (it >= 0) it else 0 }
            voice.setSelection(selectedIndex, false)
        }
        fun persist(voiceId: String? = null) {
            if (bindingControls || voiceOptions.isEmpty()) return
            runCatching {
                val modelId = models.getOrNull(model.selectedItemPosition)?.second ?: "mobile"
                val languageId = langs[language.selectedItemPosition.coerceIn(0, langs.lastIndex)].second
                val genderId = genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second
                val chosenVoice = voiceId ?: voiceOptions.getOrNull(voice.selectedItemPosition.coerceIn(0, voiceOptions.lastIndex))?.second ?: voiceOptions.first().second
                TeamMeetingProfiles.saveSpeechProfile(this, id, modelId, languageId, chosenVoice, genderId)
                summary?.text = TeamMeetingProfiles.voiceFor(this, id)
            }.onFailure { toast(it.message ?: "Could not save member settings.") }
        }
        refreshVoiceOptions()
        bindingControls = false
        // Normalize legacy/global defaults to the model actually available for this member.
        persist()
        fun observe(spinner: Spinner, changed: (Int) -> Unit) {
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                private var initialCallback = true
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, itemId: Long) {
                    if (initialCallback) initialCallback = false else if (!bindingControls) changed(position)
                }
            }
        }
        observe(model) { refreshVoiceOptions(); persist() }
        observe(language) { position ->
            val languageCode = langs[position.coerceIn(0, langs.lastIndex)].second
            val previousModel = models.getOrNull(model.selectedItemPosition)?.second ?: "mobile"
            bindingControls = true
            models = availableModels(languageCode)
            val nextIndex = models.indexOfFirst { it.second == previousModel }.let { if (it >= 0) it else models.lastIndex }
            model.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, models.map { it.first })
            model.setSelection(nextIndex, false)
            refreshVoiceOptions()
            bindingControls = false
            persist()
        }
        observe(gender) { refreshVoiceOptions(); persist() }
        observe(voice) { position -> persist(voiceOptions.getOrNull(position.coerceIn(0, voiceOptions.lastIndex))?.second) }
    }
    private fun refreshAvatar(id: String) {
        val view = avatars[id] ?: return
        val file = runCatching { TeamMeetingProfiles.avatarFile(this, id) }.getOrNull()
        val bitmap = file?.takeIf { it.isFile && it.length() > 0L }?.let {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(it.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > dp(112) * 2 || bounds.outHeight / sample > dp(112) * 2) sample *= 2
            runCatching { android.graphics.BitmapFactory.decodeFile(it.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 }) }.getOrNull()
        }
        if (bitmap != null) view.setImageBitmap(bitmap) else view.setImageResource(android.R.drawable.sym_def_app_icon)
    }

    private fun renderFailure(error: Throwable) {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(24), dp(24), dp(24), dp(24)); setBackgroundColor(bg) }
        page.addView(text("Meeting Settings could not load", 20, fg, true))
        page.addView(text(error.message ?: error.javaClass.simpleName, 13, muted, false))
        page.addView(actionButton("Back") { finish() })
        setContentView(page)
        ChatWorkTheme.applyContentInsets(this)
    }

    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { action() }
    }
    private fun text(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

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
        list.addView(text("MEETING MEMBERS · 11", 12, muted, true))
        list.addView(text("Host is permanent. Photos and member preferences stay on this device.", 13, muted, false))
        TeamMeetingProfiles.members.forEach { member ->
            runCatching { addMemberCard(list, member) }
                .onFailure { error ->
                    val warning = text(member.defaultName + " settings could not be loaded: " + (error.message ?: "Unknown error"), 13, 0xFFD45B55.toInt(), false)
                    list.addView(warning)
                }
        }
        setContentView(root)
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
        if (member.id != "host") titleColumn.addView(text(runCatching { TeamMeetingProfiles.voiceFor(this, member.id) }.getOrDefault("Phone TTS"), 12, muted, false))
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
            addSpeechControls(card, member.id)
        }

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        actions.addView(actionButton("Upload photo") { activeMember = member.id; picker.launch("image/*") }, LinearLayout.LayoutParams(0, dp(42), 1f))
        actions.addView(actionButton("Delete photo") {
            runCatching { TeamMeetingProfiles.deleteAvatar(this, member.id); refreshAvatar(member.id) }
                .onSuccess { toast("Photo deleted. Member remains in the meeting.") }
                .onFailure { toast(it.message ?: "Delete failed.") }
        }, LinearLayout.LayoutParams(0, dp(42), 1f))
        card.addView(actions, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })
        list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun addSpeechControls(card: LinearLayout, id: String) {
        val models = listOf("Supertonic V3" to "supertonic", "Indic Tiny TTS" to "indic", "iTantra VITS" to "itantra", "Mithi v1 Edge" to "mithi", "Phone TTS" to "mobile")
        val langs = listOf("Hindi" to "hi", "English" to "en", "Gujarati" to "gu")
        val genders = listOf("Masculine style" to "boy", "Feminine style" to "girl")
        fun addSpinner(label: String, values: List<String>, selected: Int, changed: (Int) -> Unit): Spinner {
            card.addView(text(label, 10, muted, true))
            return Spinner(this).also { spinner ->
                spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, values)
                spinner.setSelection(selected.coerceIn(0, values.lastIndex), false)
                card.addView(spinner, LinearLayout.LayoutParams(-1, dp(44)))
                spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                    private var first = true
                    override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                    override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, itemId: Long) {
                        if (first) first = false else changed(position)
                    }
                }
            }
        }
        lateinit var model: Spinner
        lateinit var language: Spinner
        lateinit var gender: Spinner
        model = addSpinner("TEXT TO VOICE MODEL", models.map { it.first }, models.indexOfFirst { it.second == TeamMeetingProfiles.model(this, id) }.coerceAtLeast(0)) { save(id, models, langs, genders, model, language, gender) }
        language = addSpinner("LANGUAGE", langs.map { it.first }, langs.indexOfFirst { it.second == TeamMeetingProfiles.language(this, id) }.coerceAtLeast(0)) { save(id, models, langs, genders, model, language, gender) }
        gender = addSpinner("AI SPEAKING STYLE", genders.map { it.first }, genders.indexOfFirst { it.second == TeamMeetingProfiles.gender(this, id) }.coerceAtLeast(0)) { updateVoice(); save(id, models, langs, genders, model, language, gender) }
        val voiceBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(voiceBox)
        fun updateVoice() {
            voiceBox.removeAllViews()
            val modelId = models[model.selectedItemPosition.coerceIn(0, models.lastIndex)].second
            val genderId = genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second
            val voices = when (modelId) {
                "indic" -> listOf(if (genderId == "boy") "Male" to "male" else "Female" to "female")
                "itantra" -> listOf("Default VITS voice" to "default")
                "mithi" -> if (genderId == "boy") listOf("Satvik","Anirban","Nakul","Vasant","Siddhant").map { it to it } else listOf("Charvi","Ahana","Vaidehi","Malini","Jahnavi").map { it to it }
                "mobile" -> listOf("System voice" to "system")
                else -> (1..5).map { (if (genderId == "boy") "M" else "F") + it }.map { it to it }
            }
            voiceBox.addView(text("VOICE", 10, muted, true))
            val voice = Spinner(this)
            voice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, voices.map { it.first })
            val selected = TeamMeetingProfiles.selectedVoice(this, id)
            voice.setSelection(voices.indexOfFirst { it.second == selected }.coerceAtLeast(0), false)
            voiceBox.addView(voice, LinearLayout.LayoutParams(-1, dp(44)))
            voice.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                private var first = true
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, itemId: Long) {
                    if (first) first = false else save(id, models, langs, genders, model, language, gender, voices[position.coerceIn(0, voices.lastIndex)].second)
                }
            }
        }
        model.onItemSelectedListener = listener { updateVoice(); save(id, models, langs, genders, model, language, gender) }
        gender.onItemSelectedListener = listener { updateVoice(); save(id, models, langs, genders, model, language, gender) }
        language.onItemSelectedListener = listener { save(id, models, langs, genders, model, language, gender) }
        updateVoice()
    }

    private fun listener(action: () -> Unit) = object : android.widget.AdapterView.OnItemSelectedListener {
        private var first = true
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, itemId: Long) {
            if (first) first = false else action()
        }
    }

    private fun save(id: String, models: List<Pair<String,String>>, langs: List<Pair<String,String>>, genders: List<Pair<String,String>>, modelRef: Spinner?, languageRef: Spinner?, genderRef: Spinner?, voice: String? = null) {
        runCatching {
            val model = modelRef?.let { models[it.selectedItemPosition.coerceIn(0, models.lastIndex)].second } ?: TeamMeetingProfiles.model(this, id)
            val language = languageRef?.let { langs[it.selectedItemPosition.coerceIn(0, langs.lastIndex)].second } ?: TeamMeetingProfiles.language(this, id)
            val gender = genderRef?.let { genders[it.selectedItemPosition.coerceIn(0, genders.lastIndex)].second } ?: TeamMeetingProfiles.gender(this, id)
            val chosenVoice = voice ?: TeamMeetingProfiles.selectedVoice(this, id)
            TeamMeetingProfiles.saveSpeechProfile(this, id, model, language, chosenVoice, gender)
        }.onFailure { toast(it.message ?: "Could not save member settings.") }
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

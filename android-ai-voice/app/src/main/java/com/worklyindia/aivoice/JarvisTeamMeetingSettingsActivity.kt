package com.worklyindia.aivoice

import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.FileOutputStream

/** Local Meeting Settings: permanent Host + ten fixed AI members with editable profile photos. */
class JarvisTeamMeetingSettingsActivity : ComponentActivity() {
    private var dark = false
    private var selectedMemberId = "host"
    private val images = linkedMapOf<String, ImageView>()
    private lateinit var nameField: EditText
    private val primary get() = if (dark) 0xFFE8EEF7.toInt() else 0xFF142033.toInt()
    private val muted get() = if (dark) 0xFFB5C1D1.toInt() else 0xFF65748B.toInt()
    private val background get() = if (dark) 0xFF0E1013.toInt() else 0xFFF2F2EF.toInt()
    private val surface get() = if (dark) 0xFF171C24.toInt() else 0xFFFFFFFF.toInt()

    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val bitmap = TeamMeetingProfiles.decodeScaled(this, uri)
            val temp = File(cacheDir, "meeting-profile-" + selectedMemberId + "-upload.jpg")
            FileOutputStream(temp).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out) }
            showCropDialog(selectedMemberId, bitmap)
        }.onFailure { Toast.makeText(this, it.message ?: "Image upload failed.", Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        ChatWorkTheme.applyWindow(this)
        window.statusBarColor = background
        window.navigationBarColor = background
        buildPage()
    }

    private fun buildPage() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(this@JarvisTeamMeetingSettingsActivity.background) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        header.addView(TextView(this).apply {
            text = "‹"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(primary)
            contentDescription = "Back"; setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(TextView(this).apply {
            text = "Meeting Settings"; textSize = 19f; setTextColor(primary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(header)
        page.addView(View(this).apply { setBackgroundColor(if (dark) 0xFF29384D.toInt() else 0x2234475E) }, LinearLayout.LayoutParams(-1, dp(1)))
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(32)) }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        list.addView(label("MEMBERS · 11", 12, muted, true))
        list.addView(label("Host stays in the meeting roster. Profile photos are stored only on this device.", 13, muted, false))
        TeamMeetingProfiles.members.forEach { member ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(surface)
                    setStroke(dp(1), if (dark) 0xFF303B4B.toInt() else 0xFFDCE3EB.toInt())
                }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val avatar = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dark) 0xFF29384D.toInt() else 0xFFE5EAF1.toInt()) }
                clipToOutline = true
                contentDescription = member.defaultName + " profile photo"
            }
            images[member.id] = avatar
            refreshAvatar(member.id)
            top.addView(avatar, LinearLayout.LayoutParams(dp(64), dp(64)))
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            details.addView(label(if (member.id == "host") "HOST · PERMANENT MEMBER" else member.role.uppercase(), 10, muted, true))
            val memberNameLabel = label(TeamMeetingProfiles.displayName(this, member.id, member.defaultName), 16, primary, true)
            details.addView(memberNameLabel)
            val voiceLabel = label(
                if (member.id == "host") member.voice else runCatching { TeamMeetingProfiles.voiceFor(this, member.id) }.getOrDefault("Phone TTS · AI speaking style"),
                12, if (member.id == "host") muted else 0xFF397BFF.toInt(), false
            )
            details.addView(voiceLabel)
            top.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(top)
            if (member.id == "host") {
                card.addView(label("HOST NAME", 10, muted, true))
                nameField = EditText(this).apply {
                    setText(TeamMeetingProfiles.displayName(this@JarvisTeamMeetingSettingsActivity, "host", "Host"))
                    setSingleLine(true)
                    setTextColor(primary)
                    setHintTextColor(muted)
                    hint = "Host name"
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat(); setColor(this@JarvisTeamMeetingSettingsActivity.background)
                        setStroke(dp(1), if (dark) 0xFF39475A.toInt() else 0xFFD6DDE7.toInt())
                    }
                }
                card.addView(nameField, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
                val saveName = button("Save Host Name")
                saveName.setOnClickListener {
                    runCatching { TeamMeetingProfiles.saveDisplayName(this, "host", nameField.text.toString()) }
                        .onSuccess {
                            memberNameLabel.text = TeamMeetingProfiles.displayName(this, "host", "Host")
                            Toast.makeText(this, "Host name updated.", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure { nameField.error = it.message }
                }
                card.addView(saveName, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }
            if (member.id != "host") {
                card.addView(label("AI SPEAKING STYLE", 10, muted, true).apply {
                    setPadding(0, dp(12), 0, dp(4))
                })
                val genderRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val boy = button("♂ Masculine style")
                val girl = button("♀ Feminine style")
                fun refreshGenderButtons() {
                    val selected = TeamMeetingProfiles.gender(this, member.id)
                    boy.alpha = if (selected == "boy") 1f else 0.55f
                    girl.alpha = if (selected == "girl") 1f else 0.55f
                    voiceLabel.text = TeamMeetingProfiles.voiceFor(this, member.id)
                }
                boy.setOnClickListener {
                    runCatching { TeamMeetingProfiles.saveGender(this, member.id, "boy") }
                        .onSuccess { refreshGenderButtons(); Toast.makeText(this, member.defaultName + " will speak in a masculine style.", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(this, it.message ?: "Could not update voice.", Toast.LENGTH_LONG).show() }
                }
                girl.setOnClickListener {
                    runCatching { TeamMeetingProfiles.saveGender(this, member.id, "girl") }
                        .onSuccess { refreshGenderButtons(); Toast.makeText(this, member.defaultName + " will speak in a feminine style.", Toast.LENGTH_SHORT).show() }
                        .onFailure { Toast.makeText(this, it.message ?: "Could not update voice.", Toast.LENGTH_LONG).show() }
                }
                genderRow.addView(boy, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
                genderRow.addView(girl, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(6) })
                card.addView(genderRow)
                refreshGenderButtons()
                addSpeechProfileSelectors(card, member.id, voiceLabel)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val upload = button("Upload")
            val crop = button("Crop")
            val delete = button("Delete")
            upload.setOnClickListener { selectedMemberId = member.id; imagePicker.launch("image/*") }
            crop.setOnClickListener {
                selectedMemberId = member.id
                val file = TeamMeetingProfiles.avatarFile(this, member.id)
                val bitmap = if (file.isFile) android.graphics.BitmapFactory.decodeFile(file.absolutePath) else null
                if (bitmap == null) Toast.makeText(this, "Upload a profile image first.", Toast.LENGTH_SHORT).show()
                else showCropDialog(member.id, bitmap)
            }
            delete.setOnClickListener {
                runCatching { TeamMeetingProfiles.deleteAvatar(this, member.id); refreshAvatar(member.id) }
                    .onSuccess { Toast.makeText(this, "Profile photo deleted. Member remains in the meeting.", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, it.message ?: "Could not delete photo.", Toast.LENGTH_LONG).show() }
            }
            listOf(upload, crop, delete).forEachIndexed { index, control ->
                actions.addView(control, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    if (index > 0) marginStart = dp(6)
                    if (index < 2) marginEnd = dp(6)
                })
            }
            card.addView(actions, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
        setContentView(page)
    }

    private fun addSpeechProfileSelectors(card: LinearLayout, memberId: String, voiceLabel: TextView) {
        card.addView(label("TEXT TO VOICE MODEL", 10, muted, true).apply { setPadding(0, dp(12), 0, dp(4)) })
        val modelOptions = listOf(
            "iTantra VITS" to "itantra",
            "Indic Tiny TTS" to "indic",
            "Supertonic V3 · 10 voices" to "supertonic",
            "Mithi v1 Edge · 10 voices" to "mithi",
            "Phone TTS · system voice" to "mobile"
        )
        card.addView(label("Choose an installed/downloaded model. Model availability is checked when the member speaks.", 11, muted, false))
        val model = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsActivity, android.R.layout.simple_spinner_dropdown_item, modelOptions.map { it.first })
            setSelection(modelOptions.indexOfFirst { it.second == TeamMeetingProfiles.model(this@JarvisTeamMeetingSettingsActivity, memberId) }.coerceAtLeast(0), false)
        }
        card.addView(model, LinearLayout.LayoutParams(-1, dp(46)))
        card.addView(label("LANGUAGE", 10, muted, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        val languages = listOf("Hindi" to "hi", "English" to "en", "Gujarati" to "gu")
        val language = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsActivity, android.R.layout.simple_spinner_dropdown_item, languages.map { it.first })
            setSelection(languages.indexOfFirst { it.second == TeamMeetingProfiles.language(this@JarvisTeamMeetingSettingsActivity, memberId) }.coerceAtLeast(0), false)
        }
        card.addView(language, LinearLayout.LayoutParams(-1, dp(46)))
        card.addView(label("AI SPEAKING STYLE", 10, muted, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        val genders = listOf("Masculine style" to "boy", "Feminine style" to "girl")
        val gender = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsActivity, android.R.layout.simple_spinner_dropdown_item, genders.map { it.first })
            setSelection(genders.indexOfFirst { it.second == TeamMeetingProfiles.gender(this@JarvisTeamMeetingSettingsActivity, memberId) }.coerceAtLeast(0), false)
        }
        card.addView(gender, LinearLayout.LayoutParams(-1, dp(46)))
        card.addView(label("VOICE SELECT", 10, muted, true).apply { setPadding(0, dp(8), 0, dp(4)) })
        fun voiceOptionsFor(modelId: String, genderId: String): List<Pair<String, String>> = when (modelId) {
            "indic" -> listOf(if (genderId == "boy") "Male" to "male" else "Female" to "female")
            "itantra" -> listOf("Default VITS voice" to "default")
            "mithi" -> if (genderId == "boy") listOf("Satvik" to "Satvik", "Anirban" to "Anirban", "Nakul" to "Nakul", "Vasant" to "Vasant", "Siddhant" to "Siddhant")
                else listOf("Charvi" to "Charvi", "Ahana" to "Ahana", "Vaidehi" to "Vaidehi", "Malini" to "Malini", "Jahnavi" to "Jahnavi")
            "mobile" -> listOf("System voice · follows gender" to "system")
            else -> if (genderId == "boy") listOf("M1" to "M1", "M2" to "M2", "M3" to "M3", "M4" to "M4", "M5" to "M5")
                else listOf("F1" to "F1", "F2" to "F2", "F3" to "F3", "F4" to "F4", "F5" to "F5")
        }
        var currentVoiceOptions = voiceOptionsFor(modelOptions[model.selectedItemPosition.coerceIn(0, modelOptions.lastIndex)].second,
            genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second)
        val voice = Spinner(this).apply {
            adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsActivity, android.R.layout.simple_spinner_dropdown_item, currentVoiceOptions.map { it.first })
            val selected = TeamMeetingProfiles.selectedVoice(this@JarvisTeamMeetingSettingsActivity, memberId)
            setSelection(currentVoiceOptions.indexOfFirst { it.second == selected }.let { if (it >= 0) it else 0 }, false)
        }
        card.addView(voice, LinearLayout.LayoutParams(-1, dp(46)))
        if (modelOptions[model.selectedItemPosition.coerceIn(0, modelOptions.lastIndex)].second == "itantra") {
            card.addView(label("The selected iTantra speaker determines the generated voice sound. AI speaking style still controls how the AI refers to itself.", 11, muted, false))
        }
        fun refreshVoiceOptions() {
            val modelId = modelOptions[model.selectedItemPosition.coerceIn(0, modelOptions.lastIndex)].second
            val genderId = genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second
            currentVoiceOptions = voiceOptionsFor(modelId, genderId)
            voice.adapter = ArrayAdapter(this@JarvisTeamMeetingSettingsActivity, android.R.layout.simple_spinner_dropdown_item, currentVoiceOptions.map { it.first })
            voice.setSelection(0, false)
        }
        fun persist() {
            val modelId = modelOptions[model.selectedItemPosition.coerceIn(0, modelOptions.lastIndex)].second
            val languageCode = languages[language.selectedItemPosition.coerceIn(0, languages.lastIndex)].second
            val genderId = genders[gender.selectedItemPosition.coerceIn(0, genders.lastIndex)].second
            val voiceId = currentVoiceOptions[voice.selectedItemPosition.coerceIn(0, currentVoiceOptions.lastIndex)].second
            runCatching { TeamMeetingProfiles.saveSpeechProfile(this, memberId, modelId, languageCode, voiceId, genderId) }
                .onSuccess { voiceLabel.text = TeamMeetingProfiles.voiceFor(this, memberId) + " · " + modelOptions.first { it.second == modelId }.first + " · " + languageCode.uppercase() }
                .onFailure { Toast.makeText(this, it.message ?: "Could not save member voice settings.", Toast.LENGTH_LONG).show() }
        }
        model.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            private var initial = true
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!initial) { refreshVoiceOptions(); persist() }
                initial = false
            }
        }
        gender.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            private var initial = true
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!initial) { refreshVoiceOptions(); persist() }
                initial = false
            }
        }
        listOf(language, voice).forEach { spinner ->
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                private var initial = true
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (initial) { initial = false; return }
                    persist()
                }
            }
        }
    }

    private fun showCropDialog(memberId: String, source: Bitmap) {
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(source)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF29384D.toInt()) }
            clipToOutline = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(8))
            addView(preview, LinearLayout.LayoutParams(dp(220), dp(220)))
            addView(label("Square center crop · preview", 12, muted, false))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Crop " + TeamMeetingProfiles.displayName(this, memberId, memberId) + " photo")
            .setView(content)
            .setNegativeButton("Cancel") { _, _ -> if (!source.isRecycled) source.recycle() }
            .setPositiveButton("Crop & Save") { _, _ ->
                runCatching {
                    val cropped = TeamMeetingProfiles.centerCropSquare(source)
                    TeamMeetingProfiles.saveAvatar(this, memberId, cropped)
                    cropped.recycle()
                    refreshAvatar(memberId)
                    Toast.makeText(this, "Profile photo saved.", Toast.LENGTH_SHORT).show()
                }.onFailure { Toast.makeText(this, it.message ?: "Crop failed.", Toast.LENGTH_LONG).show() }
                if (!source.isRecycled) source.recycle()
            }
            .setOnCancelListener { if (!source.isRecycled) source.recycle() }
            .show()
    }

    private fun refreshAvatar(id: String) {
        val view = images[id] ?: return
        val file = TeamMeetingProfiles.avatarFile(this, id)
        if (file.isFile) {
            // Decode only a thumbnail; camera-sized profile photos must not exhaust heap on page open.
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > dp(160) * 2 || bounds.outHeight / sample > dp(160) * 2) sample *= 2
            val options = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath, options) }.getOrNull()
            if (bitmap != null) view.setImageBitmap(bitmap) else view.setImageResource(android.R.drawable.sym_def_app_icon)
        } else view.setImageResource(android.R.drawable.sym_def_app_icon)
    }

    private fun button(value: String) = JarvisUiStyle.styleButton(this, Button(this).apply {
        text = value; isAllCaps = false; minHeight = dp(42)
    })

    private fun label(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}

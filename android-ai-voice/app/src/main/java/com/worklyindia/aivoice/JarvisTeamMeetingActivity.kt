package com.worklyindia.aivoice

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Google-Meet-inspired in-app AI audio room.
 *
 * This screen is the native meeting UI shell. Participant mic states are deliberately
 * labelled as room states until provider streaming/STT/TTS is connected; it does not
 * pretend that remote AI microphones are transmitting audio.
 */
class JarvisTeamMeetingActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var participants: LinearLayout
    private lateinit var hostMicButton: Button
    private var joined = false
    private var hostMuted = false

    private data class Participant(val name: String, val role: String, val emoji: String, val provider: String)
    private val team = listOf(
        Participant("JARVIS", "Meeting host", "🤖", "Moderator"),
        Participant("Research", "Facts & sources", "🔎", "Gemini"),
        Participant("Script", "Ideas & writing", "✍️", "Groq"),
        Participant("Voice", "Voice direction", "🎙️", "Cloud model"),
        Participant("Visual", "Visual concepts", "🎨", "Cloud model"),
        Participant("Editor", "Editing strategy", "✂️", "Cloud model"),
        Participant("DM & Growth", "Publishing strategy", "💬", "Cloud model")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(17, 24, 39)
        window.navigationBarColor = Color.rgb(17, 24, 39)
        buildRoom()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun label(value: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun buildRoom() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(17, 24, 39))
            setPadding(dp(18), dp(14), dp(18), dp(16))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("‹", 34f), LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.WRAP_CONTENT))
        top.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Team Meeting", 22f, Color.WHITE, true))
            addView(label("JARVIS AI Meet · Private room", 12f, Color.LTGRAY))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(label("⋮", 28f))
        top.getChildAt(0).setOnClickListener { finish() }
        root.addView(top)

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(Color.rgb(31, 41, 55))
        }
        banner.addView(label("AI TEAM CONFERENCE", 11f, Color.rgb(147, 197, 253), true))
        banner.addView(label("One room. Independent teammates.", 19f, Color.WHITE, true))
        banner.addView(label("Each specialist gets a speaking turn. Other participants listen; the room prevents overlapping playback.", 13f, Color.LTGRAY))
        status = label("○  Waiting for you to start the meeting", 13f, Color.rgb(253, 186, 116), true)
        banner.addView(status)
        val bannerParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        bannerParams.topMargin = dp(18)
        root.addView(banner, bannerParams)

        val section = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(8)) }
        section.addView(label("Participants", 17f, Color.WHITE, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        section.addView(label("7 invited · AI roles", 12f, Color.LTGRAY))
        root.addView(section)

        val scroll = ScrollView(this)
        participants = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(participants)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        renderParticipants()

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, dp(8))
        }
        hostMicButton = controlButton("🎙\nMic", Color.rgb(55, 65, 81)) { toggleHostMic() }
        controls.addView(hostMicButton, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(8) })
        controls.addView(controlButton("▣\nTranscript", Color.rgb(55, 65, 81)) {
            Toast.makeText(this, "Meeting transcript will appear here when live speech is connected.", Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(8) })
        controls.addView(controlButton("＋\nInvite", Color.rgb(55, 65, 81)) {
            Toast.makeText(this, "Add or assign configured AI models in the meeting setup.", Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, dp(58), 1f))
        root.addView(controls)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        actions.addView(controlButton(if (joined) "Leave meeting" else "Start meeting", if (joined) Color.rgb(185, 28, 28) else Color.rgb(22, 163, 74)) {
            joined = !joined
            status.text = if (joined) "●  Meeting room opened · waiting for connected AI audio" else "○  Meeting ended"
            renderParticipants()
            Toast.makeText(this, if (joined) "Meeting room started." else "Meeting ended.", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(0, dp(54), 1f))
        root.addView(actions)
        root.addView(label("Mic permission is requested only when live voice is connected.", 11f, Color.GRAY).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })
        setContentView(root)
    }

    private fun controlButton(textValue: String, color: Int, action: () -> Unit): Button =
        Button(this).apply {
            text = textValue
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(color)
            setOnClickListener { action() }
        }

    private fun toggleHostMic() {
        hostMuted = !hostMuted
        hostMicButton.text = if (hostMuted) "🔇\nMuted" else "🎙\nMic"
        hostMicButton.setBackgroundColor(if (hostMuted) Color.rgb(185, 28, 28) else Color.rgb(55, 65, 81))
        Toast.makeText(this, if (hostMuted) "Your mic is muted." else "Your mic is unmuted.", Toast.LENGTH_SHORT).show()
    }

    private fun renderParticipants() {
        participants.removeAllViews()
        team.forEachIndexed { index, person ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setBackgroundColor(Color.rgb(31, 41, 55))
            }
            val avatar = TextView(this).apply {
                text = person.emoji
                textSize = 25f
                gravity = Gravity.CENTER
                setBackgroundColor(Color.rgb(55, 65, 81))
            }
            card.addView(avatar, LinearLayout.LayoutParams(dp(48), dp(48)))
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(label(person.name, 15f, Color.WHITE, true))
                addView(label(person.role + " · " + person.provider, 11f, Color.LTGRAY))
                addView(label(if (index == 0) "Host · " + if (hostMuted) "Mic muted" else "Ready" else "AI participant · Not connected", 11f,
                    if (index == 0) Color.rgb(134, 239, 172) else Color.rgb(253, 186, 116)))
            }
            card.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(label(if (index == 0 && !hostMuted) "🎙" else "🔇", 19f))
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            params.bottomMargin = dp(8)
            participants.addView(card, params)
        }
    }
}

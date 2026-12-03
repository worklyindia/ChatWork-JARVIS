package com.worklyindia.aivoice

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.TextView
import java.util.Locale

/**
 * Runs a WhatsApp send requested explicitly by the user's spoken command.
 * The Android contact picker lets the user disambiguate duplicate names.
 * Accessibility sends only after the selected chat header and exact draft match.
 */
class JarvisWhatsAppMessageActivity : Activity() {
    private var recipientName: String = ""
    private var messageText: String = ""
    private var tts: TextToSpeech? = null
    private var announced = false
    @Volatile private var ttsReady = false
    private var pendingAnnouncement: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("hi", "IN")
                ttsReady = true
                pendingAnnouncement?.let { pending ->
                    pendingAnnouncement = null
                    speakAndFinish(pending)
                }
            } else {
                finish()
            }
        }
        recipientName = intent.getStringExtra(EXTRA_RECIPIENT).orEmpty().trim()
        val typingConfig = JarvisSettingsStore.read(this)
        messageText = JarvisTypingLanguage.prepareForTyping(
            intent.getStringExtra(EXTRA_MESSAGE).orEmpty().trim(),
            typingConfig.primaryLanguage,
            typingConfig.typingLanguage
        )
        if (recipientName.isBlank() || messageText.isBlank()) {
            announceAndFinish("WhatsApp message ke liye contact ya message text missing hai.")
            return
        }
        setContentView(TextView(this).apply {
            text = "JARVIS is opening WhatsApp…"
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
        })
        val picker = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)
        runCatching { startActivityForResult(picker, REQUEST_CONTACT) }
            .onFailure { announceAndFinish("Contact picker nahi khul saka. JARVIS ko dobara command dijiye.") }
    }

    @Deprecated("Contact picker result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CONTACT) return
        if (resultCode != RESULT_OK || data?.data == null) {
            announceAndFinish("Contact select nahi hua. WhatsApp message nahi bheja.")
            return
        }
        val selected = readSelectedContact(data.data!!)
        if (selected == null) {
            announceAndFinish("Selected contact ka phone number nahi mila. Message nahi bheja.")
            return
        }
        val (name, number) = selected
        val e164 = PhoneNumberUtils.formatNumberToE164(number, Locale.getDefault().country.ifBlank { "IN" })
            ?: PhoneNumberUtils.normalizeNumber(number)
        var digits = e164.filter { it.isDigit() }
        if (digits.length == 10) digits = "91$digits"
        if (digits.length !in 10..15) {
            announceAndFinish("$name ka WhatsApp number valid format mein nahi mila. Message nahi bheja.")
            return
        }
        val whatsappPackage = listOf("com.whatsapp", "com.whatsapp.w4b")
            .firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        if (whatsappPackage == null) {
            announceAndFinish("WhatsApp install nahi mila. Message nahi bheja.")
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Send WhatsApp message?")
            .setMessage("To: $name\n\nMessage:\n$messageText\n\nJARVIS will send this exact message only after you confirm.")
            .setNegativeButton("Cancel") { _, _ ->
                announceAndFinish("Message cancel kar diya. WhatsApp par kuch nahi bheja.")
            }
            .setPositiveButton("Send message") { _, _ ->
                openAndSendWhatsAppMessage(name, digits, whatsappPackage)
            }
            .setOnCancelListener {
                announceAndFinish("Message cancel kar diya. WhatsApp par kuch nahi bheja.")
            }
            .show()
    }

    private fun openAndSendWhatsAppMessage(name: String, digits: String, whatsappPackage: String) {
        val url = Uri.parse("https://wa.me/$digits?text=" + Uri.encode(messageText))
        val openChat = Intent(Intent.ACTION_VIEW, url).setPackage(whatsappPackage)
        runCatching { startActivity(openChat) }
            .onFailure {
                announceAndFinish("WhatsApp chat nahi khul saka. Message nahi bheja.")
                return
            }

        // Send only after the user confirms the exact recipient and message preview.
        Thread({
            try {
                Thread.sleep(1800L)
                val control = MobileControlServiceRegistry.service
                val sent = control?.sendVerifiedWhatsAppDraft(name, messageText) == true
                runOnUiThread {
                    val spoken = if (sent) {
                        "$name bhai ko WhatsApp message send kar diya hai."
                    } else {
                        "$name ka WhatsApp chat khol diya hai aur message draft tayyar hai. Send verify nahi hua; aap WhatsApp mein Send button dabayein."
                    }
                    announceAndFinish(spoken)
                }
            } catch (_: InterruptedException) {
                runOnUiThread { announceAndFinish("WhatsApp message send verify nahi ho saka. Message draft check karein.") }
            }
        }, "JARVIS-whatsapp-send").start()
    }

    private fun readSelectedContact(uri: Uri): Pair<String, String>? {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        return contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getString(0)?.trim().orEmpty().ifBlank { recipientName }
            val number = cursor.getString(1)?.trim().orEmpty()
            if (number.isBlank()) null else name to number
        }
    }

    private fun announceAndFinish(text: String) {
        if (announced || isFinishing) return
        announced = true
        if (tts == null || !ttsReady) {
            pendingAnnouncement = text
            return
        }
        speakAndFinish(text)
    }

    private fun speakAndFinish(text: String) {
        val engine = tts
        if (engine == null) { finish(); return }
        engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { runOnUiThread { finish() } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { runOnUiThread { finish() } }
        })
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-whatsapp-result")
        window.decorView.postDelayed({ if (!isFinishing) finish() }, 9000L)
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_RECIPIENT = "com.worklyindia.aivoice.WHATSAPP_RECIPIENT"
        const val EXTRA_MESSAGE = "com.worklyindia.aivoice.WHATSAPP_MESSAGE"
        private const val REQUEST_CONTACT = 7821
    }
}

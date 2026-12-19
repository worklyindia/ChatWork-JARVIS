package com.worklyindia.aivoice

import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Minimal Android assistant-role integration.
 * Assist data and screenshots are received only for the active system assistant session.
 * This implementation deliberately does not persist or upload screen content.
 */
class ChatWorkVoiceInteractionService : VoiceInteractionService()

class ChatWorkVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession =
        ChatWorkVoiceInteractionSession(this)
}

private class ChatWorkVoiceInteractionSession(
    service: VoiceInteractionSessionService
) : VoiceInteractionSession(service) {
    private var assistTextAvailable = false
    private var screenshotAvailable = false
    private var latestScreenshot: Bitmap? = null
    private var screenContext = ""

    override fun onCreateContentView(): View {
        val context = this.context
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 24, 32, 24)
            setBackgroundColor(0xF01B1B1B.toInt())
            addView(TextView(context).apply {
                text = "JARVIS"
                textSize = 22f
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                text = "Screen text: ${if (assistTextAvailable) "available" else "not shared"}. Screenshot: ${if (screenshotAvailable) "available" else "not shared"}."
                textSize = 14f
                setTextColor(0xFFE0E0E0.toInt())
                gravity = Gravity.CENTER
                setPadding(0, 12, 0, 0)
            })
            addView(TextView(context).apply {
                text = "Ask JARVIS about this screen"
                textSize = 16f
                gravity = Gravity.CENTER
                setTextColor(0xFFFFFFFF.toInt())
                setPadding(16, 20, 16, 20)
                setOnClickListener {
                    val prompt = if (screenContext.isNotBlank()) "Please help me understand or use the current screen. Screen content (provided by Android Assist):\\n$screenContext" else "Help me with the current screen. Android did not share screen text; ask me what I need."
                    val screenshotFile = latestScreenshot?.let { bitmap ->
                        runCatching {
                            val file = java.io.File(context.cacheDir, "jarvis-assist-${System.currentTimeMillis()}.jpg")
                            java.io.FileOutputStream(file).use { output ->
                                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output)) { "Screenshot encoding failed" }
                            }
                            file.absolutePath
                        }.getOrNull()
                    }
                    latestScreenshot?.let { runCatching { it.recycle() } }
                    latestScreenshot = null
                    context.startActivity(Intent(context, OfflineAiChatActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        putExtra(OfflineAiChatActivity.EXTRA_INITIAL_PROMPT, prompt)
                        screenshotFile?.let { putExtra(OfflineAiChatActivity.EXTRA_INITIAL_SCREENSHOT_PATH, it) }
                    })
                    hide()
                }
            })
        }
    }

    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        // Android supplies this only when the user enables the corresponding assistant access.
        // Keep the data transient: no transcript, URL, or screen text is saved or uploaded.
        assistTextAvailable = structure != null && structure.windowNodeCount > 0
        screenContext = structure?.let(::extractAssistText).orEmpty()
    }

    private fun extractAssistText(structure: AssistStructure): String {
        val out = StringBuilder()
        fun visit(node: AssistStructure.ViewNode?) {
            if (node == null || out.length >= 5000) return
            node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { value ->
                if (out.length + value.length < 5000) out.append(value).append(10.toChar())
            }
            for (i in 0 until node.childCount) visit(node.getChildAt(i))
        }
        for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i)?.rootViewNode)
        return out.toString().take(5000)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        // Keep a transient in-memory copy only. It is forwarded to chat only after
        // the user taps "Ask JARVIS about this screen" in the assistant surface.
        screenshotAvailable = screenshot != null && !screenshot.isRecycled
        latestScreenshot?.let { runCatching { it.recycle() } }
        latestScreenshot = if (screenshotAvailable) runCatching {
            screenshot!!.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull() else null
    }
}

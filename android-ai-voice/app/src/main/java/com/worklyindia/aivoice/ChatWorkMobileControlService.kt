package com.worklyindia.aivoice

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.graphics.Bitmap
import android.os.CountDownTimer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Bundle
import android.os.Build
import android.text.InputType
import java.util.Locale

/**
 * User-enabled on-device UI control. Screen nodes are inspected only in response
 * to a spoken command and are never persisted or transmitted.
 */
class ChatWorkMobileControlService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!JarvisDistributionPolicy.allowsAccessibilityAutomation(BuildConfig.FLAVOR)) {
            disableSelf()
            return
        }
        if (!JarvisAccessibilityDisclosure.isAccepted(this)) {
            // Do not use a sensitive Accessibility capability before the separate
            // in-app disclosure has received affirmative user consent.
            disableSelf()
            return
        }
        MobileControlServiceRegistry.service = this
        resumeInterruptedTaskAfterRestart()
    }

    /**
     * Resume only a task that was durably marked as interrupted by process restart.
     * The original spoken goal remains the authorization; the planner re-reads the
     * current screen and reconciles the pending checkpoint before taking any action.
     */
    private fun resumeInterruptedTaskAfterRestart() {
        val task = runCatching { JarvisAgentTaskManager.current(this) }.getOrNull() ?: return
        if (task.state != JarvisAgentTaskManager.State.PAUSED ||
            !task.lastError.startsWith("App restarted;")
        ) return
        val config = runCatching { JarvisSettingsStore.read(this) }.getOrNull() ?: return
        if (!config.active) return
        val keyguard = getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        if (keyguard?.isKeyguardLocked == true) return

        val recoveryPrefs = getSharedPreferences("jarvis_task_recovery", MODE_PRIVATE)
        if (recoveryPrefs.getString("attempted_task_id", "") == task.id) return
        // Persist the one-shot guard before starting work so service rebinds cannot
        // launch two agents against the same task.
        recoveryPrefs.edit().putString("attempted_task_id", task.id).commit()
        Thread({
            val latest = runCatching { JarvisAgentTaskManager.current(this) }.getOrNull()
            if (MobileControlServiceRegistry.service === this &&
                latest?.id == task.id &&
                latest.state == JarvisAgentTaskManager.State.PAUSED &&
                latest.lastError.startsWith("App restarted;")
            ) {
                runCatching { MobileActionEngine.execute(this, "continue task", config) }
            }
        }, "JARVIS-task-recovery").start()
    }

    override fun onDestroy() {
        if (MobileControlServiceRegistry.service === this) MobileControlServiceRegistry.service = null
        super.onDestroy()
    }

    // Keep only minimal event metadata in memory. Screen text is fetched on demand
    // after a user command; event content is never cached, logged, or transmitted.
    private val screenshotCallbackExecutor = java.util.concurrent.Executor { command ->
        Thread(command, "JARVIS-screen-ocr").apply { isDaemon = true }.start()
    }
    @Volatile private var lastScreenshotOcrStatus: String = "not requested"

    @Volatile private var lastForegroundPackage: String = ""
    @Volatile private var lastWindowEventAt: Long = 0L

    // Monotonic screen-change signal for an active JARVIS task. The task loop
    // can wait for a real UI transition instead of relying only on fixed sleeps.
    @Volatile private var screenChangeGeneration: Long = 0L
    @Volatile private var lastScreenChangePackage: String = ""
    private val screenChangeMonitor = java.lang.Object()

    data class ScreenChangeSnapshot(
        val generation: Long,
        val packageName: String,
        val elapsedRealtime: Long
    )

    fun screenChangeSnapshot(): ScreenChangeSnapshot =
        ScreenChangeSnapshot(
            screenChangeGeneration,
            lastScreenChangePackage,
            android.os.SystemClock.elapsedRealtime()
        )

    /**
     * Wait for a foreground-window/content transition. Accessibility events are
     * the low-latency signal; callers must still re-read the live tree/OCR and
     * verify the target state before acting. This is not a screenshot recorder.
     */
    fun awaitScreenChange(afterGeneration: Long, timeoutMs: Long = 1200L): ScreenChangeSnapshot {
        synchronized(screenChangeMonitor) {
            if (screenChangeGeneration <= afterGeneration && timeoutMs > 0L) {
                runCatching { screenChangeMonitor.wait(timeoutMs.coerceAtMost(5000L)) }
            }
        }
        return screenChangeSnapshot()
    }

    fun isForegroundPackage(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val selected = findForegroundApplicationRoot() ?: return false
        return try { selected.second == packageName } finally { selected.first.recycle() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageNameFromEvent = event.packageName?.toString().orEmpty()
        if (packageNameFromEvent.isNotBlank()) lastForegroundPackage = packageNameFromEvent
        lastWindowEventAt = android.os.SystemClock.elapsedRealtime()

        // Signal window, content and scroll changes to the running task loop.
        // Do not retain screen text or screenshots; only a counter/package/time.
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                synchronized(screenChangeMonitor) {
                    screenChangeGeneration += 1L
                    lastScreenChangePackage = packageNameFromEvent
                    screenChangeMonitor.notifyAll()
                }
            }
        }

        // Passive foreground changes are deliberately not treated as app
        // preferences. Pattern learning is recorded by MobileActionEngine only
        // after an explicit JARVIS app-selection request is independently verified.
    }

    override fun onInterrupt() {}

    fun scrollCurrentScreen(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val scrolled = try { scrollNode(root, forward) } finally { root.recycle() }
        if (scrolled) return true

        // Many apps (including video feeds and custom Compose/WebView screens)
        // expose no node marked scrollable. Fall back to a vertical swipe on the
        // foreground window, while retaining the gesture safety checks.
        return dispatchScrollGesture(forward)
    }

    /** Scroll-only swipe: blocks explicitly sensitive targets but permits ordinary
     * unlabeled feed/content regions that would otherwise disable scrolling. */
    private fun dispatchScrollGesture(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val bounds = Rect()
            root.getBoundsInScreen(bounds)
            if (bounds.width() <= 0 || bounds.height() <= 0) return false
            val startX = bounds.left + bounds.width() * 0.50f
            val startY = bounds.top + bounds.height() * if (forward) 0.82f else 0.28f
            val endX = startX
            val endY = bounds.top + bounds.height() * if (forward) 0.28f else 0.82f
            for (sample in 0..4) {
                val fraction = sample / 4f
                val x = (startX + (endX - startX) * fraction).toInt()
                val y = (startY + (endY - startY) * fraction).toInt()
                if (hasSensitiveControlAt(root, x, y)) return false
            }
            val path = android.graphics.Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, 420L)
            dispatchGesture(
                android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(),
                null,
                null
            )
        } finally { root.recycle() }
    }

    fun clickVisibleText(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try { clickMatchingNode(root, normalize(target)) } finally { root.recycle() }
    }

    /**
     * Sends only the exact WhatsApp draft requested by the user.
     * This dedicated path is stricter than generic taps: foreground package,
     * selected recipient header, and exact composer text must all match first.
     */
    fun sendVerifiedWhatsAppDraft(recipientName: String, expectedText: String): Boolean {
        if (recipientName.isBlank() || expectedText.isBlank()) return false
        val readyDeadline = android.os.SystemClock.elapsedRealtime() + 12000L
        var sendClicked = false
        while (android.os.SystemClock.elapsedRealtime() < readyDeadline && !sendClicked) {
            val root = rootInActiveWindow
            if (root == null) {
                Thread.sleep(300L)
                continue
            }
            try {
                val packageName = root.packageName?.toString().orEmpty()
                if (packageName !in setOf("com.whatsapp", "com.whatsapp.w4b")) {
                    Thread.sleep(300L)
                    continue
                }
                fun exists(predicate: (AccessibilityNodeInfo) -> Boolean): Boolean {
                    val match = findNode(root, predicate) ?: return false
                    match.recycle()
                    return true
                }
                // Exact contact title only: a mention in an old message is not enough.
                val recipientVisible = exists { node ->
                    val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                        .joinToString(" ").trim()
                    label.equals(recipientName, ignoreCase = true)
                }
                val composerMatches = exists { node ->
                    node.isEditable && !node.isPassword &&
                        node.text?.toString()?.trim() == expectedText.trim()
                }
                if (!recipientVisible || !composerMatches) {
                    Thread.sleep(300L)
                    continue
                }
                val sendNode = findNode(root) { node ->
                    val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
                        .joinToString(" ").trim().lowercase(Locale.ROOT)
                    node.isClickable && (label == "send" || label == "send message")
                }
                if (sendNode != null) {
                    try { sendClicked = sendNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    finally { sendNode.recycle() }
                }
            } finally { root.recycle() }
            if (!sendClicked) Thread.sleep(300L)
        }
        if (!sendClicked) return false

        // Report success only when the exact outgoing message appears and the composer clears.
        val verifyDeadline = android.os.SystemClock.elapsedRealtime() + 7000L
        while (android.os.SystemClock.elapsedRealtime() < verifyDeadline) {
            Thread.sleep(300L)
            val latest = rootInActiveWindow ?: continue
            try {
                if (latest.packageName?.toString() !in setOf("com.whatsapp", "com.whatsapp.w4b")) return false
                fun exists(predicate: (AccessibilityNodeInfo) -> Boolean): Boolean {
                    val match = findNode(latest, predicate) ?: return false
                    match.recycle()
                    return true
                }
                val messageVisible = exists { node ->
                    !node.isEditable && node.text?.toString()?.trim() == expectedText.trim()
                }
                val composerEmpty = exists { node ->
                    node.isEditable && !node.isPassword && node.text.isNullOrBlank()
                }
                if (messageVisible && composerEmpty) return true
            } finally { latest.recycle() }
        }
        return false
    }

    private fun findNode(root: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (!root.isVisibleToUser) return null
        if (runCatching { predicate(root) }.getOrDefault(false)) return AccessibilityNodeInfo.obtain(root)
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val match = try { findNode(child, predicate) } finally { child.recycle() }
            if (match != null) return match
        }
        return null
    }

    fun setTextInFocusedField(value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try { setTextInNode(root, value) } finally { root.recycle() }
    }

    fun tapScreen(xRatio: Float, yRatio: Float): Boolean =
        dispatchScreenGesture(xRatio, yRatio, xRatio, yRatio, 80L)


    /**
     * Returns a bounded, local-only summary of the foreground app's accessibility
     * tree. Prefer the active application window over ChatWork's own window so a
     * voice command issued while another app is foreground reads that app.
     */
    fun describeActiveScreen(maxNodes: Int = 90): String {
        val selected = findForegroundApplicationRoot()
            ?: return "No active app window is available. Open the app you want JARVIS to inspect and try again."
        val root = selected.first
        val sourcePackage = selected.second
        return try {
            val lines = mutableListOf<String>()
            val windowBounds = Rect()
            root.getBoundsInScreen(windowBounds)
            lines.add("Foreground app: ${sourcePackage.ifBlank { "unknown" }}. Last accessibility event package: ${lastForegroundPackage.ifBlank { "unknown" }}.")
            lines.add("Active window bounds: [${windowBounds.left},${windowBounds.top},${windowBounds.right},${windowBounds.bottom}], size=${windowBounds.width()}x${windowBounds.height()}. Gesture coordinates must be normalized to this window.")
            lines.add("Screen labels are accessibility text only; video pixels, protected surfaces, and unlabeled custom views may not be readable.")
            collectVisibleNodes(root, lines, 0, maxNodes.coerceIn(1, 150))

            // Combine the live accessibility tree with an on-demand screenshot OCR
            // pass even when some labels exist. Many apps expose only partial trees:
            // custom canvases, icon-only toolbars, image-based cards and WebViews can
            // otherwise make JARVIS miss important visible context. Pixels are used
            // transiently; only bounded OCR text is returned to the task planner.
            val sensitiveScreen = containsSensitiveNode(root)
            val ocr = if (Build.VERSION.SDK_INT >= 30 && !sensitiveScreen) {
                readForegroundScreenshotText()
            } else null
            if (!ocr.isNullOrBlank()) {
                lines.add("Visual screen text (local multilingual OCR): " + ocr.take(6500))
            }
            // Coarse on-device object categories supplement text and accessibility evidence.
            val visualObjects = if (Build.VERSION.SDK_INT >= 30 && !sensitiveScreen) {
                readForegroundScreenshotObjects()
            } else null
            if (!visualObjects.isNullOrBlank()) {
                lines.add("Visual object cues (ML Kit categories + approximate screen regions; coarse labels only): " + visualObjects.take(2400))
            }
            when {
                sensitiveScreen -> lines.add("Visual screenshot OCR skipped because this screen contains a password or accessibility-sensitive field. Accessibility labels only are available.")
                !ocr.isNullOrBlank() -> lines.add("Visual screenshot OCR completed successfully using the local on-device recognizer.")
                else -> lines.add("Visual screenshot OCR returned no text or could not capture the screen (status: " + lastScreenshotOcrStatus + "). Accessibility labels only are available; do not infer unseen pixels.")
            }
            lines.joinToString("\n").take(11000)
        } finally { root.recycle() }
    }

    @android.annotation.TargetApi(30)
    private fun readForegroundScreenshotObjects(): String? {
        val completed = CountDownLatch(1)
        val output = AtomicReference<String?>()
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                screenshotCallbackExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val hardware = screenshot.hardwareBuffer
                        var bitmap: Bitmap? = null
                        try {
                            bitmap = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                            if (bitmap != null && !bitmap.isRecycled) {
                                output.set(JarvisVisualSceneAnalyzer.describe(bitmap))
                            }
                        } catch (_: Exception) {
                            output.set(null)
                        } finally {
                            bitmap?.let { if (!it.isRecycled) it.recycle() }
                            runCatching { hardware.close() }
                            completed.countDown()
                        }
                    }
                    override fun onFailure(errorCode: Int) { completed.countDown() }
                }
            )
            completed.await(7, TimeUnit.SECONDS)
        } catch (_: Exception) { return null }
        return output.get()
    }

    /** Avoid screenshot OCR whenever any visible password or accessibility-sensitive field exists. */
    private fun containsSensitiveNode(node: AccessibilityNodeInfo, depth: Int = 0): Boolean {
        if (depth > 20 || !node.isVisibleToUser) return false
        if (isSensitiveNode(node)) return true
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val sensitive = try { containsSensitiveNode(child, depth + 1) } finally { child.recycle() }
            if (sensitive) return true
        }
        return false
    }

    /**
     * Capture a screenshot only as an on-demand fallback for a user-requested
     * screen description. The pixels remain in memory and only OCR text is returned.
     */
    @android.annotation.TargetApi(30)
    private fun readForegroundScreenshotText(): String? {
        if (Build.VERSION.SDK_INT < 30) {
            lastScreenshotOcrStatus = "Android 11 or newer is required for Accessibility screenshot capture"
            return null
        }
        lastScreenshotOcrStatus = "screenshot capture requested"
        val completed = CountDownLatch(1)
        val output = AtomicReference<String?>()
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                screenshotCallbackExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val hardware = screenshot.hardwareBuffer
                        var bitmap: Bitmap? = null
                        try {
                            bitmap = Bitmap.wrapHardwareBuffer(hardware, screenshot.colorSpace)
                            if (bitmap != null && !bitmap.isRecycled) {
                                val preferredLanguage = runCatching {
                                    JarvisSettingsStore.read(this@ChatWorkMobileControlService).sttLanguage
                                }.getOrDefault("en")
                                val language = when (JarvisOcrLanguagePolicy.engineFor(preferredLanguage)) {
                                    JarvisOcrLanguagePolicy.Engine.GUJARATI_TESSERACT ->
                                        JarvisScreenOcr.Language.GUJARATI
                                    JarvisOcrLanguagePolicy.Engine.DEVANAGARI_MLKIT ->
                                        JarvisScreenOcr.Language.HINDI
                                    JarvisOcrLanguagePolicy.Engine.LATIN_MLKIT ->
                                        JarvisScreenOcr.Language.LATIN
                                }
                                // Route every screenshot OCR request through the shared
                                // inference arbiter. This prevents the screenshot fallback
                                // from bypassing the 6 GB device's OCR/ASR/E5/Qwen exclusion.
                                val recognized = JarvisScreenOcr.recognize(
                                    this@ChatWorkMobileControlService,
                                    bitmap,
                                    language
                                )
                                output.set(recognized)
                                lastScreenshotOcrStatus = if (recognized.isNullOrBlank()) {
                                    "screenshot captured; OCR found no readable text (language: " + preferredLanguage + ")"
                                } else {
                                    "OCR text extracted (language: " + preferredLanguage + ")"
                                }
                            }
                        } catch (_: Exception) {
                            output.set(null)
                        } finally {
                            bitmap?.let { if (!it.isRecycled) it.recycle() }
                            runCatching { hardware.close() }
                            completed.countDown()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        lastScreenshotOcrStatus = "Android screenshot capture failed with error code " + errorCode
                        completed.countDown()
                    }
                }
            )
            // Gujarati model initialization can take longer on first use. Keep
            // this bounded, but allow the shared OCR dispatcher its full timeout.
            val finished = completed.await(15, TimeUnit.SECONDS)
            if (!finished) lastScreenshotOcrStatus = "screenshot/OCR callback timed out after 15 seconds"
        } catch (error: Exception) {
            lastScreenshotOcrStatus = "screenshot/OCR failed: " + error.javaClass.simpleName
            return null
        }
        return output.get()
    }

    /** Select a non-ChatWork foreground app window when available. */
    private fun findForegroundApplicationRoot(): Pair<AccessibilityNodeInfo, String>? {
        val appWindows = runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        val ordered = appWindows.sortedByDescending { window ->
            when {
                window.isActive -> 2
                window.isFocused -> 1
                else -> 0
            }
        }
        for (window in ordered) {
            val candidate = runCatching { window.root }.getOrNull() ?: continue
            val sourcePackage = candidate.packageName?.toString().orEmpty()
            if (sourcePackage.isNotBlank() && sourcePackage != packageName) {
                return candidate to sourcePackage
            }
            candidate.recycle()
        }
        val fallback = rootInActiveWindow ?: return null
        return fallback to fallback.packageName?.toString().orEmpty()
    }

    /**
     * Treat password input types and Android 14+ accessibility-sensitive nodes as private,
     * even when an app forgets to set AccessibilityNodeInfo.isPassword.
     */
    private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
        val inputType = node.inputType
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val passwordInput = when (inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
        return node.isPassword || passwordInput ||
            (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)
    }

    private fun collectVisibleNodes(
        node: AccessibilityNodeInfo,
        lines: MutableList<String>,
        depth: Int,
        maxNodes: Int
    ) {
        if (lines.size >= maxNodes || depth > 18 || !node.isVisibleToUser || isSensitiveNode(node)) return
        val labelParts = mutableListOf<String>()
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
        if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
        if (Build.VERSION.SDK_INT >= 28) {
            node.paneTitle?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
            node.tooltipText?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
        }
        if (Build.VERSION.SDK_INT >= 30) node.stateDescription?.toString()?.takeIf { it.isNotBlank() }?.let(labelParts::add)
        val label = labelParts.distinct().joinToString(" · ")
            .replace(Regex("\\s+"), " ").take(220)
        if (label.isNotBlank() && !node.isPassword) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val flags = buildList {
                if (node.isClickable) add("clickable")
                if (node.isEditable && !node.isPassword) add("editable")
                if (node.isScrollable) add("scrollable")
                if (node.isCheckable) add("checkable")
                if (node.isChecked) add("checked")
                if (node.isSelected) add("selected")
                if (node.isFocused) add("focused")
                node.className?.toString()?.substringAfterLast('.')?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.joinToString(",")
            lines.add("${"  ".repeat(depth.coerceAtMost(8))}${if (flags.isBlank()) "text" else flags}: $label [${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}]")
        }
        for (index in 0 until node.childCount) {
            if (lines.size >= maxNodes) break
            val child = node.getChild(index) ?: continue
            try { collectVisibleNodes(child, lines, depth + 1, maxNodes) }
            finally { child.recycle() }
        }
    }

    fun swipeScreen(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long = 350L): Boolean =
        dispatchScreenGesture(fromX, fromY, toX, toY, durationMs.coerceIn(80L, 1500L))

    fun longPressScreen(x: Float, y: Float, durationMs: Long = 750L): Boolean =
        dispatchScreenGesture(x, y, x, y, durationMs.coerceIn(500L, 2000L))

    fun dragScreen(fromX: Float, fromY: Float, toX: Float, toY: Float, durationMs: Long = 650L): Boolean =
        dispatchScreenGesture(fromX, fromY, toX, toY, durationMs.coerceIn(250L, 2000L))

    private fun dispatchScreenGesture(
        fromXRatio: Float, fromYRatio: Float, toXRatio: Float, toYRatio: Float, durationMs: Long
    ): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val bounds = Rect()
            root.getBoundsInScreen(bounds)
            if (bounds.width() <= 0 || bounds.height() <= 0) return false
            fun px(ratio: Float, start: Int, size: Int) =
                (start + size * ratio.coerceIn(0f, 1f)).toFloat()
            val startX = px(fromXRatio, bounds.left, bounds.width())
            val startY = px(fromYRatio, bounds.top, bounds.height())
            val endX = px(toXRatio, bounds.left, bounds.width())
            val endY = px(toYRatio, bounds.top, bounds.height())

            // Fail closed when a touch path crosses a visibly labelled high-impact control.
            // This protects coordinate taps/swipes/drags as well as text-based taps.
            for (sample in 0..4) {
                val fraction = sample / 4f
                val sampleX = (startX + (endX - startX) * fraction).toInt()
                val sampleY = (startY + (endY - startY) * fraction).toInt()
                if (hasSensitiveOrUnlabelledControlAt(root, sampleX, sampleY, bounds)) return false
            }

            val path = android.graphics.Path().apply {
                moveTo(startX, startY)
                if (startX == endX && startY == endY) lineTo(startX + 1f, startY + 1f)
                else lineTo(endX, endY)
            }
            val stroke = android.accessibilityservice.GestureDescription.StrokeDescription(path, 0L, durationMs)
            dispatchGesture(
                android.accessibilityservice.GestureDescription.Builder().addStroke(stroke).build(),
                null,
                null
            )
        } finally { root.recycle() }
    }

    /**
     * Fail closed for icon-only clickable controls too. If a coordinate gesture
     * intersects a compact clickable node with no trustworthy label, we cannot
     * prove it is harmless, so the user must operate it manually.
     */
    private fun hasSensitiveOrUnlabelledControlAt(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int,
        windowBounds: Rect
    ): Boolean {
        if (!node.isVisibleToUser) return false
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.contains(x, y)) {
            val label = listOfNotNull(
                node.text?.toString(),
                node.contentDescription?.toString(),
                node.hintText?.toString(),
                node.viewIdResourceName
            ).joinToString(" ").trim()
            val compactControl = bounds.width() < windowBounds.width() * 0.85f &&
                bounds.height() < windowBounds.height() * 0.85f
            if (isSensitiveControlLabel(label)) return true
            if (node.isClickable && label.isBlank() && compactControl) return true
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val blocked = try {
                hasSensitiveOrUnlabelledControlAt(child, x, y, windowBounds)
            } finally { child.recycle() }
            if (blocked) return true
        }
        return false
    }

    private fun hasSensitiveControlAt(
        node: AccessibilityNodeInfo,
        x: Int,
        y: Int
    ): Boolean {
        if (!node.isVisibleToUser) return false
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (!bounds.contains(x, y)) return false

        val label = listOfNotNull(
            node.text?.toString(),
            node.contentDescription?.toString(),
            node.hintText?.toString(),
            node.viewIdResourceName
        ).joinToString(" ")
        if (isSensitiveControlLabel(label)) return true

        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val blocked = try { hasSensitiveControlAt(child, x, y) } finally { child.recycle() }
            if (blocked) return true
        }
        return false
    }

    private fun isSensitiveControlLabel(value: String): Boolean {
        val label = normalize(value)
        val terms = listOf(
            "send", "submit", "pay", "payment", "purchase", "buy", "transfer", "delete",
            "remove", "confirm", "publish", "post", "share", "install", "uninstall",
            "allow", "grant", "password", "security", "permission", "checkout",
            "withdraw", "place order", "otp", "verification code", "one time password", "pin code",
            "clear all", "clear memory", "erase", "reset", "cancel reminder",
            "भेजें", "भेजो", "हटाएं", "मिटाएं", "खरीदें", "भुगतान", "पुष्टि", "पासवर्ड", "ओटीपी", "पिन",
            "મોકલો", "કાઢી નાખો", "ચુકવણી", "ખરીદો", "મંજૂરી", "પુષ્ટિ", "પાસવર્ડ", "ઓટીપી", "પિન"
        )
        return terms.any { label.contains(normalize(it)) }
    }

    private fun scrollNode(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (node.isScrollable) {
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(action)) return true
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val did = try { scrollNode(child, forward) } finally { child.recycle() }
            if (did) return true
        }
        return false
    }

    private fun clickMatchingNode(node: AccessibilityNodeInfo, target: String): Boolean {
        val label = normalize(listOfNotNull(node.text?.toString(), node.contentDescription?.toString()).joinToString(" "))
        if (target.isNotBlank() && (label == target || label.contains(target)) &&
            !isSensitiveControlLabel(label)) {
            var candidate: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
            while (candidate != null) {
                val candidateLabel = listOfNotNull(
                    candidate.text?.toString(),
                    candidate.contentDescription?.toString(),
                    candidate.hintText?.toString(),
                    candidate.viewIdResourceName
                ).joinToString(" ")
                if (isSensitiveControlLabel(candidateLabel)) {
                    candidate.recycle()
                    return false
                }
                if (candidate.isClickable && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    candidate.recycle()
                    return true
                }
                val parent = candidate.parent
                candidate.recycle()
                candidate = parent
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val did = try { clickMatchingNode(child, target) } finally { child.recycle() }
            if (did) return true
        }
        return false
    }

    private fun setTextInNode(node: AccessibilityNodeInfo, value: String): Boolean {
        if (node.isFocused && node.isEditable && !isSensitiveNode(node)) {
            val fieldLabel = listOfNotNull(
                node.text?.toString(),
                node.contentDescription?.toString(),
                node.hintText?.toString(),
                node.viewIdResourceName
            ).joinToString(" ")
            if (isSensitiveControlLabel(fieldLabel)) return false
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val did = try { setTextInNode(child, value) } finally { child.recycle() }
            if (did) return true
        }
        return false
    }

    private fun normalize(value: String) = value.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    companion object {
        fun enabled(context: android.content.Context): Boolean {
            val enabledServices = android.provider.Settings.Secure.getString(
                context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val component = context.packageName + "/" + ChatWorkMobileControlService::class.java.name
            return enabledServices.split(':').any { it.equals(component, ignoreCase = true) }
        }
    }
}

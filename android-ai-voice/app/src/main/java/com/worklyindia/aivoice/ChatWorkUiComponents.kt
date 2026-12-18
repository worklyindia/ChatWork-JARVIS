package com.worklyindia.aivoice

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.TimeZone
import java.text.SimpleDateFormat
import java.util.Locale
import android.os.SystemClock
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.airbnb.lottie.LottieAnimationView
import androidx.compose.ui.layout.Layout

/** Shared, phase-locked ambient motion used by AI Chat, Meeting and both call states.
 * The phase comes from device uptime, not a composable-local animation clock, so
 * switching Activities/screens does not visibly restart the background.
 */
@Composable
internal fun ChatWorkAmbientBackground(dark: Boolean, modifier: Modifier = Modifier) {
    var frameTimeMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        // Keep the ambient canvas fluid without invalidating the whole drawing
        // surface on every 60 Hz display frame.
        while (true) {
            frameTimeMs = SystemClock.elapsedRealtime()
            delay(32L)
        }
    }

    val phase = ((frameTimeMs % 24000L).toDouble() / 24000.0) * (2.0 * Math.PI)
    val breathPhase = ((frameTimeMs % 7600L).toDouble() / 7600.0) * (2.0 * Math.PI)
    val breathe = (0.78 + 0.22 * (0.5 + 0.5 * kotlin.math.sin(breathPhase))).toFloat()

    Canvas(modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val cyan = if (dark) Color(0xFF32C5F4) else Color(0xFF168FC2)
        val violet = if (dark) Color(0xFF987BFF) else Color(0xFF7866C9)
        val blue = if (dark) Color(0xFF397DFF) else Color(0xFF4A91C7)
        val teal = if (dark) Color(0xFF27D6C2) else Color(0xFF299F91)
        val glowRadius = width * 0.52f

        val upperGlow = Offset(
            width * (0.14f + 0.075f * kotlin.math.sin(phase * 0.48).toFloat()),
            height * (0.20f + 0.055f * kotlin.math.cos(phase * 0.34).toFloat())
        )
        val lowerGlow = Offset(
            width * (0.84f + 0.065f * kotlin.math.cos(phase * 0.37).toFloat()),
            height * (0.70f + 0.075f * kotlin.math.sin(phase * 0.29).toFloat())
        )
        val centerGlow = Offset(
            width * (0.48f + 0.11f * kotlin.math.sin(phase * 0.22 + 1.4).toFloat()),
            height * (0.48f + 0.13f * kotlin.math.cos(phase * 0.25 + 0.8).toFloat())
        )

        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(cyan.copy(alpha = (if (dark) 0.145f else 0.075f) * breathe), Color.Transparent),
                center = upperGlow,
                radius = glowRadius
            ),
            radius = glowRadius,
            center = upperGlow
        )
        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(violet.copy(alpha = (if (dark) 0.12f else 0.062f) * breathe), Color.Transparent),
                center = lowerGlow,
                radius = glowRadius * 0.92f
            ),
            radius = glowRadius * 0.92f,
            center = lowerGlow
        )
        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(teal.copy(alpha = if (dark) 0.052f else 0.028f), Color.Transparent),
                center = centerGlow,
                radius = glowRadius * 0.72f
            ),
            radius = glowRadius * 0.72f,
            center = centerGlow
        )

        // Deterministic particles drift on a shared uptime phase, so the constellation
        // occupies the same position when a new call/meeting surface appears.
        val points = (0 until 20).map { index ->
            val seed = index * 0.73
            val x = width * (0.07f + 0.86f * (0.5 + 0.42 * kotlin.math.sin(phase * 0.43 + seed)).toFloat())
            val y = height * (0.07f + 0.86f * (0.5 + 0.42 * kotlin.math.cos(phase * 0.32 + seed * 1.31)).toFloat())
            Offset(x, y)
        }

        // Fine, low-contrast links create depth without competing with call controls or text.
        for (index in points.indices) {
            val point = points[index]
            val next = points[(index + 1) % points.size]
            val far = points[(index + 6) % points.size]
            drawLine(
                color = blue.copy(alpha = if (dark) 0.062f else 0.034f),
                start = point,
                end = next,
                strokeWidth = 0.85.dp.toPx()
            )
            if (index % 2 == 0) {
                drawLine(
                    color = cyan.copy(alpha = if (dark) 0.032f else 0.018f),
                    start = point,
                    end = far,
                    strokeWidth = 0.65.dp.toPx()
                )
            }
        }

        points.forEachIndexed { index, point ->
            val twinkle = (0.52 + 0.48 * kotlin.math.sin(phase * 1.15 + index * 0.61)).toFloat().coerceIn(0.12f, 1f)
            val tint = when (index % 4) { 0 -> cyan; 1 -> violet; 2 -> blue; else -> teal }
            drawCircle(
                color = tint.copy(alpha = (if (dark) 0.052f else 0.026f) * twinkle),
                radius = (if (index % 5 == 0) 8.5f else 5.5f) * density,
                center = point
            )
            drawCircle(
                color = tint.copy(alpha = (if (dark) 0.24f else 0.13f) * twinkle),
                radius = (if (index % 5 == 0) 2.25f else 1.45f) * density,
                center = point
            )
        }
    }
}

/** Compact 24dp line icons matching the reference app's rounded outline icon language. */
internal object ChatWorkIcons {
    private fun line(name: String, vararg paths: String): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        paths.forEach { path ->
            builder.addPath(
                pathData = addPathNodes(path),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }
    private fun circle(cx: Int, cy: Int, r: Int) = "M${cx-r} ${cy}a${r} ${r} 0 1 0 ${2*r} 0a${r} ${r} 0 1 0 ${-2*r} 0Z"
    val Menu by lazy { line("menu", "M4 7h16M4 12h16M4 17h10") }
    val Settings by lazy { line("settings", circle(12,12,3), "M19 13.5a7.5 7.5 0 0 0 0-3l2-1.2-2-3.4-2.2 1a7.5 7.5 0 0 0-2.6-1.5L14 3h-4l-.3 2.4A7.5 7.5 0 0 0 7 6.9l-2.2-1-2 3.4 2 1.2a7.5 7.5 0 0 0 0 3l-2 1.2 2 3.4 2.2-1a7.5 7.5 0 0 0 2.7 1.5L10 21h4l.3-2.4a7.5 7.5 0 0 0 2.6-1.5l2.2 1 2-3.4z") }
    val Chat by lazy { line("chat", "M4 5.5A2.5 2.5 0 0 1 6.5 3h11A2.5 2.5 0 0 1 20 5.5v8a2.5 2.5 0 0 1-2.5 2.5H10l-5 4v-4.5a2.5 2.5 0 0 1-1-2z", "M8 8h8M8 12h5") }
    val Sparkles by lazy { line("sparkles", "m12 3 1.5 5.5L19 10l-5.5 1.5L12 17l-1.5-5.5L5 10l5.5-1.5z", "m19 16 .8 2.2L22 19l-2.2.8L19 22l-.8-2.2L16 19l2.2-.8z") }
    val Voice by lazy { line("voice", "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z", "M5 11a7 7 0 0 0 14 0M12 18v3M9 21h6") }
    val Vision by lazy { line("vision", "M2.5 12s3.5-6 9.5-6 9.5 6 9.5 6-3.5 6-9.5 6-9.5-6-9.5-6z", circle(12,12,2)) }
    val Image by lazy { line("image", "M4 5h16v14H4z", "m4 15 5-5 4 4 3-3 4 4", circle(9,9,1)) }
    val Camera by lazy { line("camera", "M4 7h3l1.5-2h7L17 7h3v12H4z", circle(12,13,3)) }
    val Photos by lazy { line("photos", "M4 5h16v14H4z", "m5 16 4-4 3 3 3-4 5 5", circle(9,9,1)) }
    val Files by lazy { line("files", "M6 3h8l4 4v14H6z", "M14 3v5h4", "M9 12h6M9 16h6") }
    val Phone by lazy { line("phone", "M7 3h10a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M10 18h4") }
    val Live by lazy { line("live", "M4 8a8 8 0 0 1 16 0", "M7 11a5 5 0 0 1 10 0", "M10 14a2 2 0 0 1 4 0", "M12 16v5") }
    val Tools by lazy { line("tools", "m14 7 3-3 3 3-3 3M4 20l8-8M5 5l5 5M4 4l5 5M14 14l6 6") }
    val Models by lazy { line("models", "M4 5h16v14H4z", "M8 9h8M8 13h5M8 16h3") }
    val Download by lazy { line("download", "M12 3v12", "m7 10 5 5 5-5", "M4 19v2h16v-2") }
    val Api by lazy { line("api", "M4 7h16M4 12h16M4 17h16", "M8 4v6M16 14v6") }
    val ApiKey by lazy { line("api-key", circle(8,9,4), "M12 9h9v3h-3v3h-3v-3h-3") }
    val Shield by lazy { line("shield", "M12 3 5 6v5c0 4.5 3 8 7 10 4-2 7-5.5 7-10V6z", "m9 12 2 2 4-4") }
    val Agent by lazy { line("agent", circle(12,8,3), "M5 20a7 7 0 0 1 14 0", "M19 5v4M17 7h4") }
    val History by lazy { line("history", "M3 12a9 9 0 1 0 2.7-6.4L3 8", "M3 3v5h5", "M12 7v5l3 2") }
    val Plus by lazy { line("plus", "M12 5v14M5 12h14") }
    val Send by lazy { line("send", "M12 19V5M5.5 11.5 12 5l6.5 6.5") }
    val AudioLines by lazy { line("audio-lines", "M2 10v4", "M6 7v10", "M10 4v16", "M14 7v10", "M18 9v6", "M22 11v2") }
    val Chevron by lazy { line("chevron", "m9 18 6-6-6-6") }
    val Close by lazy { line("close", "M6 6l12 12M18 6 6 18") }
    val More by lazy { line("more", circle(5,12,1), circle(12,12,1), circle(19,12,1)) }
}

@Composable
internal fun ChatWorkComposer(
    value: String,
    onValueChange: (String) -> Unit,
    onAttach: () -> Unit,
    onSend: () -> Unit,
    onCall: () -> Unit,
    onMic: ((String) -> Unit) -> Unit,
    onStopMic: () -> Unit,
    onCancelMic: () -> Unit,
    isRecording: Boolean,
    isAiRunning: Boolean,
    onStopAi: () -> Unit,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val surface = if (dark) Color(0xFF171A1F) else Color.White
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF777870)
    val border = if (dark) Color(0xFF303640) else Color(0xFFDADAD4)
    val sendTint by animateColorAsState(if (value.isBlank()) muted.copy(alpha = 0.42f) else Color(0xFFE4572E), label = "composer-send")
    var fieldValue by remember { mutableStateOf(TextFieldValue(value)) }
    LaunchedEffect(value) {
        if (fieldValue.text != value) {
            val cursor = fieldValue.selection.start.coerceIn(0, value.length)
            fieldValue = TextFieldValue(value, selection = TextRange(cursor))
        }
    }
    val insertVoiceText: (String) -> Unit = { spoken ->
        if (spoken.isNotBlank()) {
            val start = fieldValue.selection.min.coerceIn(0, fieldValue.text.length)
            val end = fieldValue.selection.max.coerceIn(start, fieldValue.text.length)
            val separatorBefore = if (start > 0 && !fieldValue.text[start - 1].isWhitespace()) " " else ""
            val separatorAfter = if (end < fieldValue.text.length && !fieldValue.text[end].isWhitespace()) " " else ""
            val inserted = separatorBefore + spoken.trim() + separatorAfter
            val updated = fieldValue.text.replaceRange(start, end, inserted)
            val cursor = start + inserted.length
            fieldValue = TextFieldValue(updated, selection = TextRange(cursor))
            onValueChange(updated)
        }
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val textWidth = with(density) { (maxWidth - 44.dp - 44.dp - 40.dp - 48.dp).coerceAtLeast(40.dp).roundToPx() }
        val expanded = value.contains('\n') || textMeasurer.measure(
            text = AnnotatedString(value),
            style = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 22.sp),
            constraints = Constraints(maxWidth = textWidth),
        ).lineCount > 1

        val attachControl: @Composable () -> Unit = {
            Box(
                Modifier.size(44.dp).clickable(role = Role.Button, onClick = { if (isRecording) onCancelMic() else onAttach() }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (isRecording) ChatWorkIcons.Close else ChatWorkIcons.Plus,
                    if (isRecording) "Cancel voice recording" else "Photo, video, file and audio attachments",
                    tint = ink, modifier = Modifier.size(27.dp))
            }
        }
        // Keep the BasicTextField as the same Layout child in both compact and
        // expanded states. Only its measured position changes; focus/IME are retained.
        val draftField: @Composable () -> Unit = {
            Box(Modifier.padding(horizontal = 3.dp), contentAlignment = Alignment.CenterStart) {
                if (isRecording) {
                    ChatWorkVoiceWaveform(dark = dark, modifier = Modifier.fillMaxWidth().height(42.dp))
                } else {
                    BasicTextField(
                        value = fieldValue,
                        onValueChange = { fieldValue = it; onValueChange(it.text) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp, max = 132.dp)
                            .wrapContentHeight(Alignment.CenterVertically),
                        textStyle = TextStyle(color = ink, fontSize = 16.sp, lineHeight = 22.sp),
                        cursorBrush = SolidColor(ink),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                        maxLines = 6,
                        decorationBox = { innerTextField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (fieldValue.text.isEmpty()) {
                                    Text("Message JARVIS…", color = muted, fontSize = 16.sp)
                                }
                                innerTextField()
                            }
                        }
                    )
                }
            }
        }
        val micControl: @Composable () -> Unit = {
            Box(
                Modifier.size(40.dp).clickable(role = Role.Button, onClick = { if (isRecording) onStopMic() else onMic(insertVoiceText) }),
                contentAlignment = Alignment.Center,
            ) {
                if (isRecording) {
                    Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFE5484D)))
                } else {
                    Icon(ChatWorkIcons.Voice, "Start Google voice typing", tint = ink, modifier = Modifier.size(25.dp))
                }
            }
        }
        val sendControl: @Composable () -> Unit = {
            val emptyComposer = value.isBlank() && !isRecording
            val showAiStop = isAiRunning && !isRecording
            Box(
                Modifier.size(44.dp).clip(CircleShape)
                    .background(
                        when {
                            showAiStop -> Color(0xFFD94A43)
                            emptyComposer -> Color(0xFF0A84FF)
                            else -> sendTint
                        }
                    )
                    .clickable(role = Role.Button, onClick = {
                        when {
                            showAiStop -> onStopAi()
                            isRecording -> onStopMic()
                            emptyComposer -> onCall()
                            else -> onSend()
                        }
                    }),
                contentAlignment = Alignment.Center,
            ) {
                if (showAiStop) {
                    Text("■", color = Color.White, fontSize = 20.sp, lineHeight = 20.sp)
                } else {
                    Icon(
                        if (emptyComposer) ChatWorkIcons.AudioLines else ChatWorkIcons.Send,
                        if (emptyComposer) "Start AI voice call" else if (isRecording) "Stop voice recognition" else "Send message",
                        tint = Color.White,
                        modifier = Modifier.size(25.dp),
                    )
                }
            }
        }

        // A single Layout owns the text field for its entire lifetime. When the
        // draft wraps, only measurement/placement changes; the IME is never
        // dismissed and the field is not detached/recreated.
        Column(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(if (expanded) 24.dp else 30.dp))
                .background(surface)
                .border(1.dp, border, RoundedCornerShape(if (expanded) 24.dp else 30.dp))
                .padding(horizontal = 7.dp, vertical = 6.dp)
                .animateContentSize(),
        ) {
            Layout(
                content = {
                    draftField()
                    attachControl()
                    micControl()
                    sendControl()
                }
            ) { measurables, constraints ->
                val maxW = constraints.maxWidth
                val attach = measurables[1].measure(Constraints.fixed(44.dp.roundToPx(), 44.dp.roundToPx()))
                val mic = measurables[2].measure(Constraints.fixed(40.dp.roundToPx(), 40.dp.roundToPx()))
                val send = measurables[3].measure(Constraints.fixed(44.dp.roundToPx(), 44.dp.roundToPx()))
                // Expanded mode has no leading attachment control on the text row,
                // so the field must reclaim the entire left-side space instead of
                // preserving the compact-row attachment gutter.
                val fieldWidth = if (expanded) {
                    maxW.coerceAtLeast(40.dp.roundToPx())
                } else {
                    (maxW - attach.width - mic.width - send.width).coerceAtLeast(40.dp.roundToPx())
                }
                val field = measurables[0].measure(
                    Constraints(
                        minWidth = fieldWidth,
                        maxWidth = fieldWidth,
                        minHeight = 40.dp.roundToPx(),
                        maxHeight = 132.dp.roundToPx()
                    )
                )
                val contentHeight = if (expanded) field.height + 44.dp.roundToPx() else maxOf(44.dp.roundToPx(), field.height)
                layout(maxW, contentHeight) {
                    if (expanded) {
                        field.place(0, 0)
                        attach.place(0, field.height)
                        mic.place(maxW - send.width - mic.width, field.height + 2.dp.roundToPx())
                        send.place(maxW - send.width, field.height)
                    } else {
                        attach.place(0, (contentHeight - attach.height) / 2)
                        field.place(attach.width, (contentHeight - field.height) / 2)
                        mic.place(maxW - send.width - mic.width, (contentHeight - mic.height) / 2)
                        send.place(maxW - send.width, (contentHeight - send.height) / 2)
                    }
                }
            }
        }
    }
}


@Composable
private fun ChatWorkVoiceWaveform(dark: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "voice-wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(animation = tween(720, easing = FastOutSlowInEasing), repeatMode = RepeatMode.Restart),
        label = "voice-wave-phase",
    )
    Canvas(modifier) {
        val count =  thirtyBars
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.dp.toPx())
        val mid = size.height / 2f
        for (i in 0 until count) {
            val envelope = 0.18f + 0.82f * kotlin.math.abs(kotlin.math.sin(phase + i * 0.42f))
            val height = (size.height * envelope * (0.35f + 0.65f * kotlin.math.abs(kotlin.math.sin(i * 0.19f)))).coerceAtLeast(4.dp.toPx())
            val left = i * (barWidth + gap)
            drawRoundRect(
                color = if (dark) Color(0xFFB8C2D1) else Color(0xFF555B66),
                topLeft = Offset(left, mid - height / 2f),
                size = androidx.compose.ui.geometry.Size(barWidth, height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

private const val thirtyBars = 30

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkModelSheet(
    entries: List<JarvisApiStore.Entry>,
    selectedId: String?,
    dark: Boolean,
    onSelect: (JarvisApiStore.Entry) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val bg = if (dark) Color(0xFF171A1F) else Color.White
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF66675F)
    val line = if (dark) Color(0xFF2A2F37) else Color(0xFFE3E3DE)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = bg,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(CircleShape).background(line)) },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("AI model", color = ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text("Choose the first API in ChatWork's saved fallback order.", color = muted, fontSize = 13.sp)
            if (entries.isEmpty()) {
                Text("No cloud API is configured yet. Add Gemini, Groq, Cloudflare or another provider in AI API Manager.", color = muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 12.dp))
            } else {
                entries.forEachIndexed { index, entry ->
                    val selected = entry.id == selectedId
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(if (selected) (if (dark) Color(0xFF30231F) else Color(0xFFFCEDE7)) else bg)
                            .border(1.dp, if (selected) Color(0xFFE4572E) else line, RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { onSelect(entry) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.provider.label, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(entry.model, color = muted, fontSize = 12.sp)
                        }
                        if (selected) Text("Active", color = Color(0xFFE4572E), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        else Text(if (index == 0) "Primary" else "Use first", color = muted, fontSize = 11.sp)
                    }
                }
            }
            OutlinedButton(onClick = onManage, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Icon(ChatWorkIcons.Models, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Manage APIs and models")
            }
        }
    }
}

@Composable
internal fun ChatWorkDrawerRow(
    label: String,
    icon: ImageVector,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    // Use one full-width touch target instead of NavigationDrawerItem's
    // internally constrained row so taps on both label and icon always dispatch.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(18.dp))
        Text(
            label,
            color = ink,
            fontSize = 14.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkHistorySheet(
    turns: List<JarvisConversationMemory.Turn>,
    dark: Boolean,
    onDismiss: () -> Unit,
) {
    val surface = if (dark) Color(0xFF171A1F) else Color.White
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF5F605A)
    val line = if (dark) Color(0xFF2A2F37) else Color(0xFFE3E3DE)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = surface,
        dragHandle = { Box(Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp).clip(CircleShape).background(line)) },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Text("Conversation history", color = ink, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text("Recent saved turns on this device", color = muted, fontSize = 13.sp, modifier = Modifier.padding(top = 3.dp, bottom = 14.dp))
            if (turns.isEmpty()) {
                Text("No saved conversations yet. Completed replies appear here when Conversation Memory is enabled.", color = muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 22.dp))
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 540.dp),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(turns.asReversed()) { turn ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                .background(if (dark) Color(0xFF20252D) else Color(0xFFF2F2EF))
                                .border(1.dp, line, RoundedCornerShape(15.dp))
                                .padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text("YOU", color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                            Text(turn.user, color = ink, fontSize = 14.sp, maxLines = 3)
                            HorizontalDivider(color = line)
                            Text("JARVIS", color = Color(0xFFE4572E), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                            Text(turn.assistant, color = ink, fontSize = 13.sp, maxLines = 5)
                        }
                    }
                }
            }
        }
    }
}


/** First-run/empty conversation welcome panel. */
@Composable
internal fun ChatWorkWelcome(
    dark: Boolean,
    profileName: String,
    onSuggestion: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ink = if (dark) Color(0xFFF3F5FA) else Color(0xFF20232A)
    val muted = if (dark) Color(0xFFADB7C6) else Color(0xFF686D78)
    val context = androidx.compose.ui.platform.LocalContext.current
    var hour by remember { mutableStateOf(Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata")).get(Calendar.HOUR_OF_DAY)) }
    var festivalRefresh by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        ChatWorkFestivalCalendar.ensureCurrentYear(context)
        while (true) {
            delay(60_000L)
            val indiaCalendar = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"))
            hour = indiaCalendar.get(Calendar.HOUR_OF_DAY)
            festivalRefresh++
        }
    }
    val indiaToday = remember(festivalRefresh) {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        }.format(java.util.Date())
    }
    val festivalNames = remember(indiaToday, festivalRefresh) {
        val rows = ChatWorkFestivalCalendar.cached(context)
        buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                if (row.optString("date") == indiaToday) {
                    row.optString("name").trim().takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.distinct().joinToString(" · ")
    }
    val greeting = when (hour) {
        in 5..11 -> "Good Morning"
        in 12..16 -> "Good Afternoon"
        in 17..20 -> "Good Evening"
        else -> "Good Night"
    }
    val welcomeTitle = if (festivalNames.isNotBlank()) "Happy $festivalNames" else greeting
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AndroidView(
            factory = { context ->
                LottieAnimationView(context).apply {
                    setAnimation("AI_Chatwork_Jarvis_3D_GIF_v5.json")
                    repeatCount = com.airbnb.lottie.LottieDrawable.INFINITE
                    playAnimation()
                }
            },
            update = { view -> if (!view.isAnimating) view.playAnimation() },
            modifier = Modifier.size(112.dp)
        )
        Spacer(Modifier.height(17.dp))
        Text(welcomeTitle, color = ink, fontSize = 29.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        if (profileName.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(profileName.trim(), color = muted, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(7.dp))
        Text("How can I help you today?", color = muted, fontSize = 16.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatWorkAttachmentSheet(
    dark: Boolean,
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
) {
    val surface = if (dark) Color(0xFF171A1F) else Color(0xFFFFFFFF)
    val ink = if (dark) Color(0xFFECEEF2) else Color(0xFF171816)
    val muted = if (dark) Color(0xFF9BA3AF) else Color(0xFF777870)
    val outline = if (dark) Color(0xFF303640) else Color(0xFFE5E3DE)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = surface,
        contentColor = ink,
        dragHandle = {
            Box(
                Modifier.padding(vertical = 10.dp).size(36.dp, 4.dp)
                    .clip(CircleShape).background(outline)
            )
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 30.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            listOf(
                Triple(ChatWorkIcons.Camera, "Camera", Color(0xFFF16B8A)) to onCamera,
                Triple(ChatWorkIcons.Photos, "Photos", Color(0xFF9B6BEE)) to onPhotos,
                Triple(ChatWorkIcons.Files, "Files", Color(0xFF3999E8)) to onFiles,
            ).forEach { (option, action) ->
                val (icon, label, accent) = option
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                        .background(if (dark) Color(0xFF20252D) else Color(0xFFF4F5F7))
                        .border(1.dp, outline, RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button, onClick = action)
                        .padding(vertical = 15.dp, horizontal = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Box(
                        Modifier.size(54.dp).clip(RoundedCornerShape(17.dp))
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    listOf(accent.copy(alpha = .95f), accent.copy(alpha = .68f))
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(27.dp))
                    }
                    Text(label, color = muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

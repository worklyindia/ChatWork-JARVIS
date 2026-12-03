package com.worklyindia.aivoice

import android.content.Context
import android.widget.FrameLayout
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.ComposeView
import io.github.sceneview.SceneView
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelInstance
import io.github.sceneview.rememberModelLoader
import kotlin.math.min

/** Filament renderer with real ARKit emotion morphs and word-aligned Oculus visemes. */
internal class Jarvis3DAvatarView(context: Context) : FrameLayout(context) {
    private val composeView = ComposeView(context)
    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }
    private val currentMode = mutableStateOf(Mode.IDLE)
    private val currentEmotion = mutableStateOf(JarvisEmotionEngine.Emotion.NEUTRAL)
    private val currentSpeechTimeline = mutableStateOf<JarvisSpeechTimeline?>(null)
    private val speechStartNanos = mutableStateOf(0L)

    init {
        composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        addView(composeView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        composeView.setContent {
            JarvisFemaleAvatarScene(
                mode = currentMode.value,
                emotion = currentEmotion.value,
                speechTimeline = currentSpeechTimeline.value,
                speechStartNanos = speechStartNanos.value
            )
        }
    }

    fun setMode(next: Mode) {
        if (currentMode.value != next) currentMode.value = next
        if (next != Mode.SPEAKING) stopSpeech()
    }

    fun setEmotion(next: JarvisEmotionEngine.Emotion) {
        if (currentEmotion.value != next) currentEmotion.value = next
    }

    fun startSpeech(timeline: JarvisSpeechTimeline) {
        currentSpeechTimeline.value = timeline
        speechStartNanos.value = System.nanoTime()
        currentMode.value = Mode.SPEAKING
    }

    fun stopSpeech() {
        currentSpeechTimeline.value = null
        speechStartNanos.value = 0L
    }
}

@Composable
private fun JarvisFemaleAvatarScene(
    mode: Jarvis3DAvatarView.Mode,
    emotion: JarvisEmotionEngine.Emotion,
    speechTimeline: JarvisSpeechTimeline?,
    speechStartNanos: Long
) {
    val cyan = when (emotion) {
        JarvisEmotionEngine.Emotion.HAPPY -> Color(0xFF68F0B0)
        JarvisEmotionEngine.Emotion.SAD -> Color(0xFF80B8FF)
        JarvisEmotionEngine.Emotion.ANGRY -> Color(0xFFFF8A75)
        JarvisEmotionEngine.Emotion.FRUSTRATED -> Color(0xFFFFC078)
        JarvisEmotionEngine.Emotion.SURPRISED -> Color(0xFFFFE078)
        JarvisEmotionEngine.Emotion.AFFECTIONATE -> Color(0xFFFF91C8)
        JarvisEmotionEngine.Emotion.PLAYFUL -> Color(0xFFB69CFF)
        JarvisEmotionEngine.Emotion.SHY -> Color(0xFFFFB4D2)
        JarvisEmotionEngine.Emotion.LAUGHING -> Color(0xFFFFE078)
        JarvisEmotionEngine.Emotion.NEUTRAL -> Color(0xFF49E8FF)
    }
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val modelInstance = rememberModelInstance(modelLoader, "models/jarvis-female.glb")
    val faceDriver = remember(modelInstance) { modelInstance?.let { JarvisFacialMorphDriver(it) } }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SceneView(
            modifier = Modifier.fillMaxSize(),
            engine = engine,
            modelLoader = modelLoader,
            onFrame = { frameTimeNanos ->
                val elapsedMs = if (speechStartNanos > 0L) {
                    (frameTimeNanos - speechStartNanos).coerceAtLeast(0L) / 1_000_000L
                } else -1L
                val mouthWeights = if (mode == Jarvis3DAvatarView.Mode.SPEAKING && speechTimeline != null) {
                    speechTimeline.weightsAt(elapsedMs)
                } else emptyMap()
                faceDriver?.update(mode, emotion, mouthWeights, frameTimeNanos)
            }
        ) {
            modelInstance?.let { instance ->
                ModelNode(modelInstance = instance, scaleToUnits = 1.55f, autoAnimate = true)
            }
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val side = min(size.width, size.height)
            val radius = side * 0.43f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = cyan.copy(alpha = if (mode == Jarvis3DAvatarView.Mode.LISTENING) 0.48f else 0.25f),
                radius = radius,
                center = center,
                style = Stroke(width = 1.4.dp.toPx())
            )
            drawArc(
                color = cyan.copy(alpha = 0.78f),
                startAngle = -90f,
                sweepAngle = when (mode) {
                    Jarvis3DAvatarView.Mode.THINKING -> 245f
                    Jarvis3DAvatarView.Mode.SPEAKING -> 305f
                    Jarvis3DAvatarView.Mode.LISTENING -> 180f
                    Jarvis3DAvatarView.Mode.IDLE -> 115f
                },
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                style = Stroke(width = 2.2.dp.toPx())
            )
            for (line in 1..16) {
                val y = size.height * line / 17f
                drawLine(
                    color = cyan.copy(alpha = 0.045f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 0.7.dp.toPx()
                )
            }
        }

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = when (mode) {
                    Jarvis3DAvatarView.Mode.IDLE -> "JARVIS · STANDBY"
                    Jarvis3DAvatarView.Mode.LISTENING -> "JARVIS · LISTENING"
                    Jarvis3DAvatarView.Mode.THINKING -> "JARVIS · PROCESSING"
                    Jarvis3DAvatarView.Mode.SPEAKING -> "JARVIS · SPEAKING"
                } + " · " + emotion.label,
                color = cyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp
            )
            Text(
                text = "LISA · FEMALE HOLOGRAPHIC AI AVATAR",
                color = Color(0xFF9DB1CC),
                fontSize = 8.sp
            )
        }
    }
}

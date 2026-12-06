package com.worklyindia.aivoice

import android.util.Log
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech as MediaPipeTextToSpeech
import com.google.android.filament.RenderableManager
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.model.engine
import io.github.sceneview.model.model
import io.github.sceneview.model.renderableEntities
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Word window shared by live captions and speech timing. */
internal data class JarvisCaptionCue(val text: String, val startMs: Float, val endMs: Float)

/** Word-aligned viseme schedule built from the exact offline TTS WAV being played. */
internal class JarvisSpeechTimeline private constructor(
    private val cues: List<VisemeCue>,
    private val words: List<JarvisCaptionCue>,
    val durationMs: Long
) {
    private data class VisemeCue(val name: String, val startMs: Float, val endMs: Float)

    /** Returns a typewriter-style prefix for only the word being spoken right now. */
    fun captionAt(positionMs: Long): String? {
        val time = positionMs.toFloat()
        if (words.isEmpty()) return null
        // Keep the last spoken words visible through natural gaps between words.
        val activeIndex = words.indexOfFirst { time >= it.startMs && time < it.endMs }
        val index = if (activeIndex >= 0) activeIndex else words.indexOfLast { it.endMs <= time }
        if (index < 0) return null
        val activeWord = words[index]
        val isSpeakingWord = activeIndex >= 0
        val duration = (activeWord.endMs - activeWord.startMs).coerceAtLeast(1f)
        val progress = if (isSpeakingWord) ((time - activeWord.startMs) / duration).coerceIn(0f, 1f) else 1f
        val visibleChars = kotlin.math.ceil(activeWord.text.length * progress).toInt().coerceIn(1, activeWord.text.length)

        // Reveal from left to right and keep a rolling sentence-sized line.
        var lineStart = index
        var lineLength = activeWord.text.length
        while (lineStart > 0 && index - lineStart < 9) {
            val previous = words[lineStart - 1]
            if (previous.text.lastOrNull()?.let { it in ".!?।…" } == true) break
            val nextLength = lineLength + previous.text.length + 1
            if (nextLength > 54) break
            lineLength = nextLength
            lineStart--
        }
        val completedWords = words.subList(lineStart, index).map { it.text }
        return (completedWords + activeWord.text.take(visibleChars)).joinToString(" ")
    }

    fun weightsAt(positionMs: Long): Map<String, Float> {
        if (positionMs < 0L || positionMs >= durationMs) return emptyMap()
        val result = LinkedHashMap<String, Float>()
        val time = positionMs.toFloat()
        for (cue in cues) {
            if (time < cue.startMs || time > cue.endMs) continue
            val length = (cue.endMs - cue.startMs).coerceAtLeast(1f)
            val fade = min(24f, length * 0.28f).coerceAtLeast(1f)
            val fadeIn = ((time - cue.startMs) / fade).coerceIn(0f, 1f)
            val fadeOut = ((cue.endMs - time) / fade).coerceIn(0f, 1f)
            val envelope = min(fadeIn, fadeOut)
            result[cue.name] = max(result[cue.name] ?: 0f, envelope * envelope * (3f - 2f * envelope))
        }
        return result
    }

    companion object {
        private const val TAG = "JarvisLipSync"

        fun fromWav(text: String, wavFile: File): JarvisSpeechTimeline {
            require(text.isNotBlank()) { "Lip-sync text is empty." }
            val pcm = readMonoPcm16Wav(wavFile)
            val durationMs = (pcm.samples.size * 1000L / pcm.sampleRate).coerceAtLeast(1L)
            val alignedWords = runCatching {
                MediaPipeTextToSpeech.computeWordTimestamps(text, pcm.samples, pcm.sampleRate)
            }.onFailure {
                Log.w(TAG, "MediaPipe word alignment unavailable; using text-timing fallback.", it)
            }.getOrNull().orEmpty()
            val words = if (alignedWords.isNotEmpty()) {
                alignedWords.mapNotNull { word ->
                    val start = word.startChar.coerceIn(0, text.length)
                    val end = word.endChar.coerceIn(start, text.length)
                    if (end <= start || word.endSec <= word.startSec) null
                    else JarvisCaptionCue(text.substring(start, end), word.startSec * 1000f, word.endSec * 1000f)
                }
            } else fallbackJarvisCaptionCues(text, durationMs)

            val cues = ArrayList<VisemeCue>()
            for (word in words) {
                val visemes = visemesForWord(word.text)
                if (visemes.isEmpty()) continue
                val weights = visemes.map { if (it in setOf("viseme_aa", "viseme_E", "viseme_I", "viseme_O", "viseme_U")) 1.35f else 1f }
                val totalWeight = weights.sum().coerceAtLeast(1f)
                var cursor = word.startMs.coerceIn(0f, durationMs.toFloat())
                val end = word.endMs.coerceIn(cursor, durationMs.toFloat())
                val available = (end - cursor).coerceAtLeast(1f)
                for (index in visemes.indices) {
                    val next = if (index == visemes.lastIndex) end
                    else min(end, cursor + available * weights[index] / totalWeight)
                    cues += VisemeCue(visemes[index], cursor, max(cursor + 1f, next))
                    cursor = next
                }
            }
            return JarvisSpeechTimeline(cues, words, durationMs)
        }

        private data class Pcm(val samples: FloatArray, val sampleRate: Int)

        private fun readMonoPcm16Wav(file: File): Pcm {
            require(file.isFile && file.length() > 44L) { "Generated speech WAV is missing or empty." }
            RandomAccessFile(file, "r").use { wav ->
                fun ascii(count: Int): String = ByteArray(count).also { wav.readFully(it) }.toString(Charsets.US_ASCII)
                fun intLe(): Int = Integer.reverseBytes(wav.readInt())
                fun shortLe(): Int = java.lang.Short.reverseBytes(wav.readShort()).toInt() and 0xffff
                require(ascii(4) == "RIFF") { "Lip-sync expects a RIFF WAV file." }
                intLe()
                require(ascii(4) == "WAVE") { "Generated audio is not a WAV file." }
                var channels = 0
                var sampleRate = 0
                var bitsPerSample = 0
                var audioFormat = 0
                var data = ByteArray(0)
                while (wav.filePointer + 8L <= wav.length()) {
                    val chunkId = ascii(4)
                    val chunkSize = intLe().toLong() and 0xffffffffL
                    require(chunkSize <= wav.length() - wav.filePointer) { "WAV chunk exceeds file size." }
                    when (chunkId) {
                        "fmt " -> {
                            audioFormat = shortLe()
                            channels = shortLe()
                            sampleRate = intLe()
                            intLe()
                            shortLe()
                            bitsPerSample = shortLe()
                            val remaining = chunkSize - 16L
                            if (remaining > 0L) wav.seek(wav.filePointer + remaining)
                        }
                        "data" -> {
                            require(chunkSize <= Int.MAX_VALUE) { "Generated WAV is too large for lip-sync." }
                            data = ByteArray(chunkSize.toInt())
                            wav.readFully(data)
                            break
                        }
                        else -> wav.seek(wav.filePointer + chunkSize)
                    }
                    if (chunkSize % 2L == 1L && wav.filePointer < wav.length()) wav.seek(wav.filePointer + 1L)
                }
                require(audioFormat == 1 && bitsPerSample == 16 && channels in 1..2 && sampleRate > 0) {
                    "Lip-sync supports 16-bit PCM mono/stereo WAV files only."
                }
                val bytesPerFrame = channels * 2
                val frameCount = data.size / bytesPerFrame
                val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                val samples = FloatArray(frameCount)
                for (frame in 0 until frameCount) {
                    var sum = 0f
                    repeat(channels) { sum += buffer.short.toFloat() / 32768f }
                    samples[frame] = sum / channels
                }
                require(samples.isNotEmpty()) { "Generated WAV contains no PCM samples." }
                return Pcm(samples, sampleRate)
            }
        }

        private fun fallbackJarvisCaptionCues(text: String, durationMs: Long): List<JarvisCaptionCue> {
            val matches = Regex("\\S+").findAll(text).toList()
            if (matches.isEmpty()) return emptyList()
            val total = matches.sumOf { it.value.length }.coerceAtLeast(1)
            var cursor = 0f
            return matches.mapIndexed { index, match ->
                val end = if (index == matches.lastIndex) durationMs.toFloat()
                else cursor + durationMs.toFloat() * match.value.length / total
                JarvisCaptionCue(match.value, cursor, end).also { cursor = end }
            }
        }

        /** Map Latin, Hindi and Gujarati spelling groups to Oculus viseme groups. */
        private fun visemesForWord(raw: String): List<String> {
            val word = raw.lowercase()
            val result = ArrayList<String>()
            var i = 0
            while (i < word.length) {
                val c = word[i]
                val pair = if (i + 1 < word.length) word.substring(i, i + 2) else ""
                val digraph = when (pair) {
                    "th" -> "viseme_TH"
                    "ch", "sh", "zh" -> "viseme_CH"
                    "ph" -> "viseme_FF"
                    "ng" -> "viseme_kk"
                    else -> null
                }
                if (digraph != null) {
                    result += digraph
                    i += 2
                    continue
                }
                val viseme = when {
                    c in "pbmપબમ" -> "viseme_PP"
                    c in "fvફવ" -> "viseme_FF"
                    c in "tdટડતદથધઠઢतदथधटडठढ" -> "viseme_DD"
                    c in "ckgqકખગઘઙकखगघङ" -> "viseme_kk"
                    c in "jsચછજઝचछजझ" -> "viseme_CH"
                    c in "szxસશષહसशषह" -> "viseme_SS"
                    c in "nlણનઞલनणञल" -> "viseme_nn"
                    c == 'r' || c == 'ર' || c == 'र' -> "viseme_RR"
                    c in "aઅઆાअआ" -> "viseme_aa"
                    c in "eએઐેૈएऐ" -> "viseme_E"
                    c in "iyઇઈિीइई" -> "viseme_I"
                    c in "oઓઔોૌओऔ" -> "viseme_O"
                    c in "uwઉઊુૂउऊ" -> "viseme_U"
                    else -> null
                }
                if (viseme != null) result += viseme
                else if (c.isLetter() && c.code < 0x0900) result += "viseme_aa"
                i++
            }
            return result.ifEmpty { listOf("viseme_aa") }
        }
    }
}

/** Applies ARKit expressions and Oculus speech visemes to the actual GLB morph targets. */
internal class JarvisFacialMorphDriver(modelInstance: ModelInstance) {
    private data class Binding(val instance: Int, val names: List<String>)
    private val renderableManager: RenderableManager = modelInstance.engine.renderableManager
    private val bindings: List<Binding> = modelInstance.renderableEntities.mapNotNull { entity ->
        val instance = renderableManager.getInstance(entity)
        val count = renderableManager.getMorphTargetCount(instance)
        if (count <= 0) null else Binding(instance, modelInstance.model.getMorphTargetNames(entity).take(count))
    }
    private val hasOculusVisemes = bindings.any { it.names.contains("viseme_aa") }

    init {
        if (bindings.isEmpty()) Log.w("JarvisFace", "Female GLB loaded without morph targets.")
        else Log.i("JarvisFace", "Bound ${bindings.sumOf { it.names.size }} facial morph targets.")
    }

    fun update(mode: JarvisDuixAvatarView.Mode, emotion: JarvisEmotionEngine.Emotion,
               speechWeights: Map<String, Float>, frameTimeNanos: Long) {
        if (bindings.isEmpty()) return
        val values = emotionWeights(emotion).toMutableMap()
        when (mode) {
            JarvisDuixAvatarView.Mode.LISTENING -> {
                values["browInnerUp"] = max(values["browInnerUp"] ?: 0f, 0.18f)
                values["eyeWideLeft"] = max(values["eyeWideLeft"] ?: 0f, 0.12f)
                values["eyeWideRight"] = max(values["eyeWideRight"] ?: 0f, 0.12f)
            }
            JarvisDuixAvatarView.Mode.THINKING -> {
                values["browInnerUp"] = max(values["browInnerUp"] ?: 0f, 0.22f)
                values["eyeLookUpLeft"] = 0.18f
                values["eyeLookUpRight"] = 0.18f
            }
            else -> Unit
        }
        val seconds = frameTimeNanos / 1_000_000_000f
        val period = if (emotion == JarvisEmotionEngine.Emotion.SHY) 3.6f else 5.2f
        val phase = seconds % period
        val blink = if (phase < 0.17f) sin((phase / 0.17f) * PI).toFloat() else 0f
        values["eyeBlinkLeft"] = max(values["eyeBlinkLeft"] ?: 0f, blink)
        values["eyeBlinkRight"] = max(values["eyeBlinkRight"] ?: 0f, blink)
        speechWeights.forEach { (viseme, weight) ->
            if (hasOculusVisemes) values[viseme] = max(values[viseme] ?: 0f, weight)
            else applyArkitVisemeFallback(values, viseme, weight)
        }
        for (binding in bindings) {
            val weights = FloatArray(binding.names.size) { index ->
                (values[binding.names[index]] ?: 0f).coerceIn(0f, 1f)
            }
            renderableManager.setMorphWeights(binding.instance, weights, 0)
        }
    }

    private fun emotionWeights(emotion: JarvisEmotionEngine.Emotion): Map<String, Float> = when (emotion) {
        JarvisEmotionEngine.Emotion.HAPPY -> mapOf("mouthSmileLeft" to 0.78f, "mouthSmileRight" to 0.78f,
            "cheekSquintLeft" to 0.38f, "cheekSquintRight" to 0.38f, "eyeSquintLeft" to 0.16f, "eyeSquintRight" to 0.16f)
        JarvisEmotionEngine.Emotion.SAD -> mapOf("mouthFrownLeft" to 0.62f, "mouthFrownRight" to 0.62f,
            "browInnerUp" to 0.5f, "browDownLeft" to 0.16f, "browDownRight" to 0.16f)
        JarvisEmotionEngine.Emotion.ANGRY -> mapOf("browDownLeft" to 0.68f, "browDownRight" to 0.68f,
            "eyeSquintLeft" to 0.4f, "eyeSquintRight" to 0.4f, "mouthPressLeft" to 0.35f, "mouthPressRight" to 0.35f)
        JarvisEmotionEngine.Emotion.FRUSTRATED -> mapOf("browDownLeft" to 0.25f, "browDownRight" to 0.25f,
            "browInnerUp" to 0.3f, "mouthFrownLeft" to 0.25f, "mouthFrownRight" to 0.25f)
        JarvisEmotionEngine.Emotion.SURPRISED -> mapOf("eyeWideLeft" to 0.78f, "eyeWideRight" to 0.78f,
            "browInnerUp" to 0.78f, "jawOpen" to 0.48f, "mouthFunnel" to 0.15f)
        JarvisEmotionEngine.Emotion.AFFECTIONATE -> mapOf("mouthSmileLeft" to 0.38f, "mouthSmileRight" to 0.38f,
            "cheekSquintLeft" to 0.2f, "cheekSquintRight" to 0.2f)
        JarvisEmotionEngine.Emotion.PLAYFUL -> mapOf("mouthSmileLeft" to 0.5f, "mouthSmileRight" to 0.32f,
            "browOuterUpLeft" to 0.34f, "eyeSquintRight" to 0.2f)
        JarvisEmotionEngine.Emotion.SHY -> mapOf("mouthSmileLeft" to 0.2f, "mouthSmileRight" to 0.2f,
            "eyeLookDownLeft" to 0.42f, "eyeLookDownRight" to 0.42f, "cheekSquintLeft" to 0.24f, "cheekSquintRight" to 0.24f)
        JarvisEmotionEngine.Emotion.LAUGHING -> mapOf("mouthSmileLeft" to 0.9f, "mouthSmileRight" to 0.9f,
            "jawOpen" to 0.32f, "cheekSquintLeft" to 0.58f, "cheekSquintRight" to 0.58f,
            "eyeSquintLeft" to 0.5f, "eyeSquintRight" to 0.5f)
        JarvisEmotionEngine.Emotion.NEUTRAL -> emptyMap()
    }

    private fun applyArkitVisemeFallback(values: MutableMap<String, Float>, viseme: String, weight: Float) {
        fun set(name: String, factor: Float = 1f) {
            values[name] = max(values[name] ?: 0f, (weight * factor).coerceIn(0f, 1f))
        }
        when (viseme) {
            "viseme_PP" -> set("mouthClose", 0.9f)
            "viseme_FF" -> { set("mouthFunnel", 0.35f); set("mouthPucker", 0.2f) }
            "viseme_TH" -> { set("jawOpen", 0.2f); set("mouthStretchLeft", 0.2f); set("mouthStretchRight", 0.2f) }
            "viseme_DD", "viseme_nn" -> set("jawOpen", 0.18f)
            "viseme_kk" -> set("jawOpen", 0.28f)
            "viseme_CH", "viseme_RR" -> set("mouthPucker", 0.5f)
            "viseme_SS" -> { set("mouthStretchLeft", 0.36f); set("mouthStretchRight", 0.36f) }
            "viseme_aa" -> set("jawOpen", 0.72f)
            "viseme_E" -> { set("jawOpen", 0.24f); set("mouthStretchLeft", 0.42f); set("mouthStretchRight", 0.42f) }
            "viseme_I" -> { set("mouthSmileLeft", 0.28f); set("mouthSmileRight", 0.28f) }
            "viseme_O" -> { set("jawOpen", 0.22f); set("mouthFunnel", 0.7f) }
            "viseme_U" -> set("mouthPucker", 0.72f)
        }
    }
}

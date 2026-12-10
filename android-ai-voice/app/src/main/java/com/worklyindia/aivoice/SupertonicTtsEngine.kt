package com.worklyindia.aivoice

import ai.onnxruntime.OrtSession
import java.io.File
import java.io.RandomAccessFile

/** Supertonic 3 ONNX adapter. Runs only after the complete model + selected style are installed. */
class SupertonicTtsEngine(
    private val modelDirectory: File,
    private val voiceStyleFile: File
) : AutoCloseable {
    private val sessionOptions = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        setInterOpNumThreads(1)
    }
    private val engine = SupertonicTts.load(File(modelDirectory, "onnx"), sessionOptions)

    fun synthesizeToWav(text: String, language: String, voice: String, output: File, onProgress: (Int, Int) -> Unit = { _, _ -> }): File {
        require(language == "hi" || language == "en") { "Supertonic 3 supports Hindi and English here. Gujarati uses the existing Gujarati TTS engine." }
        require(voice in setOf("M1","M2","M3","M4","M5","F1","F2","F3","F4","F5")) { "Choose one of the 10 Supertonic voices." }
        require(voiceStyleFile.isFile) { "Download the selected Supertonic voice style first." }
        val styleFile = if (voiceStyleFile.nameWithoutExtension == voice) voiceStyleFile
            else File(voiceStyleFile.parentFile ?: File(modelDirectory, "voice_styles"), "$voice.json")
        require(styleFile.isFile && styleFile.length() > 0L) { "Supertonic voice style $voice is not downloaded." }
        val style = VoiceStyle.load(styleFile)
        val result = engine.synthesize(text, language, style, totalStep = 5, speed = 1.0f, onProgress = onProgress)
        require(result.wav.isNotEmpty()) { "Supertonic generated no audio." }
        output.parentFile?.mkdirs()
        RandomAccessFile(output, "rw").use { wav ->
            wav.setLength(0L)
            val dataBytes = result.wav.size * 2
            fun leInt(v: Int) { wav.write(v and 255); wav.write((v ushr 8) and 255); wav.write((v ushr 16) and 255); wav.write((v ushr 24) and 255) }
            fun leShort(v: Int) { wav.write(v and 255); wav.write((v ushr 8) and 255) }
            wav.write("RIFF".toByteArray(Charsets.US_ASCII)); leInt(36 + dataBytes)
            wav.write("WAVEfmt ".toByteArray(Charsets.US_ASCII)); leInt(16)
            leShort(1); leShort(1); leInt(engine.sampleRate); leInt(engine.sampleRate * 2); leShort(2); leShort(16)
            wav.write("data".toByteArray(Charsets.US_ASCII)); leInt(dataBytes)
            val buffer = ByteArray(16 * 1024)
            var index = 0
            while (index < result.wav.size) {
                val count = minOf(buffer.size / 2, result.wav.size - index)
                for (i in 0 until count) {
                    val pcm = (result.wav[index + i].coerceIn(-1f, 1f) * 32767f).toInt()
                    buffer[i * 2] = pcm.toByte()
                    buffer[i * 2 + 1] = (pcm shr 8).toByte()
                }
                wav.write(buffer, 0, count * 2)
                index += count
            }
            wav.fd.sync()
        }
        return output
    }

    override fun close() {
        runCatching { engine.close() }
        runCatching { sessionOptions.close() }
    }
}

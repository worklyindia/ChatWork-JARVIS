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

    fun synthesizeToWav(
        text: String,
        language: String,
        voice: String,
        output: File,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onFirstAudioReady: (File) -> Unit = {}
    ): File {
        require(language == "hi" || language == "en") { "Supertonic 3 supports Hindi and English here. Gujarati uses the existing Gujarati TTS engine." }
        require(voice in setOf("M1","M2","M3","M4","M5","F1","F2","F3","F4","F5")) { "Choose one of the 10 Supertonic voices." }
        require(voiceStyleFile.isFile) { "Download the selected Supertonic voice style first." }
        val styleFile = if (voiceStyleFile.nameWithoutExtension == voice) voiceStyleFile
            else File(voiceStyleFile.parentFile ?: File(modelDirectory, "voice_styles"), "$voice.json")
        require(styleFile.isFile && styleFile.length() > 0L) { "Supertonic voice style $voice is not downloaded." }
        val style = VoiceStyle.load(styleFile)
        val chunks = splitForProgressiveAudio(text)
        require(chunks.isNotEmpty()) { "Enter text to speak." }
        output.parentFile?.mkdirs()
        var dataBytes = 0
        RandomAccessFile(output, "rw").use { wav ->
            wav.setLength(0L)
            fun writeHeader(bytes: Int) {
                wav.seek(0L)
                fun leInt(v: Int) { wav.write(v and 255); wav.write((v ushr 8) and 255); wav.write((v ushr 16) and 255); wav.write((v ushr 24) and 255) }
                fun leShort(v: Int) { wav.write(v and 255); wav.write((v ushr 8) and 255) }
                wav.write("RIFF".toByteArray(Charsets.US_ASCII)); leInt(36 + bytes)
                wav.write("WAVEfmt ".toByteArray(Charsets.US_ASCII)); leInt(16)
                leShort(1); leShort(1); leInt(engine.sampleRate); leInt(engine.sampleRate * 2); leShort(2); leShort(16)
                wav.write("data".toByteArray(Charsets.US_ASCII)); leInt(bytes)
                wav.seek(44L + bytes)
            }
            writeHeader(0)
            for ((chunkIndex, chunk) in chunks.withIndex()) {
                val result = engine.synthesize(
                    chunk, language, style, totalStep = 5, speed = 1.0f,
                    onProgress = { step, total ->
                        onProgress(chunkIndex * 5 + step, chunks.size * 5)
                    }
                )
                require(result.wav.isNotEmpty()) { "Supertonic generated no audio for part ${chunkIndex + 1}." }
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
                dataBytes += result.wav.size * 2
                writeHeader(dataBytes)
                wav.fd.sync()
                if (chunkIndex == 0) onFirstAudioReady(output)
            }
        }
        return output
    }

    private fun splitForProgressiveAudio(text: String, maxChars: Int = 220): List<String> {
        val remaining = text.trim()
        if (remaining.isBlank()) return emptyList()
        val chunks = ArrayList<String>()
        var pending = remaining
        while (pending.isNotEmpty()) {
            if (pending.length <= maxChars) {
                chunks.add(pending)
                break
            }
            val boundary = pending.lastIndexOfAny(charArrayOf('.', '!', '?', '।', '\n'), maxChars)
                .takeIf { it > maxChars / 2 }
                ?: pending.lastIndexOf(' ', maxChars).takeIf { it > 0 }
                ?: maxChars
            chunks.add(pending.substring(0, boundary).trim())
            pending = pending.substring(boundary).trimStart()
        }
        return chunks.filter(String::isNotBlank)
    }

    override fun close() {
        runCatching { engine.close() }
        runCatching { sessionOptions.close() }
    }
}

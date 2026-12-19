
package com.worklyindia.aivoice

import ai.onnxruntime.*
import android.content.Context
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import java.nio.*
import java.text.Normalizer
import kotlin.math.*
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/** Minimal contracts matching the upstream Mithi Android engine boundary. */
data class SynthesisRequest(
    val text: String,
    val voice: String? = null,
    val speed: Float = 1.0f,
    val language: String = "en-us",
    val isCancelled: () -> Boolean = { false }
)
interface TtsAudioSink {
    fun onAudioAvailable(samples: FloatArray): Boolean
    fun isCancelled(): Boolean
    fun getSampleRate(): Int
}
interface TtsEngine {
    suspend fun synthesize(request: SynthesisRequest, sink: TtsAudioSink)
    suspend fun initialize(): Boolean
    fun getSampleRate(): Int
    fun getVoices(): List<String>
    fun release()
    fun stop() {}
    fun isInitialized(): Boolean
}
interface OnnxSessions { fun getEnvironment(): OrtEnvironment }
private class MithiOnnxSessions : OnnxSessions {
    override fun getEnvironment(): OrtEnvironment = OrtEnvironment.getEnvironment()
}
private object MithiOrtModelLoader {
    fun createSessionOptions(threadCount: Int): OrtSession.SessionOptions =
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threadCount.coerceIn(1, 2))
            setInterOpNumThreads(1)
        }
    fun loadModel(env: OrtEnvironment, file: File, options: OrtSession.SessionOptions): OrtSession =
        env.createSession(file.absolutePath, options)
}
private class FlashConditioning(private val source: File) {
    fun depth(dir: File, config: JSONObject): Pair<JSONObject, MithiDepth> =
        error("Mithi Flash is not supported by the v1 Edge adapter.")
    fun style(speaker: String, length: Int): FloatArray =
        error("Mithi Flash is not supported by the v1 Edge adapter.")
}

/** Exact pinned ONNX asset manifest, including the post-gzip sizes expected by the engine. */
private object MithiCatalog {
    data class Part(val upstream: String, val size: Int, val expanded: Int) {
        val name: String get() = upstream.substringAfterLast('/')
    }
    fun files(id: String): List<Part> {
        require(id == "mithi_edge")
        return listOf(
            Part("config.json", 3787, 3787),
            Part("onnx/bert.onnx.gz", 10513200, 12247666),
            Part("onnx/decoder.onnx.gz", 17829547, 20046176),
            Part("onnx/depth.bin.gz", 1032156, 1120708),
            Part("onnx/depth.json", 8616, 8616),
            Part("onnx/mithi.json", 832, 832),
            Part("onnx/old2new.npy.gz", 247546, 1600128),
            Part("onnx/reader.onnx.gz", 2474726, 2731825),
            Part("onnx/spiece.model.gz", 2238533, 5646064),
            Part("onnx/voices.json", 26751, 26751),
            Part("onnx/writer_kv.onnx.gz", 2824544, 3123826),
            Part("onnx/writer_mem.onnx.gz", 384181, 414079)
        )
    }
}
internal data class MithiVoice(val id: String)
internal object MithiVoiceDefinitions {
    fun getVoicesForModel(id: String): List<MithiVoice> {
        val speakers = listOf("satvik", "anirban", "nakul", "vasant", "siddhant", "charvi", "ahana", "vaidehi", "malini", "jahnavi")
        return listOf("hi", "gu", "en").flatMap { lang -> speakers.map { MithiVoice("mithi:$lang:$it") } }
    }
}

/** Shared process-wide initialization for the native Piper/eSpeak phonemizer. */
internal object PiperPhonemizerRuntime {
    @Volatile private var initialized = false
    private val lock = Any()
    fun initialize(context: Context) = synchronized(lock) {
        if (!initialized) {
            piperPhonemizeInitialize(context.applicationContext)
            initialized = true
        }
    }
}

/** Mithi phoneme front-end using ChatWork's already bundled offline Piper/eSpeak native library. */
private class Phonemizer(private val context: Context) {
    suspend fun load() { PiperPhonemizerRuntime.initialize(context) }
    private fun phonemize(text: String, language: String): String {
        val result = piperPhonemizeText(text, language)
            ?: throw IllegalArgumentException("Could not phonemize Mithi text for $language.")
        try {
            return (0 until result.numSentences).map { index ->
                val codepoints = result.getPhonemes(index)
                String(codepoints, 0, codepoints.size)
            }.filter { it.isNotBlank() }.joinToString(" ")
        } finally { result.close() }
    }
    fun mithiPhones(text: String, language: String): String {
        val runs = Regex("""[A-Za-z][A-Za-z']*(?:\s+[A-Za-z][A-Za-z']*)*|[,.;:!?—…“”"()]|[^A-Za-z,.;:!?—…“”"()]+""")
        return runs.findAll(text).map { it.value.trim() }.filter { it.isNotEmpty() }.map { value ->
            when {
                value.length == 1 && value[0] in setOf(',', '.', ';', ':', '!', '?', '—', '…', '“', '”', '"', '(', ')') -> value
                value.first() in 'A'..'Z' || value.first() in 'a'..'z' ->
                    EspeakG2pMapping.english(phonemize(value, "en-us"), british = false)
                else -> EspeakG2pMapping.generic(phonemize(value, language), version2 = false).let {
                    if (language == "hi") it.replace("r.", "ɽ").replace(".", "") else it
                }
            }
        }.joinToString(" ")
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .replace("ɭ", "l").replace("ʉ", "u").replace("̩", "").replace("+", "")
    }
}

/** Public app-facing adapter. One CPU-only instance owns five ONNX sessions (capped at two intra-op threads) until close(). */
class MithiTtsEngine private constructor(private val engine: MithiEngine) : AutoCloseable {
    /**
     * Stream generated PCM directly to the WAV file and optionally to a live playback sink.
     * Memory remains bounded by the current ONNX audio callback instead of the full utterance.
     */
    fun synthesizeToWav(
        text: String,
        voiceId: String,
        output: File,
        speed: Float = 1.0f,
        onAudioChunk: ((FloatArray) -> Unit)? = null
    ): File {
        require(text.isNotBlank()) { "Enter text to speak." }
        output.parentFile?.mkdirs()
        var sampleCount = 0L
        RandomAccessFile(output, "rw").use { wav ->
            wav.setLength(0L)
            fun leInt(value: Int) {
                wav.write(value and 0xff); wav.write((value ushr 8) and 0xff)
                wav.write((value ushr 16) and 0xff); wav.write((value ushr 24) and 0xff)
            }
            fun leShort(value: Int) { wav.write(value and 0xff); wav.write((value ushr 8) and 0xff) }
            wav.write("RIFF".toByteArray(Charsets.US_ASCII)); leInt(0)
            wav.write("WAVE".toByteArray(Charsets.US_ASCII)); wav.write("fmt ".toByteArray(Charsets.US_ASCII)); leInt(16)
            leShort(1); leShort(1); leInt(24000); leInt(48000); leShort(2); leShort(16)
            wav.write("data".toByteArray(Charsets.US_ASCII)); leInt(0)
            runBlocking(Dispatchers.IO) {
                engine.synthesize(SynthesisRequest(text = text, voice = voiceId, speed = speed), object : TtsAudioSink {
                    override fun onAudioAvailable(samples: FloatArray): Boolean {
                        if (samples.isEmpty()) return true
                        val buffer = ByteArray(samples.size * 2)
                        for (i in samples.indices) {
                            val pcm = (samples[i].coerceIn(-1f, 1f) * 32767f).toInt()
                            buffer[i * 2] = pcm.toByte()
                            buffer[i * 2 + 1] = (pcm shr 8).toByte()
                        }
                        wav.write(buffer)
                        sampleCount += samples.size
                        onAudioChunk?.invoke(samples)
                        return true
                    }
                    override fun isCancelled(): Boolean = false
                    override fun getSampleRate(): Int = 24000
                })
            }
            check(sampleCount > 0L) { "Mithi returned empty audio." }
            val dataBytes = (sampleCount * 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            wav.seek(4L); leInt(36 + dataBytes)
            wav.seek(40L); leInt(dataBytes)
            wav.fd.sync()
        }
        return output
    }
    override fun close() { engine.release() }

    private fun writeWav(file: File, samples: FloatArray) {
        val dataBytes = samples.size * 2
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { wav ->
            wav.setLength(0L)
            fun ascii(value: String) = wav.write(value.toByteArray(Charsets.US_ASCII))
            fun leInt(value: Int) {
                wav.write(value and 0xff); wav.write((value ushr 8) and 0xff)
                wav.write((value ushr 16) and 0xff); wav.write((value ushr 24) and 0xff)
            }
            fun leShort(value: Int) { wav.write(value and 0xff); wav.write((value ushr 8) and 0xff) }
            ascii("RIFF"); leInt(36 + dataBytes); ascii("WAVE"); ascii("fmt "); leInt(16)
            leShort(1); leShort(1); leInt(24000); leInt(48000); leShort(2); leShort(16)
            ascii("data"); leInt(dataBytes)
            val buffer = ByteArray(16384)
            var offset = 0
            while (offset < samples.size) {
                val count = minOf(buffer.size / 2, samples.size - offset)
                for (i in 0 until count) {
                    val pcm = (samples[offset + i].coerceIn(-1f, 1f) * 32767f).toInt()
                    buffer[i * 2] = pcm.toByte()
                    buffer[i * 2 + 1] = (pcm shr 8).toByte()
                }
                wav.write(buffer, 0, count * 2)
                offset += count
            }
            wav.fd.sync()
        }
    }

    companion object {
        fun create(context: Context): MithiTtsEngine {
            val profile = JarvisRuntimeArbiter.profile(context)
            check(!profile.lowMemory && profile.availableRamBytes >= 384L * 1024L * 1024L) {
                "Mithi needs at least 384 MB available RAM. Close other local models and retry."
            }
            val pack = SpeechModelCatalog.mithiV1Edge()
            check(SpeechPackDownloadManager(context).snapshot(pack).state == SpeechPackDownloadManager.State.COMPLETE) {
                "Download and verify the complete Mithi v1 Edge model pack first."
            }
            val engine = MithiEngine(context.applicationContext, MithiOnnxSessions(), "mithi_edge")
            try {
                check(runBlocking(Dispatchers.IO) { engine.initialize() }) { "Mithi ONNX engine initialization failed." }
                return MithiTtsEngine(engine)
            } catch (failure: Throwable) {
                runCatching { engine.release() }
                throw failure
            }
        }
    }
}



/**
 * Oomni native mobile graph pipeline. Graphs and speaker data are downloaded, never executable
 * scripts.
 */
class MithiEngine(
    private val context: Context,
    private val sessions: OnnxSessions,
    private val id: String,
) : TtsEngine {
    private val tiny = id == "mithi_tiny"
    private val flash = id == "mithi_flash"
    private var conditioning: FlashConditioning? = null
    private val phon = Phonemizer(context)
    private val graphs = mutableMapOf<String, OrtSession>()
    private lateinit var meta: JSONObject
    private lateinit var voices: JSONObject
    private lateinit var vocab: JSONObject
    private lateinit var depth: MithiDepth
    private var pieces: MithiEdgePieces? = null
    private var scratch: File? = null
    @Volatile private var stopped = false

    override suspend fun initialize(): Boolean {
        if (isInitialized()) return true
        val source = SpeechPackDownloadManager(context).modelDirectory(SpeechModelCatalog.mithiV1Edge())
        val dir =
            java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "mithi-").toFile()
        scratch = dir
        try {
            for (part in if (flash) emptyList() else MithiCatalog.files(id)) {
                val dest = File(dir, part.name.removeSuffix(".gz"))
                val src = File(source, part.upstream)
                val stream = if (tiny) context.assets.open("mithi_tiny/${part.name.removeSuffix(".gz")}") else {
                    require(src.length() == part.size.toLong()); src.inputStream()
                }
                stream.use { raw ->
                    (if (!tiny && part.name.endsWith(".gz")) GZIPInputStream(raw) else raw).use { input ->
                        dest.outputStream().use { out ->
                            val buf = ByteArray(65536)
                            var total = 0
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                require(total <= part.expanded)
                                out.write(buf, 0, n)
                            }
                            require(total == part.expanded)
                        }
                    }
                }
            }
            val bankDir = if (flash) source else dir
            fun json(n: String) = JSONObject(File(bankDir, n).readText())
            val cfg = json("config.json")
            vocab = cfg.getJSONObject("kokoro").getJSONObject("vocab")
            if (flash) {
                val fc = FlashConditioning(source)
                conditioning = fc
                val pair = fc.depth(dir, cfg)
                meta = pair.first
                depth = pair.second
            } else {
                meta = json("mithi.json")
                voices = json("voices.json")
                depth = MithiDepth(dir, meta)
            }
            if (!tiny) pieces = MithiEdgePieces(bankDir)
            phon.load()
            MithiOrtModelLoader.createSessionOptions(
                    minOf(4, Runtime.getRuntime().availableProcessors()),
                )
                .use { options ->
                    // Follow Oomni: graph fusion on ARM can mix signed/unsigned QLinear weights.
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.NO_OPT)
                    for (n in
                        if (flash)
                            listOf(
                                "indic_encoder",
                                "writer_read",
                                "writer_step",
                                "kokoro_text",
                                "kokoro_decode",
                            )
                        else
                            listOf(
                                if (tiny) "word_encoder" else "bert",
                                "reader",
                                "writer_mem",
                                "writer_kv",
                                "decoder",
                            )) graphs[n] =
                        MithiOrtModelLoader.loadModel(
                            sessions.getEnvironment(),
                            File(bankDir, "$n.onnx"),
                            options,
                        )
                }
            // ORT has opened the self-contained graphs; no expanded cache survives normal loading.
            // External-data Flash graphs stay in the installed bank, not this temporary directory.
            if (dir.deleteRecursively()) scratch = null
            return true
        } catch (t: Throwable) {
            release()
            throw t
        }
    }

    override fun isInitialized() = graphs.size == 5

    override fun getSampleRate() = 24000

    override fun getVoices() = MithiVoiceDefinitions.getVoicesForModel(id).map { it.id }

    override fun stop() {
        stopped = true
    }

    override fun release() {
        stopped = true
        graphs.values.forEach { it.close() }
        graphs.clear()
        scratch?.deleteRecursively()
        scratch = null
    }

    private fun l(a: LongArray, vararg s: Int) =
        OnnxTensor.createTensor(
            sessions.getEnvironment(),
            LongBuffer.wrap(a),
            s.map(Int::toLong).toLongArray(),
        )

    private fun f(a: FloatArray, vararg s: Int) =
        OnnxTensor.createTensor(
            sessions.getEnvironment(),
            FloatBuffer.wrap(a),
            s.map(Int::toLong).toLongArray(),
        )

    private fun b(a: ByteArray, vararg s: Int) =
        OnnxTensor.createTensor(
            sessions.getEnvironment(),
            ByteBuffer.wrap(a),
            s.map(Int::toLong).toLongArray(),
            OnnxJavaType.BOOL,
        )

    private fun run(
        n: String,
        input: Map<String, OnnxTensor>,
        vararg names: String,
    ): List<FloatArray> {
        try {
            return graphs.getValue(n).run(input).use { r ->
                names.map {
                    val v = (r.get(it).get() as OnnxTensor).floatBuffer
                    FloatArray(v.remaining()).also(v::get)
                }
            }
        } finally {
            input.values.forEach { it.close() }
        }
    }

    private fun JSONArray.strings() = List(length(), ::getString)

    private fun scalar(v: Int) = l(longArrayOf(v.toLong()), 1)

    private fun words(text: String) = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }

    private fun vectors(
        ws: List<String>,
        owners: IntArray,
        groups: Int,
        lang: Int,
    ): Pair<FloatArray, ByteArray> {
        val d = meta.optInt("word_dim", 768)
        val aligned = FloatArray(owners.size * d)
        val has = ByteArray(owners.size)
        if (groups != ws.size || ws.isEmpty()) return aligned to has
        val vec =
            if (tiny) {
                val cfg = meta.getJSONObject("word_encoder")
                val charMap =
                    cfg.getJSONArray("chars").strings().withIndex().associate {
                        it.value to (it.index + 2).toLong()
                    }
                val max = cfg.getInt("max_chars")
                val cps = ws.map { it.codePoints().limit(max.toLong()).toArray() }
                val n = cps.maxOf { it.size }.coerceAtLeast(1)
                val chars = LongArray(ws.size * n) { cfg.getLong("pad") }
                for ((i, w) in cps.withIndex()) w.forEachIndexed { j, c ->
                    chars[i * n + j] = charMap[String(Character.toChars(c))] ?: cfg.getLong("unk")
                }
                run(
                        "word_encoder",
                        mapOf(
                            "chars" to l(chars, 1, ws.size, n),
                            "word_mask" to b(ByteArray(ws.size) { 1 }, 1, ws.size),
                            "lang" to scalar(lang),
                        ),
                        "vec",
                    )
                    .single()
            } else {
                val (tokens, who) = pieces!!.encode(ws)
                val hidden =
                    run(
                            if (flash) "indic_encoder" else "bert",
                            mapOf(
                                (if (flash) "input_ids" else "pieces") to l(tokens, 1, tokens.size),
                            ),
                            "hidden",
                        )
                        .single()
                val out = FloatArray(ws.size * d)
                val count = IntArray(ws.size)
                for ((i, w) in who.withIndex()) if (w >= 0) {
                    count[w]++
                    for (j in 0 until d) out[w * d + j] += hidden[i * d + j]
                }
                for (i in ws.indices) for (j in 0 until d) out[i * d + j] /= maxOf(1, count[i])
                out
            }
        owners.forEachIndexed { i, w ->
            if (w >= 0) has[i] = 1
            val offset = maxOf(w, 0) * d
            vec.copyInto(aligned, i * d, offset, offset + d)
        }
        return aligned to has
    }

    override suspend fun synthesize(request: SynthesisRequest, sink: TtsAudioSink) {
        stopped = false
        check(isInitialized())
        val voice = request.voice ?: "mithi:en:charvi"
        require(voice in getVoices())
        val lang = voice.split(':')[1]
        val spk = voice.substringAfterLast(':')
        fun cancelled() = stopped || sink.isCancelled() || request.isCancelled()
        val normalized =
            Normalizer.normalize(request.text, Normalizer.Form.NFC)
                .replace('।', '.')
                .replace('॥', '.')
        val langs = meta.getJSONArray("writer_langs").strings()
        val langIdx = langs.indexOf(lang)
        val pauses =
            meta.getJSONArray("pause_ids").let { a -> (0 until a.length()).map(a::getInt).toSet() }
        val breath = meta.getInt("breath_id")
        val speakers = meta.getJSONArray("voices").strings()
        val config = meta.getJSONObject("inference")
        val d = if (tiny) 192 else if (flash) 384 else 256
        val layers = if (tiny) 2 else 3
        val heads = 4
        val headDim = d / heads
        for (sentence in normalized.split(Regex("""(?<=[.!?])\s+"""))) {
            var rest = sentence.trim()
            while (rest.isNotEmpty()) {
                if (cancelled()) return
                val cut =
                    if (rest.length <= 120) rest.length
                    else rest.lastIndexOf(' ', 120).takeIf { it > 0 } ?: 120
                val text = rest.take(cut)
                rest = rest.drop(cut).trimStart()
                val ws = words(text)
                val phones = phon.mithiPhones(text, lang)
                val ids =
                    (listOf(0) +
                        phones.mapNotNull { c ->
                            vocab.optInt(c.toString(), -1).takeIf { it >= 0 }
                        } +
                        listOf(0))
                require(ids.size in 3..404) { "No readable phonemes or sentence too long" }
                val n = ids.size
                var last = -1
                var inside = false
                val owners =
                    IntArray(n) { i ->
                        val token = ids[i]
                        when {
                            i == 0 || i == n - 1 || token == 16 -> {
                                inside = false
                                -1
                            }
                            token in 1..15 -> last
                            else -> {
                                if (!inside) last++
                                inside = true
                                last
                            }
                        }
                    }
                val (wv, has) = vectors(ws, owners, last + 1, langIdx)
                val ri =
                    mutableMapOf(
                        "enc_ids" to l(ids.map(Int::toLong).toLongArray(), 1, n),
                        "word_vec" to f(wv, 1, n, wv.size / n),
                        "has_word" to b(has, 1, n),
                        "spk" to scalar(speakers.indexOf(spk)),
                        "lang" to scalar(langIdx),
                    )
                if (flash) ri["enc_pad"] = b(ByteArray(n), 1, n)
                val h = run(if (flash) "writer_read" else "reader", ri, "H").single()
                val (mk, mv) =
                    if (flash) listOf(FloatArray(0), FloatArray(0))
                    else run("writer_mem", mapOf("H" to f(h, 1, n, d)), "mem_k", "mem_v")
                var pk = FloatArray(0)
                var pv = FloatArray(0)
                val rows = mutableListOf<LongArray>()
                val dec = mutableListOf<Long>()
                val indices = mutableListOf<Long>()
                var pitch = meta.getInt("REF_P")
                var energy = meta.getInt("REF_E")
                val random = java.util.Random(config.optLong("seed", 0))
                val queue = java.util.ArrayDeque<Pair<Int, Int>>()
                ids.forEachIndexed { i, t -> queue.add(t to i) }
                while (queue.isNotEmpty()) {
                    if (cancelled()) return
                    val (t, i) = queue.removeFirst()
                    val p = rows.size
                    require(p < 820)
                    indices += i.toLong()
                    val (acc, k, v) =
                        if (flash) {
                            val nd = p + 1
                            val codes = LongArray(nd * 13)
                            rows.forEachIndexed { idx, values -> values.copyInto(codes, idx * 13) }
                            val hidden =
                                run(
                                        "writer_step",
                                        mapOf(
                                            "H" to f(h, 1, n, d),
                                            "enc_pad" to b(ByteArray(n), 1, n),
                                            "dec_ids" to l((dec + t.toLong()).toLongArray(), 1, nd),
                                            "dec_map" to l(indices.toLongArray(), 1, nd),
                                            "ctx" to l(codes, 1, nd, 13),
                                            "dec_pad" to b(ByteArray(nd), 1, nd),
                                        ),
                                        "h",
                                    )
                                    .single()
                            listOf(hidden.copyOfRange(p * d, nd * d), pk, pv)
                        } else
                            run(
                                "writer_kv",
                                mapOf(
                                    "hrow" to f(h.copyOfRange(i * d, (i + 1) * d), 1, 1, d),
                                    "dec_id" to l(longArrayOf(t.toLong()), 1, 1),
                                    "prev" to l(rows.lastOrNull() ?: LongArray(13), 1, 13),
                                    "first" to f(floatArrayOf(if (p == 0) 1f else 0f), 1),
                                    "past_k" to f(pk, layers, 1, heads, p, headDim),
                                    "past_v" to f(pv, layers, 1, heads, p, headDim),
                                    "mem_k" to f(mk, layers, 1, heads, n, headDim),
                                    "mem_v" to f(mv, layers, 1, heads, n, headDim),
                                ),
                                "h",
                                "present_k",
                                "present_v",
                            )
                    pk = k
                    pv = v
                    val row =
                        depth.sampleCodes(
                            acc,
                            t in pauses && t != breath && queue.isNotEmpty(),
                            pitch,
                            energy,
                            random,
                        )
                    rows += row
                    dec += t.toLong()
                    if (row[1] == 1L) pitch = row[8].toInt()
                    energy = row[11].toInt()
                    if (row[12] == 1L) queue.addFirst(breath to i)
                }
                val speed = request.speed.coerceIn(.25f, 4f)
                var carry = 0f
                val dur =
                    IntArray(rows.size) { i ->
                        val raw = rows[i][0].toInt()
                        val x =
                            (if (i == 0 || i == rows.lastIndex) min(raw, config.getInt("edge_max"))
                            else raw) / speed + carry
                        val y = x.roundToInt().coerceAtLeast(0)
                        carry = x - y
                        y
                    }
                val frames = dur.sum()
                require(frames in 1..1200)
                val (f0, en) = depth.prosody(rows, dur)
                val aln = FloatArray(rows.size * frames)
                var pos = 0
                for (i in dur.indices) repeat(dur[i]) { aln[i * frames + pos++] = 1f }
                if (cancelled()) return
                val style =
                    if (flash) conditioning!!.style(spk, phones.length)
                    else
                        voices.getJSONArray(spk).let { bank ->
                            FloatArray(128) { bank.getDouble(it).toFloat() }
                        }
                val audio =
                    if (flash) {
                        val nt = dec.size
                        val enc =
                            run(
                                    "kokoro_text",
                                    mapOf(
                                        "ids" to l(dec.toLongArray(), 1, nt),
                                        "lengths" to scalar(nt),
                                        "mask" to b(ByteArray(nt), 1, nt),
                                    ),
                                    "asr",
                                )
                                .single()
                        val asr = FloatArray(512 * frames)
                        for (c in 0 until 512) {
                            var t = 0
                            for (i in dur.indices) repeat(dur[i]) {
                                asr[c * frames + t++] = enc[c * nt + i]
                            }
                        }
                        run(
                                "kokoro_decode",
                                mapOf(
                                    "asr" to f(asr, 1, 512, frames),
                                    "f0" to f(f0, 1, f0.size),
                                    "en" to f(en, 1, en.size),
                                    "style" to f(style, 1, 128),
                                ),
                                "audio",
                            )
                            .single()
                    } else
                        run(
                                "decoder",
                                mapOf(
                                    "ids" to l(dec.toLongArray(), 1, dec.size),
                                    "aln" to f(aln, 1, dec.size, frames),
                                    "f0" to f(f0, 1, f0.size),
                                    "en" to f(en, 1, en.size),
                                    "style" to f(style, 1, 128),
                                ),
                                "audio",
                            )
                            .single()
                require(audio.isNotEmpty() && audio.all(Float::isFinite))
                if (cancelled() || !sink.onAudioAvailable(audio)) return
            }
        }
    }
}

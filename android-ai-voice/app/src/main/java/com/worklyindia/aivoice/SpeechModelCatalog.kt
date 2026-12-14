package com.worklyindia.aivoice

/**
 * Verified model-pack metadata for optional offline Indian-language speech engines.
 *
 * These packs are deliberately not bundled in the APK. Download them only after
 * the user accepts the app's existing Wi-Fi/mobile-data consent.
 *
 * Repository layouts and byte sizes were checked against the Hugging Face Hub.
 * Do not mark a pack READY until every listed file has been downloaded and
 * validated. Model loading/inference is handled by the engine adapters.
 */
object SpeechModelCatalog {

    /**
     * Official Mithi v1 Edge source metadata.
     *
     * This is intentionally source metadata, NOT a downloadable Android pack:
     * the upstream safetensors package requires a native runtime/weight adapter.
     * Do not expose it as READY or route it through SpeechPackDownloadManager
     * until the Android inference adapter and its complete asset manifest exist.
     */
    data class ModelSource(
        val id: String,
        val title: String,
        val repository: String,
        val url: String,
        val languages: List<String>,
        val voices: List<String>,
        val license: String
    )

    fun mithiV1EdgeSource(): ModelSource = ModelSource(
        id = "mithi-v1-edge",
        title = "Mithi v1 Edge",
        repository = "Oomni/mithi-v1-edge",
        url = "https://huggingface.co/Oomni/mithi-v1-edge",
        languages = listOf("Hindi", "Gujarati", "English"),
        voices = listOf("Satvik", "Anirban", "Nakul", "Vasant", "Siddhant", "Charvi", "Ahana", "Vaidehi", "Malini", "Jahnavi"),
        license = "Apache-2.0"
    )

    /**
     * Pinned native-Android ONNX asset set from the NekoSpeak Mithi Edge reference.
     * Files are downloaded and checksum-verified only; this does NOT mean the TTS
     * inference adapter is installed or usable yet.
     */
    fun mithiV1Edge(): Pack {
        val base = "https://huggingface.co/Oomni/mithi-v1-edge/resolve/7daa03162a35644293950c8db367d9690e9552ee"
        return Pack(
            id = "mithi-v1-edge",
            title = "Mithi v1 Edge · ONNX assets",
            languageCode = "hi",
            license = "Apache-2.0",
            repository = "Oomni/mithi-v1-edge",
            files = listOf(
                ModelFile("config.json", "$base/config.json", 3_787L, "7454ea366ab9e58a5d671a64f063df28657206199c493fc8c90c5d662ab90dcf"),
                ModelFile("onnx/bert.onnx.gz", "$base/onnx/bert.onnx.gz", 10_513_200L, "163c4b569cfa1c28bcd04a6a1f97a03906292c2f1d7781936b4b9334f7d9f35c"),
                ModelFile("onnx/decoder.onnx.gz", "$base/onnx/decoder.onnx.gz", 17_829_547L, "d6639c04b9a9c960d5b8af1158987bf3899d08ab99614b65ec7db81496e8d7b8"),
                ModelFile("onnx/depth.bin.gz", "$base/onnx/depth.bin.gz", 1_032_156L, "64553d52166a79379f9f09f34f6536277bef0bbe9cf72607f7c699ce92a19a66"),
                ModelFile("onnx/depth.json", "$base/onnx/depth.json", 8_616L, "c60daf21acbe9c3ba2f6fa6288d1aa763eaf82354e6dcec79a4a0f21afbee4ca"),
                ModelFile("onnx/mithi.json", "$base/onnx/mithi.json", 832L, "912c4e690a6c85e68ac2ccc934e282e7162a373ee765707f6618cd39dd76f276"),
                ModelFile("onnx/old2new.npy.gz", "$base/onnx/old2new.npy.gz", 247_546L, "6f4f5b925eecd742de74571f608ff9a3390c89cae0af30aa378190b04d317855"),
                ModelFile("onnx/reader.onnx.gz", "$base/onnx/reader.onnx.gz", 2_474_726L, "27d8b298d8cf781d1b408bcd92a124819d41b07be5d1b1aed7a730b8a022035a"),
                ModelFile("onnx/spiece.model.gz", "$base/onnx/spiece.model.gz", 2_238_533L, "9c56eb78e7e3e7a1a6e9158b201538adc01b8805ed8441b1abfe2943daa95081"),
                ModelFile("onnx/voices.json", "$base/onnx/voices.json", 26_751L, "9511b76a336483848a0ea1964c8d02610f685805b3b0edf27eac398690812c08"),
                ModelFile("onnx/writer_kv.onnx.gz", "$base/onnx/writer_kv.onnx.gz", 2_824_544L, "224023d18da48907ab1198b827798de31d442da1a8e1d05db78c012a0fe6cb8f"),
                ModelFile("onnx/writer_mem.onnx.gz", "$base/onnx/writer_mem.onnx.gz", 384_181L, "f293561b49c6fac73cdf08e83397fc4d6b00a8a05b1d84104a7dac00f8c5416d"),
            )
        )
    }


    data class ModelFile(
        val relativePath: String,
        val url: String,
        val expectedBytes: Long,
        val sha256: String? = null
    )

    data class Pack(
        val id: String,
        val title: String,
        val languageCode: String,
        val license: String,
        val repository: String,
        val files: List<ModelFile>
    ) {
        val totalBytes: Long get() = files.sumOf { it.expectedBytes }
    }

    private const val CHATWORK_WAKE_WORD_ARCHIVE = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

    /** Free, on-device Vosk English model for the ChatWork wake phrase. */
    fun chatWorkWakeWord(): Pack = Pack(
        id = "chatwork-wake-word-vosk-en",
        title = "ChatWork Wake Word · Vosk English",
        languageCode = "en",
        license = "Apache-2.0 (Vosk model)",
        repository = "alphacep/vosk-api · vosk-model-small-en-us-0.15",
        files = listOf(
            ModelFile(
                "vosk-model-small-en-us-0.15.zip",
                CHATWORK_WAKE_WORD_ARCHIVE,
                41_205_931L,
                "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
            )
        )
    )
    private const val INDICCONFORMER = "https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx/resolve/main"
    private const val TINY_GU = "https://huggingface.co/sulabhkatiyar/indic-tiny-tts-gujarati/resolve/main"
    private const val TINY_HI = "https://huggingface.co/sulabhkatiyar/indic-tiny-tts-hindi/resolve/main"
    private const val TINY_EN = "https://huggingface.co/sulabhkatiyar/indic-tiny-tts-english/resolve/main"

    // ChatWork exposes only Gujarati, Hindi and English IndicConformer packs.
    private val indicConformerBytes = mapOf(
        "gu" to 197_595_461L,
        "hi" to 197_595_593L,
        "en" to 174_610_057L
    )

    fun indicConformer(language: String): Pack {
        val code = language.lowercase()
        val modelBytes = indicConformerBytes[code]
            ?: throw IllegalArgumentException("IndicConformer language is not supported: $code")
        val isEnglish = code == "en"
        return Pack(
            id = "indicconformer-$code",
            title = "AI4Bharat IndicConformer INT8",
            languageCode = code,
            license = "MIT (source model); see repository README for export provenance",
            repository = "parismitaglobalsolutions/indicconformer-sherpa-onnx",
            files = listOf(
                ModelFile("$code/model.int8.onnx", "$INDICCONFORMER/$code/model.int8.onnx", modelBytes),
                ModelFile("tokens.txt", if (isEnglish) "$INDICCONFORMER/en/tokens.txt" else "$INDICCONFORMER/tokens.txt", if (isEnglish) 11_433L else 67_605L)
            )
        )
    }

    // Indic Tiny TTS ONNX graphs. The ONNX manifest carries the authoritative
    // SHA-256 values; size checks alone are not a substitute for checksum checks.
    fun indicTinyTts(language: String): Pack {
        val code = language.lowercase()
        val (base, encoderBytes, languageName) = when (code) {
            "gu" -> Triple(TINY_GU, 17_694_814L, "Gujarati")
            "hi" -> Triple(TINY_HI, 17_695_838L, "Hindi")
            "en" -> Triple(TINY_EN, 17_692_766L, "English")
            else -> throw IllegalArgumentException("Indic Tiny TTS supports Gujarati, Hindi and English.")
        }
        return Pack(
            id = "indic-tiny-tts-$code",
            title = "Indic Tiny TTS · $languageName",
            languageCode = code,
            license = "CC-BY-4.0 model weights; review repository LICENSE.md and NOTICE",
            repository = "sulabhkatiyar/indic-tiny-tts-$code",
            files = listOf(
                ModelFile("config.json", "$base/config.json", if (code == "gu") 3_299L else if (code == "hi") 3_443L else 3_039L),
                ModelFile("onnx/text_encoder.onnx", "$base/onnx/text_encoder.onnx", encoderBytes, when (code) {
                    "hi" -> "38df505ea822800d91a13bdc4a670f81ee964e9e0fe24a705590859fe7cfd08f"
                    "gu" -> "275820514eace183d8028a8a726cd69c8c3fe2eeec9ba8bbc71cc03162b5bc63"
                    else -> "e2e6f4cac08a0b4f8a39e4306df42066930b90fbce27a70453aaa68f91c74873"
                }),
                ModelFile("onnx/flow_decoder.onnx", "$base/onnx/flow_decoder.onnx", 19_169_253L, when (code) {
                    "hi" -> "923a0472ec4d4c05c43bfc8ea512f8f762cf447b9f6ce1f01043144e1f6d1252"
                    "gu" -> "4bd15fafdc493974198a6cfa9e9797da3b6c7b00ff12536ae8a1283e2aa58f19"
                    else -> "5b6a911751f8dfd8e01feb05ae281c4bfde7cb6df2e90ae7870b3685dc582d05"
                }),
                ModelFile("onnx/vocoder.onnx", "$base/onnx/vocoder.onnx", 54_150_036L, "44d36238a761750447038895ab194e2378f6f4ba2c2d089a4766fa52810ef353"),
                ModelFile("onnx/onnx_manifest.json", "$base/onnx/onnx_manifest.json", if (code == "gu") 3_115L else if (code == "hi") 3_117L else 3_118L)
            )
        )
    }

    private const val MOSS_TTS = "https://huggingface.co/OpenMOSS-Team/MOSS-TTS-Nano-100M-ONNX/resolve/main"
    private const val MOSS_CODEC = "https://huggingface.co/OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX/resolve/main"

    /**
     * MOSS-TTS-Nano 100M Android ONNX package. Model weights are downloaded
     * separately from the APK; this pack is roughly 712 MB and requires
     * substantial free storage and RAM. The Android smoke test uses the
     * upstream pre-tokenized English/Chinese prompts until a full SentencePiece
     * tokenizer adapter is added.
     */
    fun mossTtsNano(): Pack = Pack(
        id = "moss-tts-nano",
        title = "MOSS-TTS-Nano 100M",
        languageCode = "en",
        license = "Apache-2.0",
        repository = "OpenMOSS-Team/MOSS-TTS-Nano-100M-ONNX + OpenMOSS-Team/MOSS-Audio-Tokenizer-Nano-ONNX",
        files = listOf(
            ModelFile("MOSS-TTS-Nano-100M-ONNX/browser_poc_manifest.json", "$MOSS_TTS/browser_poc_manifest.json", 503_354L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/tts_browser_onnx_meta.json", "$MOSS_TTS/tts_browser_onnx_meta.json", 4_487L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/tokenizer.model", "$MOSS_TTS/tokenizer.model", 470_897L, "c353ee1479b536bf414c1b247f5542b6607fb8ae91320e5af1781fee200fddff"),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/moss_tts_prefill.onnx", "$MOSS_TTS/moss_tts_prefill.onnx", 283_305L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/moss_tts_decode_step.onnx", "$MOSS_TTS/moss_tts_decode_step.onnx", 291_483L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/moss_tts_local_fixed_sampled_frame.onnx", "$MOSS_TTS/moss_tts_local_fixed_sampled_frame.onnx", 471_262L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/moss_tts_global_shared.data", "$MOSS_TTS/moss_tts_global_shared.data", 440_813_568L),
            ModelFile("MOSS-TTS-Nano-100M-ONNX/moss_tts_local_shared.data", "$MOSS_TTS/moss_tts_local_shared.data", 229_678_080L),
            ModelFile("MOSS-Audio-Tokenizer-Nano-ONNX/codec_browser_onnx_meta.json", "$MOSS_CODEC/codec_browser_onnx_meta.json", 17_036L),
            ModelFile("MOSS-Audio-Tokenizer-Nano-ONNX/moss_audio_tokenizer_decode_full.onnx", "$MOSS_CODEC/moss_audio_tokenizer_decode_full.onnx", 681_902L),
            ModelFile("MOSS-Audio-Tokenizer-Nano-ONNX/moss_audio_tokenizer_decode_shared.data", "$MOSS_CODEC/moss_audio_tokenizer_decode_shared.data", 44_198_912L)
        )
    )


    private const val CHATTERBOX_GGUF = "https://huggingface.co/cstr/chatterbox-GGUF/resolve/main"
    private const val COSYVOICE_GGUF = "https://huggingface.co/cstr/cosyvoice3-0.5b-2512-GGUF/resolve/main"
    private const val COSYVOICE_BASE = "https://huggingface.co/FunAudioLLM/Fun-CosyVoice3-0.5B-2512/resolve/main/CosyVoice-BlankEN"

    /** QVAC native multilingual Chatterbox pack (Hindi included). */
    fun chatterboxMultilingual(): Pack = Pack(
        id = "qvac-chatterbox-multilingual",
        title = "Chatterbox Multilingual · Q4_K",
        languageCode = "hi",
        license = "MIT model weights; MIT native runtime",
        repository = "cstr/chatterbox-GGUF",
        files = listOf(
            ModelFile("chatterbox-t3-q4_k.gguf", "$CHATTERBOX_GGUF/chatterbox-t3-q4_k.gguf", 382_171_840L),
            ModelFile("chatterbox-s3gen-q4_k.gguf", "$CHATTERBOX_GGUF/chatterbox-s3gen-q4_k.gguf", 254_658_880L)
        )
    )

    /**
     * CosyVoice3 Android native GGUF bundle. Includes the small tokenizer
     * files and reference audio needed by the native zero-shot voice path.
     */
    fun cosyVoice3(): Pack = Pack(
        id = "qvac-cosyvoice3",
        title = "CosyVoice 3 · Q4/Q8",
        languageCode = "en",
        license = "Apache-2.0 model weights; MIT native runtime; sample voice attribution in upstream repository",
        repository = "cstr/cosyvoice3-0.5b-2512-GGUF + FunAudioLLM/Fun-CosyVoice3-0.5B-2512",
        files = listOf(
            ModelFile("cosyvoice3-llm-q4_k.gguf", "$COSYVOICE_GGUF/cosyvoice3-llm-q4_k.gguf", 383_891_200L),
            ModelFile("cosyvoice3-flow-q8_0.gguf", "$COSYVOICE_GGUF/cosyvoice3-flow-q8_0.gguf", 360_751_936L),
            ModelFile("cosyvoice3-hift-f16.gguf", "$COSYVOICE_GGUF/cosyvoice3-hift-f16.gguf", 41_601_888L),
            ModelFile("cosyvoice3-s3tok-q4_k.gguf", "$COSYVOICE_GGUF/cosyvoice3-s3tok-q4_k.gguf", 145_258_240L),
            ModelFile("cosyvoice3-campplus-f16.gguf", "$COSYVOICE_GGUF/cosyvoice3-campplus-f16.gguf", 14_153_600L),
            ModelFile("vocab.json", "$COSYVOICE_BASE/vocab.json", 2_776_833L),
            ModelFile("merges.txt", "$COSYVOICE_BASE/merges.txt", 1_402_109L),
            ModelFile("zero_shot_prompt.wav", "https://raw.githubusercontent.com/lcretan/FunAudioLLM.CosyVoice/main/zero_shot_prompt.wav", 111_496L)
        )
    )


    /** Kokoro-82M multilingual LiteRT bundle (Hindi + English and other supported locales). */
    fun kokoro82m(): Pack = Pack(
        id = "kokoro-82m",
        title = "Kokoro-82M · Multilingual",
        languageCode = "hi",
        license = "Apache-2.0",
        repository = "litert-community/Kokoro-82M",
        files = listOf(
            ModelFile(
                "kokoro_int8_fp16.litertlm",
                "https://huggingface.co/litert-community/Kokoro-82M/resolve/main/kokoro_int8_fp16.litertlm",
                294_783_298L,
                "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1"
            )
        )
    )


    private const val SHERPA_TTS_BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

    /**
     * iTantra-compatible Sherpa-ONNX VITS packs. Voice archives are official
     * sherpa-onnx release assets; the Gujarati voice is Mimic3/CMU-Indic.
     * Sherpa-ONNX 2.x requires pre-phonemized input. The app uses the official
     * Piper phonemizer Android library, which bundles its own espeak-ng data.
     */
    fun itantraVits(language: String): Pack {
        val code = language.lowercase()
        val voice: String
        val size: Long
        val sha: String?
        val title: String
        when (code) {
            "hi" -> {
                voice = "vits-piper-hi_IN-pratham-medium-int8.tar.bz2"
                size = 20_987_965L
                sha = "20f568c56207c13b9a0d9478aec8b7d1449122e618aeebc7211f6abc942b58b7"
                title = "Hindi · Pratham"
            }
            "gu" -> {
                voice = "vits-mimic3-gu_IN-cmu-indic_low.tar.bz2"
                size = 79_992_004L
                sha = null
                title = "Gujarati · Mimic3"
            }
            "en" -> {
                voice = "vits-piper-en_US-lessac-low-int8.tar.bz2"
                size = 21_070_568L
                sha = "af63fbe60d8bdcfccdee61ba057304a11dfc077145da383d4d351ec3c594d5e2"
                title = "English · Lessac"
            }
            else -> throw IllegalArgumentException("iTantra VITS supports Hindi, Gujarati and English.")
        }
        return Pack(
            id = "itantra-vits-$code",
            title = "iTantra VITS · $title",
            languageCode = code,
            license = if (code == "gu") "Mimic3/CMU-Indic model; see upstream model card and sherpa-onnx notices" else "Piper voice model; see upstream model card and sherpa-onnx notices",
            repository = "k2-fsa/sherpa-onnx · tts-models release",
            files = listOf(
                ModelFile("archives/voice.tar.bz2", "$SHERPA_TTS_BASE/$voice", size, sha)
            )
        )
    }


    /** Supertonic 3 multilingual ONNX core and all ten preset voice styles. */
    fun supertonic3(): Pack {
        val base = "https://huggingface.co/supertone-oss-archive/supertonic-3/resolve/main"
        val files = mutableListOf(
            ModelFile("onnx/duration_predictor.onnx", "$base/onnx/duration_predictor.onnx", 3_700_147L),
            ModelFile("onnx/text_encoder.onnx", "$base/onnx/text_encoder.onnx", 36_416_150L),
            ModelFile("onnx/vector_estimator.onnx", "$base/onnx/vector_estimator.onnx", 256_534_781L),
            ModelFile("onnx/vocoder.onnx", "$base/onnx/vocoder.onnx", 101_424_195L),
            ModelFile("onnx/tts.json", "$base/onnx/tts.json", 8_253L),
            ModelFile("onnx/unicode_indexer.json", "$base/onnx/unicode_indexer.json", 277_676L)
        )
        val voices = listOf("M1", "M2", "M3", "M4", "M5", "F1", "F2", "F3", "F4", "F5")
        voices.forEach { voice ->
            // Hugging Face reports each JSON style as ~290 KB; let DownloadManager validate its completed size.
            files += ModelFile("voice_styles/$voice.json", "$base/voice_styles/$voice.json", 0L)
        }
        return Pack(
            id = "supertonic-v3",
            title = "Supertonic V3 · 10 voices",
            languageCode = "hi",
            license = "OpenRAIL-M model; MIT sample implementation",
            repository = "supertone-oss-archive/supertonic-3",
            files = files
        )
    }


    /** Shruti Android sherpa-onnx Moonshine packs; language is auto-detected with English/code-switching. */
    fun shruti(language: String): Pack {
        val code = language.lowercase()
        require(code == "hi" || code == "gu") { "Shruti currently exposes Hindi and Gujarati packs in ChatWork." }
        val base = "https://huggingface.co/udgamlabs/Shruti-ONNX/resolve/main/$code/sherpa-onnx"
        // Exact byte counts and SHA-256 values from Udgam Labs' published MANIFEST.json.
        val encode = if (code == "hi") {
            19_637_087L to "7ea1ff910d43a70463bc1938cc8dc75438df851787de9bd0ada84c9d6e427754"
        } else {
            19_637_087L to "6316ef8a3bae0aa7edb5cfd06595d7d7615da1162f62a10d254ee4c9d00c004a"
        }
        val uncached = if (code == "hi") {
            418_654L to "e28312e760ac79dad7e28046ba4dabfb9b1adb6d8b01bef8059bd9c71b5242be"
        } else {
            421_454L to "bb50aaeffa579692be00448ec51ba24b73589864fe7e2c42cf3f1c6cf991b510"
        }
        val cached = if (code == "hi") {
            32_241_067L to "5bf4a6cd95a15bea7506f1bc6c159a42c4ef9a8ed3fc1239e66ee19de4e1b0b3"
        } else {
            32_801_767L to "633218648ef48becead66029ca5d840dca4dc3f04a906a7094a4da41a7247817"
        }
        val tokens = if (code == "hi") {
            110_114L to "7dde32df5c450b1cc7440bd614625d9ba57aaedcb9c6d4dc0e3fedbca2f116c8"
        } else {
            120_164L to "28cba5bf919581329b6760e2d261d4a9970ba558e4655c1870d1bbc11954c9e8"
        }
        val files = listOf(
            ModelFile("preprocess.onnx", "$base/preprocess.onnx", 912_310L, "859b1bac985a6c0a9bff5b0ee520779e5ed14adbdcbe9188c664d3e918fb2203"),
            ModelFile("encode.onnx", "$base/encode.onnx", encode.first, encode.second),
            ModelFile("uncached_decode.onnx", "$base/uncached_decode.onnx", uncached.first, uncached.second),
            ModelFile("cached_decode.onnx", "$base/cached_decode.onnx", cached.first, cached.second),
            ModelFile("tokens.txt", "$base/tokens.txt", tokens.first, tokens.second)
        )
        return Pack(
            id = "shruti-$code",
            title = if (code == "hi") "Shruti Hindi · English · Hinglish" else "Shruti Gujarati · English",
            languageCode = code,
            license = "Apache-2.0 · keep Udgam Labs and Cactus Whistle NOTICE",
            repository = "udgamlabs/Shruti-ONNX",
            files = files
        )
    }

}

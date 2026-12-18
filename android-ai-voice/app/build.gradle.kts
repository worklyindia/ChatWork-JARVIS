import java.io.File
import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.HttpURLConnection
import java.nio.file.Files
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val releaseStoreFile = System.getenv("WORKLY_VOICE_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("WORKLY_VOICE_KEYSTORE_PASSWORD")
val releaseKeyAlias = System.getenv("WORKLY_VOICE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("WORKLY_VOICE_KEY_PASSWORD")
val releaseSigningReady = listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

android {
    // Keep the Kotlin/manifest namespace stable; only the installed app identity changes.
    namespace = "com.worklyindia.aivoice"
    compileSdk = 36
    ndkVersion = "27.2.12479018"
    flavorDimensions += "distribution"
    productFlavors {
        create("playStore") { dimension = "distribution" }
        create("direct") { dimension = "distribution" }
    }

    defaultConfig {
        applicationId = "com.worklyindia.chatwork"
        minSdk = 26
        targetSdk = 36
        ndk {
            // Qwen/QVAC/Wan native runtimes are built and verified for ARM64 only.
            // Do not ship unused x86/32-bit native libraries in the Play bundle.
            abiFilters += "arm64-v8a"
        }
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        buildConfigField("String", "SUPABASE_URL", "\"https://jubwzelupbntbetpajqb.supabase.co\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"sb_publishable_T8RX2Ow8JaudpytTYl0jZg_aWZeYR2o\"")
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }
    }
    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningReady) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    // Put the app-pinned ONNX Runtime native library first. Duix SDK ships a
    // different libonnxruntime.so; pickFirst must resolve to this matching 1.28.2 copy.
    sourceSets.getByName("main").jniLibs.setSrcDirs(listOf(
        layout.buildDirectory.dir("generated/ort-jni"),
        layout.projectDirectory.dir("src/main/jniLibs"),
        layout.buildDirectory.dir("generated/wan-jni"),
        layout.buildDirectory.dir("generated/qwen3-jni"),
        layout.buildDirectory.dir("generated/qvac-jni"),
        layout.buildDirectory.dir("generated/proot-jni")
    ))
    packaging {
        jniLibs {
            // Wan is launched as a child process from nativeLibraryDir, so Android
            // must extract the executable instead of loading it only from the APK.
            useLegacyPackaging = true
            // duix-sdk also bundles ONNX Runtime. Keep one copy in each APK;
            // the app's pinned 1.28.2 runtime is declared first below.
            pickFirsts += "**/libonnxruntime.so"
        }
    }
    bundle {
        abi { enableSplit = true }
    }
    buildFeatures { buildConfig = true; compose = true }
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/jarvis-avatar-assets"))
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.fromTarget("17")
    }
}


// Female full-body Rocketbox GLB with 52 ARKit facial targets and 15 Oculus visemes.
// Microsoft Rocketbox Female_Adult_07; MIT redistribution via the pinned upstream asset.
val jarvisAvatarAssets = layout.buildDirectory.dir("generated/jarvis-avatar-assets")
val jarvisAvatarModel = jarvisAvatarAssets.map { it.file("models/jarvis-female.glb") }
val jarvisAvatarBytes = 4_480_100L
val jarvisAvatarGitBlobSha1 = "41e05337ee06a1b12dc9e76ecce07508ea7fdd1a"
val jarvisAvatarUrl = "https://raw.githubusercontent.com/927tanmay/react-ai-voice-avatar/981081ea1f1fd5de5d273887dc5307704a4a2124/assets/avatars/ananya.glb"

fun jarvisGitBlobSha1(file: File): String {
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update(("blob " + file.length() + "\u0000").toByteArray(Charsets.UTF_8))
    file.inputStream().buffered(1024 * 1024).use { input ->
        val buffer = ByteArray(1024 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}


// Pinned ARM64 PRoot runtime from oonid/pr. Verify upstream Git blob IDs before packaging.
val embeddedProotCommit = "4ee28730225dddce0d942f84fbc2ad9431a68241"
val embeddedProotJni = layout.buildDirectory.dir("generated/proot-jni/arm64-v8a")
val embeddedProotBinaries = mapOf(
    "libpr-cli.so" to "f8307abd1b3cdffc7b2afa11e87903bd07efb2de",
    "libproot-loader.so" to "0d8e50e8a65be6029e3c65734b6ec1edb652708b",
    "libproot.so" to "6364379b27b7217a993ae6d96ab5bbede2fed645"
)
val downloadEmbeddedProotRuntime by tasks.registering {
    outputs.dir(embeddedProotJni)
    doLast {
        val targetDir = embeddedProotJni.get().asFile
        targetDir.mkdirs()
        for ((name, expectedBlob) in embeddedProotBinaries) {
            val target = File(targetDir, name)
            if (target.isFile && jarvisGitBlobSha1(target) == expectedBlob) continue
            val partial = File(targetDir, "$name.part")
            partial.delete()
            val source = "https://raw.githubusercontent.com/oonid/pr/$embeddedProotCommit/android/proot-engine/src/main/jniLibs/arm64-v8a/$name"
            val connection = URL(source).openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 240_000
            }
            try {
                connection.getInputStream().buffered(1024 * 1024).use { input ->
                    partial.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output) }
                }
            } finally {
                (connection as? HttpURLConnection)?.disconnect()
            }
            check(jarvisGitBlobSha1(partial) == expectedBlob) {
                "Pinned PRoot binary $name failed Git blob SHA-1 verification."
            }
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Could not stage verified PRoot binary $name." }
        }
        logger.lifecycle("Downloaded and verified pinned ARM64 PRoot runtime binaries.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadEmbeddedProotRuntime)
}

fun verifyJarvisFemaleAvatar(file: File) {
    check(file.isFile && file.length() == jarvisAvatarBytes) {
        "JARVIS female avatar has an unexpected size: " + file.length()
    }
    check(jarvisGitBlobSha1(file) == jarvisAvatarGitBlobSha1) {
        "JARVIS female avatar failed its pinned upstream Git blob checksum."
    }
    val bytes = file.readBytes()
    fun uint32(offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
    check(String(bytes.copyOfRange(0, 4), Charsets.US_ASCII) == "glTF" && uint32(4) == 2) {
        "JARVIS female avatar is not a GLB 2.0 file."
    }
    var offset = 12
    var jsonText: String? = null
    while (offset + 8 <= bytes.size) {
        val chunkLength = uint32(offset)
        val chunkType = uint32(offset + 4)
        offset += 8
        check(chunkLength >= 0 && offset.toLong() + chunkLength <= bytes.size.toLong()) {
            "JARVIS female GLB contains an invalid chunk."
        }
        if (chunkType == 0x4E4F534A) {
            jsonText = String(bytes, offset, chunkLength, Charsets.UTF_8).trimEnd(' ', '\u0000')
            break
        }
        offset += chunkLength
    }
    val document = JsonSlurper().parseText(jsonText ?: error("JARVIS female GLB has no JSON chunk.")) as Map<*, *>
    val meshes = document["meshes"] as? List<*> ?: emptyList<Any>()
    val names = meshes.flatMap { mesh ->
        val extras = (mesh as? Map<*, *>)?.get("extras") as? Map<*, *>
        (extras?.get("targetNames") as? List<*>)?.map { it.toString() } ?: emptyList()
    }.toSet()
    val required = setOf("jawOpen", "eyeBlinkLeft", "mouthSmileLeft", "viseme_aa", "viseme_PP")
    check(names.size >= 60 && names.containsAll(required)) {
        "JARVIS female avatar is missing face targets. Found ${names.size} morph targets."
    }
}

val downloadJarvisFemaleAvatar by tasks.registering {
    outputs.file(jarvisAvatarModel)
    doLast {
        val target = jarvisAvatarModel.get().asFile
        if (!target.isFile || runCatching { verifyJarvisFemaleAvatar(target) }.isFailure) {
            target.parentFile.mkdirs()
            val partial = File(target.parentFile, target.name + ".part")
            partial.delete()
            val connection = URL(jarvisAvatarUrl).openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 180_000
            }
            try {
                connection.getInputStream().buffered(1024 * 1024).use { input ->
                    partial.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output) }
                }
            } finally {
                (connection as? HttpURLConnection)?.disconnect()
            }
            verifyJarvisFemaleAvatar(partial)
            if (target.exists()) target.delete()
            check(partial.renameTo(target)) { "Could not install the verified JARVIS female avatar model." }
        }
        verifyJarvisFemaleAvatar(target)
        logger.lifecycle("Verified JARVIS female GLB with ARKit facial morphs and Oculus visemes.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadJarvisFemaleAvatar)
}

// Download the official Sherpa-ONNX Android AAR from the signed upstream release.
// Avoid relying on JitPack's generated Maven metadata for this 50 MB binary.
val sherpaOnnxAar = layout.projectDirectory.file("libs/sherpa-onnx-2.0.3.aar")
val downloadSherpaOnnxAar by tasks.registering {
    outputs.file(sherpaOnnxAar)
    doLast {
        val target = sherpaOnnxAar.asFile
        val expectedBytes = 52_428_800L // verified below by SHA-256; size is informational only
        val expectedSha256 = "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50"
        fun digest(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered(1024 * 1024).use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    md.update(buffer, 0, count)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (target.isFile && digest(target) == expectedSha256) {
            logger.lifecycle("Verified cached Sherpa-ONNX 2.0.3 Android AAR.")
            return@doLast
        }
        target.parentFile.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        partial.delete()
        val connection = URL("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-2.0.3.aar").openConnection().apply {
            connectTimeout = 30_000
            readTimeout = 240_000
        }
        try {
            connection.getInputStream().buffered(1024 * 1024).use { input ->
                partial.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output) }
            }
        } finally {
            (connection as? HttpURLConnection)?.disconnect()
        }
        check(digest(partial) == expectedSha256) { "Sherpa-ONNX 2.0.3 Android AAR failed SHA-256 verification." }
        if (target.exists()) target.delete()
        check(partial.renameTo(target)) { "Could not install the verified Sherpa-ONNX AAR." }
        logger.lifecycle("Downloaded and verified Sherpa-ONNX 2.0.3 Android AAR.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadSherpaOnnxAar)
}

// The Sherpa 2.0.3 JNI binary and the ONNX Runtime Java bridge must resolve
// against one identical libonnxruntime.so. Keep the verified 1.28.2 native
// runtime from the ORT AAR as the sole owner; strip only Sherpa's duplicate
// copy while retaining libsherpa-onnx-jni.so and all model/runtime assets.
val sanitizedSherpaAar = layout.buildDirectory.file("generated/sherpa/sherpa-onnx-2.0.3-no-ort.aar")
val sanitizeSherpaAar by tasks.registering {
    dependsOn(downloadSherpaOnnxAar)
    inputs.file(sherpaOnnxAar)
    outputs.file(sanitizedSherpaAar)
    doLast {
        val source = sherpaOnnxAar.asFile
        val target = sanitizedSherpaAar.get().asFile
        target.parentFile.mkdirs()
        ZipFile(source).use { input ->
            ZipOutputStream(target.outputStream().buffered()).use { output ->
                val entries = input.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val isDuplicateOrtRuntime = Regex("""^jni/[^/]+/libonnxruntime\.so$""").matches(entry.name)
                    if (!isDuplicateOrtRuntime) {
                        output.putNextEntry(ZipEntry(entry.name))
                        if (!entry.isDirectory) input.getInputStream(entry).use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
            }
        }
        check(target.isFile && target.length() > 0L) { "Could not create sanitized Sherpa-ONNX AAR." }
        logger.lifecycle("Prepared Sherpa-ONNX AAR using the single verified ONNX Runtime 1.28.2 native library.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(sanitizeSherpaAar)
}

// Sherpa-ONNX 2.0.3 uses the matching ONNX Runtime 1.28.2 runtime. Fetch the exact
// Android AAR bundle (Java classes + matching JNI/native libraries) from the
// sherpa-onnx maintainer release repository and verify its published SHA-256.
val onnxRuntimeAar = layout.projectDirectory.file("libs/onnxruntime-android-1.28.2.aar")
val downloadOnnxRuntimeAar by tasks.registering {
    outputs.file(onnxRuntimeAar)
    doLast {
        val target = onnxRuntimeAar.asFile
        val expectedBytes = 33_765_715L
        val expectedSha256 = "01518867f78241138b6aa25925802e843a4fa9085af8d303d49e35bbb52aff4d"
        fun digest(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered(1024 * 1024).use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    md.update(buffer, 0, count)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (target.isFile && target.length() == expectedBytes && digest(target) == expectedSha256) {
            logger.lifecycle("Verified cached ONNX Runtime 1.28.2 Android AAR.")
            return@doLast
        }
        target.parentFile.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        partial.delete()
        val connection = URL("https://github.com/csukuangfj/onnxruntime-libs/releases/download/v1.28.2/onnxruntime-android-1.28.2.zip").openConnection().apply {
            connectTimeout = 30_000
            readTimeout = 180_000
        }
        try {
            connection.getInputStream().buffered(1024 * 1024).use { input ->
                partial.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output) }
            }
        } finally {
            (connection as? HttpURLConnection)?.disconnect()
        }
        check(partial.length() == expectedBytes) { "ONNX Runtime 1.28.2 download has an unexpected size: " + partial.length() }
        check(digest(partial) == expectedSha256) { "ONNX Runtime 1.28.2 failed SHA-256 verification." }
        if (target.exists()) target.delete()
        check(partial.renameTo(target)) { "Could not install the verified ONNX Runtime AAR." }
        logger.lifecycle("Downloaded and verified ONNX Runtime 1.28.2 Android AAR.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(downloadOnnxRuntimeAar)
}

// Extract the exact native lib paired with ONNX Runtime 1.28.2's Java/JNI bridge.
// This explicit first-party jniLibs source wins over the incompatible Duix copy.
val extractPinnedOrtNative by tasks.registering {
    dependsOn(downloadOnnxRuntimeAar)
    val output = layout.buildDirectory.file("generated/ort-jni/arm64-v8a/libonnxruntime.so")
    outputs.file(output)
    doLast {
        val target = output.get().asFile
        target.parentFile.mkdirs()
        ZipFile(onnxRuntimeAar.asFile).use { aar ->
            val entry = aar.getEntry("jni/arm64-v8a/libonnxruntime.so")
                ?: error("Pinned ONNX Runtime AAR has no arm64-v8a libonnxruntime.so")
            aar.getInputStream(entry).use { input -> target.outputStream().buffered().use { input.copyTo(it) } }
        }
        check(target.isFile && target.length() > 0L) { "Could not extract pinned ONNX Runtime native library." }
        logger.lifecycle("Extracted pinned ONNX Runtime 1.28.2 arm64 native library ahead of Duix SDK libraries.")
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(extractPinnedOrtNative)
}
dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Declare the app-pinned ONNX Runtime before duix-sdk, which bundles a
    // duplicate native libonnxruntime.so. packaging.pickFirst keeps one copy.
    implementation(files("libs/onnxruntime-android-1.28.2.aar"))
    implementation(project(":duix-sdk"))
    implementation("com.google.android.exoplayer:exoplayer:2.14.2")
    // Offline multilingual Whisper ASR for Hindi, English and Gujarati creator captions.
    implementation("dev.ffmpegkit-maintained:whisper-android:1.0.0")
    // AndroidX Media3 offline video transformation and GPU effect pipeline.
    implementation("androidx.media3:media3-transformer:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-common:1.11.1")
    // Audio-only WebRTC media engine for ChatWork-owned VoIP calls (BSD-3-Clause upstream).
    implementation("io.github.webrtc-sdk:android:150.7871.09")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    // OpenUI-Phone Compose dialer port: lifecycle-aware state and ViewModel APIs.
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("io.github.sceneview:sceneview:4.18.0")
    // User-started JARVIS AI Vision: CameraX preview + on-device ML Kit analysis.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:object-detection:17.0.2")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    // Hindi screen OCR uses ML Kit Devanagari script recognition when Hindi is selected.
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    // Gujarati script OCR uses local Tesseract with a verified on-demand model.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    // Vosk Android offline speech recognition; used only by the wake-word engine.
    // Match Alpha Cephei's official Android demo: Vosk AAR plus its JNA runtime.
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    implementation("com.alphacephei:vosk-android:0.3.75@aar")

    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.google.mediapipe:tasks-audio:1.2.2")
    implementation("com.airbnb.android:lottie:6.7.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.firebase:firebase-messaging:24.1.2")
    // One pinned ONNX Runtime 1.28.2 dependency is declared first above.
    // Official Sherpa Android text frontend; embeds its own espeak-ng data.
    // Use the checksum-verified official Sherpa Android AAR downloaded by preBuild.
    implementation(files(sanitizedSherpaAar))
    // Piper phonemizer remains a separate Java/native dependency.
    implementation("com.github.csukuangfj.piper-phonemize:piper-phonemize:v1.6.1")
    implementation("commons-net:commons-net:3.11.1")
    implementation("org.apache.commons:commons-compress:1.27.1")
    // Local PDF text extraction; no document bytes are uploaded.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")

    // Pure JVM tests for routing and task-safety decisions.
    testImplementation("junit:junit:4.13.2")
    // Use a functional org.json implementation in local JVM protocol tests (Android stubs throw by default).
    testImplementation("org.json:json:20240303")
}


// Pinned Saient Wan2.1 Vulkan executable. Model weights remain a separate
// 4.73 GB first-run download; only the arm64 runtime is packaged in the APK.
val wanEngineOutput = layout.buildDirectory.file("generated/wan-jni/arm64-v8a/libquartz-wan.so")
val downloadWanVideoEngine by tasks.registering {
    outputs.file(wanEngineOutput)
    doLast {
        val target = wanEngineOutput.get().asFile
        val expectedBytes = 82_749_840L
        val expectedSha256 = "7f18eb1337e70bc69cbbd21adfe7a7bfe56401e50c33c7a41747104f6bfa49ca"
        fun digest(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered(1024 * 1024).use { input ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    md.update(buffer, 0, count)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
        if (target.isFile && target.length() == expectedBytes && digest(target) == expectedSha256) {
            logger.lifecycle("Verified cached Saient Wan2.1 Android engine.")
            return@doLast
        }
        target.parentFile.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        partial.delete()
        val url = URL("https://raw.githubusercontent.com/SaientAI/saient/73073fd7fe17dc565b33a148e42282bcc1eb926c/engine/arm64-v8a/libquartz-wan.so")
        val connection = url.openConnection().apply {
            connectTimeout = 30_000
            readTimeout = 120_000
        }
        try {
            connection.getInputStream().buffered(1024 * 1024).use { input ->
                partial.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output) }
            }
        } finally {
            (connection as? HttpURLConnection)?.disconnect()
        }
        check(partial.length() == expectedBytes) {
            "Saient Wan engine download has an unexpected size: " + partial.length()
        }
        check(digest(partial) == expectedSha256) {
            "Saient Wan engine failed SHA-256 verification."
        }
        if (target.exists()) target.delete()
        check(partial.renameTo(target)) { "Could not install the verified Saient Wan engine." }
        logger.lifecycle("Downloaded and verified Saient Wan2.1 Android engine.")
    }
}


// Qwen3-TTS is built as an isolated native CMake project so its GGML targets
// cannot collide with the app's existing llama.cpp GGML targets. The upstream
// Android port currently supports arm64-v8a / API 31+ only.
val qwenNativeBuildDir = layout.buildDirectory.dir("qwen3-native")
val qwenNativeOutput = layout.buildDirectory.dir("generated/qwen3-jni/arm64-v8a/libqwen3_tts_jni.so")
val configureQwenNative by tasks.registering(Exec::class) {
    val qwenSource = layout.projectDirectory.dir("../qwen3-native")
    inputs.dir(qwenSource)
    inputs.dir(layout.projectDirectory.dir("../external/qwen3-tts.cpp"))
    outputs.dir(qwenNativeBuildDir)
    doFirst {
        val qwenSubmodule = layout.projectDirectory.dir("../external/qwen3-tts.cpp").asFile
        check(qwenSubmodule.resolve("ggml/CMakeLists.txt").isFile) {
            "Qwen3-TTS source is missing. Run: git submodule update --init --recursive"
        }
    }
    commandLine(
        "cmake", "-S", qwenSource.asFile.absolutePath,
        "-B", qwenNativeBuildDir.get().asFile.absolutePath,
        "-DCMAKE_TOOLCHAIN_FILE=${android.ndkDirectory.absolutePath}/build/cmake/android.toolchain.cmake",
        "-DANDROID_ABI=arm64-v8a",
        "-DANDROID_PLATFORM=android-31",
        "-DANDROID_STL=c++_shared",
        "-DCMAKE_BUILD_TYPE=Release"
    )
}
val buildQwenNative by tasks.registering(Exec::class) {
    dependsOn(configureQwenNative)
    outputs.file(qwenNativeOutput)
    commandLine(
        "cmake", "--build", qwenNativeBuildDir.get().asFile.absolutePath,
        "--target", "qwen3_tts_jni", "--config", "Release", "--parallel", "2"
    )
    doLast {
        val source = qwenNativeBuildDir.get().file("jni/arm64-v8a/libqwen3_tts_jni.so").asFile
        check(source.isFile) { "Qwen3-TTS native build did not produce libqwen3_tts_jni.so" }
        val target = qwenNativeOutput.get().asFile
        target.parentFile.mkdirs()
        source.copyTo(target, overwrite = true)
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(buildQwenNative)
}


// QVAC's C++17 TTS stack provides Android-native Chatterbox, CosyVoice3 and
// Parler engines. Build it in a separate CMake graph with its matching pinned
// fabric GGML source so its target names cannot collide with llama.cpp/Qwen.
val qvacRepo = layout.projectDirectory.dir("../external/qvac-fabric-speech.cpp").asFile
val qvacTtsSource = File(qvacRepo, "engines/tts")
val qvacGgmlSource = layout.projectDirectory.dir("../external/qvac-fabric-llm.cpp/ggml").asFile
val sentencePieceSource = layout.projectDirectory.dir("../external/sentencepiece").asFile
val qvacNativeBuildDir = layout.buildDirectory.dir("qvac-native")
val qvacNativeOutput = layout.buildDirectory.file("generated/qvac-jni/arm64-v8a/libworkly_qvac_tts_jni.so")

val stageQvacTtsSource by tasks.registering {
    inputs.dir(qvacTtsSource)
    inputs.dir(qvacGgmlSource)
    inputs.dir(sentencePieceSource)
    doLast {
        check(File(qvacTtsSource, "CMakeLists.txt").isFile) {
            "QVAC TTS source submodule is missing. Run: git submodule update --init --recursive"
        }
        check(File(qvacGgmlSource, "CMakeLists.txt").isFile) {
            "QVAC fabric GGML submodule is missing. Run: git submodule update --init --recursive"
        }
        check(File(sentencePieceSource, "CMakeLists.txt").isFile) {
            "SentencePiece submodule is missing. Run: git submodule update --init --recursive"
        }
        val ggmlLink = File(qvacTtsSource, "ggml")
        if (Files.isSymbolicLink(ggmlLink.toPath())) {
            Files.delete(ggmlLink.toPath())
        } else if (ggmlLink.exists()) {
            check(ggmlLink.isDirectory && File(ggmlLink, "CMakeLists.txt").isFile) {
                "Unexpected QVAC engines/tts/ggml path; refusing to overwrite it."
            }
        }
        if (!ggmlLink.exists()) {
            Files.createSymbolicLink(ggmlLink.toPath(), qvacGgmlSource.toPath())
        }

        // The app ships a downloaded, verified reference WAV plus the S3Tok
        // and CAM++ GGUF companions. QVAC's upstream constructor currently
        // insists on a pre-baked voice.gguf even when reference_audio is
        // supplied; that is redundant because the reference path overwrites
        // all four baked voice tensors before first synthesis. Make that
        // baked voice optional only for the explicit reference-audio path.
        val cosyvoiceEngine = File(qvacTtsSource, "src/cosyvoice_engine.cpp")
        check(cosyvoiceEngine.isFile) { "QVAC CosyVoice native engine source is missing." }
        val engineSource = Files.readString(cosyvoiceEngine.toPath())
        val oldVoiceBlock = """        require(voice_path, "voice.gguf");"""
        val newVoiceBlock = """        if (voice_path.empty() && opts.reference_audio.empty()) {
            require(voice_path, "voice.gguf");
        }"""
        val oldLoadBlock = """        // voice.gguf: read its four tensors into vectors, then free it.
        {
            model_ctx voice_m = cosyvoice_load_gguf(
                voice_path, det::backend_is_cpu(backend) ? backend : nullptr);
            ModelGuard voice_guard(voice_m);
            voice_prompt_stok  = read_i32(voice_m, "voice/prompt_stok");
            voice_prompt_token = read_i32(voice_m, "voice/prompt_token");
            voice_prompt_feat  = read_f32(voice_m, "voice/prompt_feat");
            voice_embedding    = read_f32(voice_m, "voice/embedding");
        }
        voice_mel_len1     = (int)(voice_prompt_feat.size() / 80);
        voice_prompt_text  = cosyvoice_gguf_meta_str(voice_path, "voice.prompt_text", "");"""
        val newLoadBlock = """        // A baked voice is optional when reference_audio is supplied below;
        // that native path computes and replaces all voice tensors at load.
        if (!voice_path.empty()) {
            model_ctx voice_m = cosyvoice_load_gguf(
                voice_path, det::backend_is_cpu(backend) ? backend : nullptr);
            ModelGuard voice_guard(voice_m);
            voice_prompt_stok  = read_i32(voice_m, "voice/prompt_stok");
            voice_prompt_token = read_i32(voice_m, "voice/prompt_token");
            voice_prompt_feat  = read_f32(voice_m, "voice/prompt_feat");
            voice_embedding    = read_f32(voice_m, "voice/embedding");
            voice_mel_len1     = (int)(voice_prompt_feat.size() / 80);
            voice_prompt_text  = cosyvoice_gguf_meta_str(voice_path, "voice.prompt_text", "");
        }"""
        val patched = engineSource
            .replace(oldVoiceBlock, newVoiceBlock)
            .replace(oldLoadBlock, newLoadBlock)
        check(patched.contains(newVoiceBlock) && patched.contains(newLoadBlock)) {
            "Could not apply the CosyVoice reference-only voice patch; upstream source changed."
        }
        if (patched != engineSource) Files.writeString(cosyvoiceEngine.toPath(), patched)
    }
}

val configureQvacNative by tasks.registering(Exec::class) {
    dependsOn(stageQvacTtsSource)
    inputs.dir(layout.projectDirectory.dir("../qvac-native"))
    inputs.dir(qvacTtsSource)
    inputs.dir(qvacGgmlSource)
    inputs.dir(sentencePieceSource)
    outputs.dir(qvacNativeBuildDir)
    commandLine(
        "cmake", "-S", layout.projectDirectory.dir("../qvac-native").asFile.absolutePath,
        "-B", qvacNativeBuildDir.get().asFile.absolutePath,
        "-DQVAC_TTS_ROOT=${qvacTtsSource.absolutePath}",
        "-DSENTENCEPIECE_ROOT=${sentencePieceSource.absolutePath}",
        "-DCMAKE_TOOLCHAIN_FILE=${android.ndkDirectory.absolutePath}/build/cmake/android.toolchain.cmake",
        "-DANDROID_ABI=arm64-v8a",
        "-DANDROID_PLATFORM=android-26",
        "-DANDROID_STL=c++_shared",
        "-DCMAKE_BUILD_TYPE=Release"
    )
}

val buildQvacNative by tasks.registering(Exec::class) {
    dependsOn(configureQvacNative, buildQwenNative)
    inputs.dir(qvacNativeBuildDir)
    inputs.dir(qvacTtsSource)
    inputs.dir(qvacGgmlSource)
    inputs.dir(sentencePieceSource)
    outputs.file(qvacNativeOutput)
    commandLine(
        "cmake", "--build", qvacNativeBuildDir.get().asFile.absolutePath,
        "--target", "workly_qvac_tts_jni", "--config", "Release", "--parallel", "2"
    )
    doLast {
        val source = qvacNativeBuildDir.get().file("jni/arm64-v8a/libworkly_qvac_tts_jni.so").asFile
        check(source.isFile) { "QVAC native build did not produce libworkly_qvac_tts_jni.so" }
        val target = qvacNativeOutput.get().asFile
        target.parentFile.mkdirs()
        source.copyTo(target, overwrite = true)
    }
}
tasks.matching { it.name == "preBuild" }.configureEach {
    dependsOn(buildQvacNative)
}

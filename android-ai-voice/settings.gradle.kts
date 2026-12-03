pluginManagement {
    repositories {
        google()
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
        // Sherpa-ONNX is published on JitPack. Route its group exclusively
        // there so Maven Central rate limits cannot block this dependency.
        exclusiveContent {
            forRepository {
                maven(url = "https://jitpack.io")
            }
            filter {
                includeGroup("com.github.k2-fsa")
                includeGroup("com.github.csukuangfj.piper-phonemize")
                includeGroup("cz.adaptech.tesseract4android")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "ChatWork"
include(":app")

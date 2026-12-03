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
        exclusiveContent {
            forRepository { maven(url = "https://jitpack.io") }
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
include(":app", ":duix-sdk")
project(":duix-sdk").projectDir = file("duix-sdk")

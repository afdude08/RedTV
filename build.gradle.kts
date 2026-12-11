plugins {
    kotlin("jvm") version "2.0.21" apply false
    kotlin("plugin.compose") version "2.0.21" apply false
    id("org.jetbrains.compose") version "1.7.3" apply false
}

// Upstream SmartTube engine (git clones, see README)
val upstreamRoot = (findProperty("upstreamRoot") as String?)?.let { file(it) } ?: file("upstream/MediaServiceCore")
extra["upstreamRoot"] = upstreamRoot

// Android platform jar: used ONLY at compile time so upstream sources type-check.
// At runtime the Windows implementations in :android-shim are used instead.
val androidJar: String = (findProperty("androidJar") as String?)
    ?: System.getenv("LOCALAPPDATA")?.let { "$it/Android/Sdk/platforms/android-35/android.jar" } // Windows
    ?: (System.getenv("ANDROID_HOME") + "/platforms/android-35/android.jar") // macOS (e.g. GitHub's runners)
extra["androidJar"] = androidJar

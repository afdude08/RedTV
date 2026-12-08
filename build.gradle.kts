plugins {
    kotlin("jvm") version "2.0.21" apply false
}

// Upstream SmartTube engine (git clones, see README)
val upstreamRoot = file("upstream/MediaServiceCore")
extra["upstreamRoot"] = upstreamRoot

// Android platform jar: used ONLY at compile time so upstream sources type-check.
// At runtime the Windows implementations in :android-shim are used instead.
val androidJar: String = (findProperty("androidJar") as String?)
    ?: (System.getenv("LOCALAPPDATA") + "/Android/Sdk/platforms/android-35/android.jar")
extra["androidJar"] = androidJar

import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":player"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("net.java.dev.jna:jna-platform:5.14.0") // libmpv and Win32 calls
    implementation("com.google.zxing:core:3.5.3") // the sign-in page's QR code
}

/**
 * The two programs the app runs, shipped inside it: mpv's player library (from the project's mpv folder) and
 * ffmpeg (from -Pffmpeg=<path>, else the one on PATH). They land in the app's resources folder.
 */
val bundleTools by tasks.registering(Copy::class) {
    val ffmpeg = (findProperty("ffmpeg") as String?)?.let { file(it) }
        ?: System.getenv("PATH").split(File.pathSeparator).map { File(it, "ffmpeg.exe") }.firstOrNull { it.isFile }
        ?: error("ffmpeg.exe not found: put it on PATH or pass -Pffmpeg=<path to ffmpeg.exe>")
    val mpv = rootProject.file("mpv/libmpv-2.dll")
    check(mpv.isFile) { "mpv/libmpv-2.dll is missing (the player library)" }
    from(mpv, ffmpeg)
    from(file("chrome-addon")) { into("chrome-addon") } // the "RedTV links" add-on for Chrome
    into(layout.buildDirectory.dir("bundled/windows"))
}

compose.desktop {
    application {
        mainClass = "smarttube.app.MainKt"
        nativeDistributions {
            includeAllModules = true // the engine uses java.net.http, jdk.httpserver, ...
            targetFormats(TargetFormat.Msi)
            packageName = "RedTV"
            packageVersion = "0.1.24"
            description = "RedTV - YouTube without ads (built on SmartTube)"
            vendor = "RedTV"
            appResourcesRootDir.set(layout.buildDirectory.dir("bundled"))
            windows {
                iconFile.set(project.file("icons/smarttube.ico"))
                // For this user only: no admin prompt, installed under the user's AppData
                perUserInstall = true
                dirChooser = false
                menu = true // Start menu entry (Windows also lists apps for its defaults from there)
                menuGroup = "RedTV"
                shortcut = true // desktop shortcut
                // The same for every version, so a new installer replaces the old one (also the SmartTube-named ones before)
                upgradeUuid = "6f1c2b7e-4a8d-4c3e-9b1f-5d2e8a7c3b10"
            }
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(bundleTools) }

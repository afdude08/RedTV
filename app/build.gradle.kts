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

val isMac = System.getProperty("os.name").startsWith("Mac")
/** Compose's name for this Mac's processor in resource folders (macos-arm64 / macos-x64). */
val macArch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "arm64" else "x64"

/**
 * The WebView2 helper (webview2-host), as one self-contained exe: it runs YouTube's PoToken check in a real Edge WebView2,
 * without the user needing .NET installed. Without it the app falls back to headless Edge, which YouTube doesn't trust:
 * videos then stop after their first minute. Windows only.
 */
val publishWebView2Host by tasks.registering(Exec::class) {
    val project = rootProject.file("webview2-host")
    val out = layout.buildDirectory.dir("webview2-host")
    inputs.files(fileTree(project) { exclude("bin/**", "obj/**", "publish/**") })
    outputs.dir(out)
    workingDir = project
    commandLine("dotnet", "publish", "-c", "Release", "-r", "win-x64", "--self-contained", "true",
        "-p:PublishSingleFile=true", "-p:IncludeNativeLibrariesForSelfExtract=true", "-p:EnableCompressionInSingleFile=true",
        "-p:DebugType=none", "-p:GenerateDocumentationFile=false", "-o", out.get().asFile.absolutePath)
}

/**
 * The macOS counterpart of the WebView2 helper (webkit-host/main.swift): runs YouTube's PoToken check in a real
 * WKWebView (Safari's engine), speaking the same JSON-lines protocol. macOS only (needs Xcode's swiftc).
 */
val buildWebKitHost by tasks.registering(Exec::class) {
    val source = rootProject.file("webkit-host/main.swift")
    val out = layout.buildDirectory.file("webkit-host/RedTVWebKitHost")
    inputs.file(source)
    outputs.file(out)
    doFirst { out.get().asFile.parentFile.mkdirs() }
    commandLine("swiftc", "-O", "-swift-version", "5", "-target", (if (macArch == "arm64") "arm64" else "x86_64") + "-apple-macos12",
        "-framework", "AppKit", "-framework", "WebKit", "-o", out.get().asFile.absolutePath, source.absolutePath)
}

/**
 * The programs the app runs, shipped inside it (they land in the app's resources folder):
 * - Windows: mpv's player library (mpv/libmpv-2.dll), ffmpeg.exe (-Pffmpeg=<path>, else the one on PATH),
 *   the WebView2 helper and the Chrome add-on.
 * - macOS: libmpv.2.dylib, ffmpeg and the libraries they use (libs/), from -PmacTools=<dir> (default: mpv-macos,
 *   made by macos/bundle-tools.py), and the WebKit helper.
 */
val bundleTools by tasks.registering(Copy::class) {
    if (isMac) {
        dependsOn(buildWebKitHost)
        val tools = (findProperty("macTools") as String?)?.let { file(it) } ?: rootProject.file("mpv-macos")
        check(File(tools, "libmpv.2.dylib").isFile && File(tools, "ffmpeg").isFile) {
            "$tools must hold libmpv.2.dylib, ffmpeg and libs/ (run macos/bundle-tools.py $tools, or pass -PmacTools=<dir>)"
        }
        from(tools) { include("libmpv.2.dylib", "ffmpeg", "libs/**") }
        from(layout.buildDirectory.dir("webkit-host")) { include("RedTVWebKitHost"); into("webkit") }
        into(layout.buildDirectory.dir("bundled/macos-$macArch"))
    } else {
        dependsOn(publishWebView2Host)
        from(layout.buildDirectory.dir("webview2-host")) { include("*.exe"); into("webview2") }
        val ffmpeg = (findProperty("ffmpeg") as String?)?.let { file(it) }
            ?: System.getenv("PATH").split(File.pathSeparator).map { File(it, "ffmpeg.exe") }.firstOrNull { it.isFile }
            ?: error("ffmpeg.exe not found: put it on PATH or pass -Pffmpeg=<path to ffmpeg.exe>")
        val mpv = rootProject.file("mpv/libmpv-2.dll")
        check(mpv.isFile) { "mpv/libmpv-2.dll is missing (the player library)" }
        from(mpv, ffmpeg)
        from(file("chrome-addon")) { into("chrome-addon") } // the "RedTV links" add-on for Chrome
        into(layout.buildDirectory.dir("bundled/windows"))
    }
}

compose.desktop {
    application {
        mainClass = "smarttube.app.MainKt"
        nativeDistributions {
            includeAllModules = true // the engine uses java.net.http, jdk.httpserver, ...
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg) // each is built only on its own system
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
            macOS {
                bundleID = "app.redtv.desktop"
                dockName = "RedTV"
                appCategory = "public.app-category.entertainment"
                // macOS wants the first number above 0: 0.1.24 on Windows is 1.1.24 here
                packageVersion = "1." + this@nativeDistributions.packageVersion!!.substringAfter('.')
                // The bundled mpv and ffmpeg are Homebrew builds for the build machine's macOS: as old as they allow
                minimumSystemVersion = ((findProperty("macTools") as String?)?.let { file(it) } ?: rootProject.file("mpv-macos"))
                    .resolve("minimum-macos.txt").takeIf { it.isFile }?.readText()?.trim() ?: "14.0"
                // The icon (.icns) is made from smarttube.png by the macOS workflow: -PmacIcon=<file>
                (findProperty("macIcon") as String?)?.let { iconFile.set(file(it)) }
            }
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(bundleTools) }

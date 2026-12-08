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
    implementation("uk.co.caprica:vlcj:4.8.3") // video inside the window, via the installed VLC (libvlc)
}

compose.desktop {
    application {
        mainClass = "smarttube.app.MainKt"
        nativeDistributions {
            includeAllModules = true // the engine uses java.net.http, jdk.httpserver, ...
            targetFormats(TargetFormat.Msi)
            packageName = "SmartTube"
            packageVersion = "0.1.0"
        }
    }
}

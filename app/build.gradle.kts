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

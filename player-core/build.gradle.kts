import com.google.protobuf.gradle.id

plugins {
    `java-library`
    id("com.google.protobuf") version "0.9.5"
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }

// SmartTube's ExoPlayer fork: core (extractors, data sources, utils) + its SABR streaming module.
// Only the loading/parsing side is used on Windows; rendering is done by a desktop player.
val upstreamRoot: File by rootProject.extra
val androidJar: String by rootProject.extra
val exo = File(upstreamRoot.parentFile, "SmartTube/exoplayer-amzn-2.10.6/library")

sourceSets {
    main {
        java.srcDirs(File(exo, "core/src/main/java"), File(exo, "sabr/src/main/java"))
        (this as ExtensionAware).extensions.getByName<SourceDirectorySet>("proto")
            .srcDir(File(exo, "sabr/src/main/proto"))
    }
}

dependencies {
    api(project(":engine"))
    compileOnly(files(androidJar))
    compileOnly("org.checkerframework:checker-qual:2.5.0")
    compileOnly("org.checkerframework:checker-compat-qual:2.5.5")
    api("com.google.protobuf:protobuf-javalite:3.17.3")
}

protobuf {
    protoc { artifact = "com.google.protobuf:protoc:3.17.3" }
    generateProtoTasks {
        all().configureEach {
            builtins { named("java") { option("lite") } }
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xmaxerrs", "500", "-nowarn"))
}

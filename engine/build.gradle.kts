plugins { kotlin("jvm") }

kotlin { jvmToolchain(21) }

val upstreamRoot: File by rootProject.extra
val androidJar: String by rootProject.extra
val shared = File(upstreamRoot, "SharedModules")

// Android-only libraries (AARs): their classes are needed to compile upstream sources,
// never at runtime on Windows.
val aar by configurations.creating { isTransitive = false }
dependencies {
    aar("androidx.webkit:webkit:1.11.0@aar")
    aar("androidx.core:core:1.9.0@aar")
    aar("androidx.core:core-ktx:1.12.0@aar")
    aar("androidx.appcompat:appcompat:1.2.0@aar")
    aar("androidx.preference:preference:1.1.0@aar")
    aar("org.chromium.net:cronet-api:105.5195.68@aar")
    aar("org.chromium.net:cronet-embedded:105.5195.68@aar")
    aar("com.localebro:okhttpprofiler:1.0.8@aar")
}
val aarClassesDir = layout.buildDirectory.dir("aar-classes")
val extractAars by tasks.registering {
    inputs.files(aar)
    outputs.dir(aarClassesDir)
    doLast {
        val out = aarClassesDir.get().asFile
        out.deleteRecursively(); out.mkdirs()
        aar.files.forEach { f ->
            project.copy {
                from(project.zipTree(f)) { include("classes.jar") }
                into(out)
                rename { f.nameWithoutExtension + ".jar" }
            }
        }
    }
}

sourceSets {
    main {
        java.srcDirs(
            File(shared, "sharedutils/src/main/java"),
            File(shared, "commons-io-2.8.0/src/main/java"),
            File(upstreamRoot, "mediaserviceinterfaces/src/main/java"),
            File(upstreamRoot, "youtubeapi/src/main/java"),
        )
        kotlin.srcDirs(
            File(shared, "sharedutils/src/main/java"),
            File(upstreamRoot, "mediaserviceinterfaces/src/main/java"),
            File(upstreamRoot, "youtubeapi/src/main/java"),
        )
        java.srcDir("src/main/java")
        // Android UI dialogs: not part of the engine on Windows
        java.exclude("com/liskovsoft/sharedutils/dialogs/**")
        kotlin.exclude("com/liskovsoft/sharedutils/dialogs/**")
        // Replaced by engine/src/main/java's own (search filters in any combination)
        java.exclude { it.file.absolutePath.startsWith(upstreamRoot.absolutePath) && it.relativePath.pathString == "com/liskovsoft/youtubeapi/search/SearchFilterHelper.java" }
        resources.srcDirs(File(upstreamRoot, "youtubeapi/src/main/assets"))
    }
}

dependencies {
    // Windows implementations of android.* first, so they win over android.jar
    api(project(":android-shim"))
    compileOnly(files(androidJar))
    compileOnly(files(extractAars).asFileTree.matching { include("*.jar") })
    compileOnly("com.google.net.cronet:cronet-okhttp:0.1.0") { isTransitive = false }
    compileOnly("info.guardianproject.netcipher:netcipher:2.1.0") { isTransitive = false }

    api("androidx.annotation:annotation:1.1.0")
    api("com.google.code.findbugs:jsr305:3.0.2")
    api("com.squareup.okhttp3:okhttp:3.12.13")
    // Okio 2 is binary compatible with OkHttp 3.12 and has the Kotlin extensions upstream uses
    api("com.squareup.okio:okio:2.10.0")
    api("com.squareup.okhttp3:okhttp-dnsoverhttps:3.12.13")
    api("com.squareup.okhttp3:logging-interceptor:3.12.13")
    api("com.squareup.okhttp3:okhttp-brotli:4.1.0")
    api("com.squareup.retrofit2:retrofit:2.5.0")
    api("com.squareup.retrofit2:converter-gson:2.5.0")
    // Newer than upstream's 2.8.2 (the Windows WebView uses JsonParser.parseString); backward compatible
    api("com.google.code.gson:gson:2.14.0")
    api("com.jayway.jsonpath:json-path:2.4.0")
    api("io.reactivex.rxjava2:rxjava:2.2.21")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
    api("com.github.florianingerl.util:regex:1.1.11")
    api("com.grack:nanojson:1.7")
    api("com.jakewharton:disklrucache:2.0.2")
    api("dnsjava:dnsjava:2.1.9")
}

tasks.named("compileKotlin") { dependsOn(extractAars) }
tasks.withType<JavaCompile>().configureEach {
    dependsOn(extractAars)
    options.encoding = "UTF-8"
    options.compilerArgs.add("-Xmaxerrs"); options.compilerArgs.add("2000")
}

// Upstream pins OkHttp 3.12 (okhttp-brotli would otherwise pull in 4.x)
configurations.all {
    resolutionStrategy.force(
        "com.squareup.okhttp3:okhttp:3.12.13",
        "com.squareup.okhttp3:logging-interceptor:3.12.13",
        "com.squareup.okhttp3:okhttp-dnsoverhttps:3.12.13",
    )
}

// Placeholder android.* classes for runtime: everything the shim doesn't implement is taken from
// the SDK's API-stub jar (AOSP, Apache 2.0). They only throw if actually called; their job is to let
// upstream classes that mix engine and UI code load on Windows. Shim classes always win.
val androidStubs by tasks.registering(Jar::class) {
    archiveFileName.set("android-stubs.jar")
    destinationDirectory.set(layout.buildDirectory.dir("android-stubs"))
    val shimClasses = project(":android-shim").layout.buildDirectory.dir("classes/java/main")
    dependsOn(":android-shim:compileJava")
    inputs.dir(shimClasses)
    from(zipTree(androidJar)) {
        include("android/**", "androidx/**")
        exclude {
            !it.isDirectory && shimClasses.get().file(it.path).asFile.exists()
        }
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}
dependencies {
    runtimeOnly(files(androidStubs))
}

plugins { `java-library` }

java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }

dependencies {
    api("io.reactivex.rxjava2:rxjava:2.2.21")
    api("com.google.code.gson:gson:2.14.0")
    // V8 engine for the desktop (stands in for J2V8 used on Android); its native part for the system building the app
    api("com.caoccao.javet:javet:4.1.2")
    val os = System.getProperty("os.name")
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    runtimeOnly("com.caoccao.javet:javet-v8-" + when {
        os.startsWith("Mac") -> if (arm) "macos-arm64" else "macos-x86_64"
        os.startsWith("Linux") -> if (arm) "linux-arm64" else "linux-x86_64"
        else -> "windows-x86_64"
    } + ":4.1.2")
}

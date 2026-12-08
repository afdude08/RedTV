plugins { `java-library` }

java { toolchain { languageVersion.set(JavaLanguageVersion.of(21)) } }

dependencies {
    api("io.reactivex.rxjava2:rxjava:2.2.21")
    api("com.google.code.gson:gson:2.14.0")
    // V8 engine for Windows (stands in for J2V8 used on Android)
    api("com.caoccao.javet:javet:4.1.2")
    runtimeOnly("com.caoccao.javet:javet-v8-windows-x86_64:4.1.2")
}

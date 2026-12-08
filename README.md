# SmartTube for Windows (prototype)

A Windows port of [SmartTube](https://github.com/yuliskov/SmartTube) that reuses SmartTube's own
YouTube engine, [MediaServiceCore](https://github.com/yuliskov/MediaServiceCore), **unchanged**.
Only the Android platform underneath is replaced, so engine fixes made for Android carry over.

## Layout

| Module | What it is |
|---|---|
| `upstream/MediaServiceCore` | git clone of the engine (+ SharedModules submodule). Not committed here. |
| `android-shim` | Windows implementations of the few `android.*` / `androidx.*` / RxAndroid / J2V8 classes the engine really uses at runtime: `Context` (data in `%APPDATA%\SmartTube`), `SharedPreferences` (properties files), `Log`, `Uri`, `Base64`, `Handler`, `AssetManager` (assets = classpath resources), and `com.eclipsesource.v8.V8` backed by [Javet](https://github.com/caoccao/Javet) (V8 for Windows x64). |
| `engine` | Compiles the upstream sources for the desktop JVM. `android.jar` and a few AARs are used **at compile time only**; at runtime the shim classes win and the remaining Android API classes are placeholders that only throw if actually called (UI code the engine shares with the app). |
| `cli` | Step 1 proof: command-line test of search and stream resolution. |

## Build & run

Requires JDK 21 and the Android SDK platform 35 jar (for compiling only; path override: `-PandroidJar=...`).

```
git clone --recurse-submodules https://github.com/yuliskov/MediaServiceCore upstream/MediaServiceCore
gradlew :cli:installDist
cli\build\install\cli\bin\cli.bat                    # search "smarttube" + check first video's streams
cli\build\install\cli\bin\cli.bat search lofi radio
cli\build\install\cli\bin\cli.bat formats <videoId>
cli\build\install\cli\bin\cli.bat play <videoId>     # plays with ffplay if it's on PATH
```

Log level: `set JAVA_OPTS=-Dsmarttube.log=d` (v/d/i/w/e).

## Status (step 1)

- [x] Engine compiles on the desktop JVM with no source changes
- [x] Search / browse requests work
- [x] Video info + formats, n-param challenge solved by the engine's V8 solver (Javet), stream bytes download (HTTP 206)
- [ ] SABR playback: adaptive formats now usually come as SABR; Android plays them with the SABR source in SmartTube's ExoPlayer fork (`exoplayer-amzn-2.10.6/.../source/sabr`). Windows needs an equivalent (port that SABR loader into a local proxy feeding mpv/ffmpeg, or into the desktop player).
- [ ] PoToken via WebView -> WebView2/JCEF (not needed for the requests above yet)
- [ ] Sign-in, desktop UI (Compose for Desktop), installer (jpackage)

## Known small issues

- `FileHelpers: Unable to rename *.tmp` - on Windows `File.renameTo` won't replace a file that's still open; harmless for now (cache write skipped).

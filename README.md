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
| `player-core` | SmartTube's ExoPlayer fork (core + `library/sabr`, incl. its protobufs) compiled for the desktop JVM: the SABR request/UMP parsing code, unchanged. |
| `player` | `SabrSession` / `SabrTrackLoader`: drives a SABR session with that code and writes each track's container bytes (init + media segments) to a stream. `SabrPlayer`: loaders -> `TrackPipe` -> `LocalStreamServer` (127.0.0.1) -> ffmpeg (joins video + audio, no re-encode) -> ffplay window. The desktop app will swap ffplay for embedded mpv. |
| `cli` | Command-line tests: search, stream resolution, `sabr` download test. |

`android-shim` also has an Edge-backed `android.webkit.WebView` (`windows/cdp/EdgeBrowser`): a tab of a hidden headless
Microsoft Edge driven over the DevTools protocol, so the engine's PoToken generators run unchanged.

## Build & run

Requires JDK 21 and the Android SDK platform 35 jar (for compiling only; path override: `-PandroidJar=...`).

```
git clone --recurse-submodules https://github.com/yuliskov/MediaServiceCore upstream/MediaServiceCore
gradlew :cli:installDist
cli\build\install\cli\bin\cli.bat                    # search "smarttube" + check first video's streams
cli\build\install\cli\bin\cli.bat search lofi radio
cli\build\install\cli\bin\cli.bat formats <videoId>
cli\build\install\cli\bin\cli.bat play <videoId>     # opens a player window (needs ffmpeg + ffplay on PATH)
cli\build\install\cli\bin\cli.bat sabr <videoId> 20  # SABR download test into build\sabr-test
```

Log level: `set JAVA_OPTS=-Dsmarttube.log=d` (v/d/i/w/e).

## Status (step 1)

- [x] Engine compiles on the desktop JVM with no source changes
- [x] Search / browse requests work
- [x] Video info + formats, n-param challenge solved by the engine's V8 solver (Javet), stream bytes download (HTTP 206)

## Status (step 2: SABR)

- [x] SmartTube's ExoPlayer fork + SABR module compile for the desktop JVM, no source changes
- [x] SABR session runs: 1080p60 H.264 + Opus downloaded and decoded (`cli sabr <videoId> [sec] [maxHeight]`)
- [x] Engine's TV PoToken generator runs in the Edge-backed WebView (BotGuard, GenerateIT, token minted)
- [ ] **Blocked:** BotGuard rates the headless-Edge run as untrusted (128-char tokens; trusted ones are <= 120), so the SABR
      server stops after ~40-70 s with `PoToken error: PENDING`. Open question for the maintainer - see below.
- [x] Player window: 1080p60 + audio plays from SABR (`cli play <videoId>`); verified headless with `-Dsmarttube.record=out.mkv`
- [ ] Seeking, pause/quality controls, embedded mpv instead of ffplay
- [ ] Sign-in, desktop UI (Compose for Desktop), installer (jpackage)

## Known small issues

- `FileHelpers: Unable to rename *.tmp` - on Windows `File.renameTo` won't replace a file that's still open; harmless for now (cache write skipped).

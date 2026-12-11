# RedTV: SmartTube for Windows (prototype)

RedTV is a Windows port of [SmartTube](https://github.com/yuliskov/SmartTube) that reuses SmartTube's own
YouTube engine, [MediaServiceCore](https://github.com/yuliskov/MediaServiceCore), **unchanged** (one class,
`SearchFilterHelper`, is replaced in `engine/src`, so search filters work in any combination).
Only the Android platform underneath is replaced, so engine fixes made for Android carry over.

## Layout

| Module | What it is |
|---|---|
| `upstream/MediaServiceCore` | git clone of the engine (+ SharedModules submodule). Not committed here. |
| `android-shim` | Windows implementations of the few `android.*` / `androidx.*` / RxAndroid / J2V8 classes the engine really uses at runtime: `Context` (data in `%APPDATA%\SmartTube`), `SharedPreferences` (properties files), `Log`, `Uri`, `Base64`, `Handler`, `AssetManager` (assets = classpath resources), and `com.eclipsesource.v8.V8` backed by [Javet](https://github.com/caoccao/Javet) (V8 for Windows x64). |
| `engine` | Compiles the upstream sources for the desktop JVM. `android.jar` and a few AARs are used **at compile time only**; at runtime the shim classes win and the remaining Android API classes are placeholders that only throw if actually called (UI code the engine shares with the app). |
| `player-core` | SmartTube's ExoPlayer fork (core + `library/sabr`, incl. its protobufs) compiled for the desktop JVM: the SABR request/UMP parsing code, unchanged. |
| `player` | `SabrSession` / `SabrTrackLoader`: drives a SABR session with that code and writes each track's container bytes (init + media segments) to a stream. `SabrPlayer`: loaders -> `TrackPipe` -> `LocalStreamServer` (127.0.0.1) -> ffmpeg (joins video + audio, no re-encode). `SabrStream` = that pipeline as one fragmented MP4 stream starting at any time (seeking = a new stream). `SabrPlayer` plays it in an ffplay window (CLI). |
| `cli` | Command-line tests: search, stream resolution, `sabr` download test. |
| `app` | The desktop app (Compose for Desktop): Home / Search / Subscriptions / History / Trending / Music / Gaming / News rows and grids from the engine, channel and playlist pages, sign-in with a code, and the player inside the window: `SabrStream` -> [mpv](https://mpv.io) (libmpv, via JNA) drawing into the window. Log: `%APPDATA%\SmartTube\logs\app.log`. |

`android-shim` also has an `android.webkit.WebView` for the engine's PoToken generators, which run unchanged:

- **Microsoft Edge WebView2** (preferred): `webview2-host/` is a small C# helper (`SmartTubeWebView2Host.exe`) hosting
  genuine embedded WebView2 views in a window that is never shown, with its own profile in `%APPDATA%\SmartTube\webview2`.
  The Java side (`windows/webview/WebView2Backend`) drives it with JSON lines over stdin/stdout - no DevTools protocol,
  no automation switches. It keeps its real Windows Edge user agent: the generators' Fire TV / macOS user-agent
  overrides are ignored (opt back in with `-Dsmarttube.webview.userAgent=app`).
- **Headless Edge** (fallback, `windows/cdp/CdpBackend`): a tab of a hidden headless Edge driven over the DevTools
  protocol. Used when the helper isn't built, or with `-Dsmarttube.webview=edge`. BotGuard rates it untrusted.

## Build & run

Requires JDK 21, the .NET 10 SDK, the WebView2 runtime (part of Windows 11), ffmpeg on PATH, `libmpv-2.dll`
(64-bit, for the app's player: put it in `mpv\` here; builds: https://github.com/shinchiro/mpv-winbuild-cmake/releases,
the `mpv-dev-x86_64` archive) and the Android SDK platform 35 jar
(for compiling only; path override: `-PandroidJar=...`).

```
git clone --recurse-submodules https://github.com/yuliskov/MediaServiceCore upstream/MediaServiceCore
dotnet build -c Release webview2-host
gradlew :cli:installDist
cli\build\install\cli\bin\cli.bat                    # search "smarttube" + check first video's streams
cli\build\install\cli\bin\cli.bat search lofi radio
cli\build\install\cli\bin\cli.bat formats <videoId>
cli\build\install\cli\bin\cli.bat play <videoId>     # opens a player window (needs ffmpeg + ffplay on PATH)
cli\build\install\cli\bin\cli.bat sabr <videoId> 20  # SABR download test into build\sabr-test

gradlew :app:run                                     # the desktop app
gradlew :app:createDistributable                     # -> app\build\compose\binaries\main\app\SmartTube\SmartTube.exe
```

Log level: `set JAVA_OPTS=-Dsmarttube.log=d` (v/d/i/w/e).

## macOS (Apple Silicon)

Built by GitHub Actions (`.github/workflows/macos.yml`, on a `macos-15` runner, Apple Silicon): run it from the Actions tab, or push a
tag named `mac-*` (from any branch). The run's artifact is `RedTV-<version>-arm64.dmg`. What differs from Windows:

| | Windows | macOS |
|---|---|---|
| Engine sources | `upstream/` (local clones) | `ci/fetch-upstream.sh`: the pinned commits + `ci/MediaServiceCore.patch` (refresh both when the engine changes) |
| mpv, ffmpeg | `mpv/libmpv-2.dll`, `ffmpeg.exe` | Homebrew's, with all their libraries, made portable by `macos/bundle-tools.py` into `mpv-macos/` |
| Video | mpv draws into the canvas's window (`wid`) | mpv's OpenGL render API; frames drawn by Compose (`MacVideo.kt`): AWT components have no native view to embed into on macOS |
| PoToken web view | Edge WebView2 (`webview2-host`, C#) | WKWebView (`webkit-host/main.swift`, same JSON-lines protocol) |
| Data | `%APPDATA%\RedTV` | `~/Library/Application Support/RedTV` |
| Fullscreen / keep awake | Win32 window style / `SetThreadExecutionState` | system full screen / `caffeinate -i` |
| New-video alerts | tray notice (click plays it) | Notification Center (no click action) |
| Not on macOS | | Chrome links add-on, voice-typing button (macOS Dictation works in the search box) |

Needs the macOS version the runner's Homebrew libraries are built for (macos-15 runner: macOS 15 Sequoia or newer;
the build reads it from the libraries and writes it into the app). It's signed ad hoc, not with an Apple Developer ID,
so the first time macOS refuses to open it: System Settings > Privacy & Security > "Open Anyway". If macOS still
blocks a part of it, `xattr -dr com.apple.quarantine /Applications/RedTV.app` in Terminal clears the download mark.

## Status (step 1)

- [x] Engine compiles on the desktop JVM with no source changes
- [x] Search / browse requests work
- [x] Video info + formats, n-param challenge solved by the engine's V8 solver (Javet), stream bytes download (HTTP 206)

## Status (step 2: SABR)

- [x] SmartTube's ExoPlayer fork + SABR module compile for the desktop JVM, no source changes
- [x] SABR session runs: 1080p60 H.264 + Opus downloaded and decoded (`cli sabr <videoId> [sec] [maxHeight]`)
- [x] Engine's TV PoToken generator runs in the Edge-backed WebView (BotGuard, GenerateIT, token minted)
- [x] Full-length streaming with WebView2: tokens are 120 chars (trusted) and SABR keeps going past the old
      ~70 s stop (tested to 197 s video / 750 s audio of an 862 s video, no `PoToken error: PENDING`).
      Headless Edge gave 128-char (untrusted) tokens and stopped at ~40-70 s.
- [x] Player window: 1080p60 + audio plays from SABR (`cli play <videoId>`); verified headless with `-Dsmarttube.record=out.mkv`
- [x] Sign-in with a Google account (`cli signin` / `account` / `signout`, TV device code at yt.be/activate)
- [ ] Installer (jpackage MSI)

## Status (step 3: app window)

- [x] Window with a sidebar: Home, Search, Subscriptions, History, Trending, Music, Gaming, News, Account
- [x] Rows (several groups) or a grid that loads more while scrolling (one group); thumbnails, durations, watch progress
- [x] Channel and playlist pages with a back button; videos play in the SABR player window, with a Stop button
- [x] Sign in / sign out inside the app (code at yt.be/activate)
- [x] Player inside the app window (mpv; was VLC, whose sound ran out of step): pause, seek bar, -10/+10 s, quality 144p-2160p, volume, fullscreen
      (keys: Space/K, Left/Right, Up/Down, F, Esc; click = pause, double-click = fullscreen)
- [x] Live streams: HLS (the TV client gives live SABR only, so the HLS playlist comes from the VISIONOS client),
      one variant at a time so the sound plays and the quality menu works (`cli clients <videoId>` shows each client's answer)
- [x] Like / dislike buttons with counts (dislikes from Return YouTube Dislike when YouTube hides them)
- [x] Comments panel: comments, replies, liking a comment
- [x] Screen off (moon button or B): black screen, sound only; the PC stays awake while it plays, the display may turn off.
      A click or any key brings the picture back at the same second
- [ ] Posting comments and replies: the TV API the sign-in belongs to has none ("Open the YouTube mobile app to add
      comments and replies"); would need the YouTube Data API with its own OAuth client
- [x] Settings page (saved in %APPDATA%/SmartTube/settings.properties): default quality and speed, autoplay,
      captions and their language, SponsorBlock and its categories
- [x] Sleep timer (15 min to 2 h, sound fades out over the last 30 s, or at the end of the video)
- [x] Playback speed 0.25x-2x (remembered)
- [x] SponsorBlock: skips the chosen segment kinds once each, marks them green on the seek bar
- [x] Captions (CC / C key): the video's own, or a machine translation (YouTube sometimes refuses those: HTTP 429)
- [x] Autoplay: the playlist's next video or YouTube's "up next", after a 5 s countdown (Play now / Cancel)
- [x] Subscribe button in the player; chapters marked on the seek bar, the current one named by the time

## Known small issues

- `FileHelpers: Unable to rename *.tmp` - on Windows `File.renameTo` won't replace a file that's still open; harmless for now (cache write skipped).

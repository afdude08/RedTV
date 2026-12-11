package smarttube.app

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.DataInputStream
import java.io.File

/**
 * YouTube links clicked anywhere (Discord, email, a website) play in SmartTube, through the "SmartTube links" add-on
 * for Chrome (app/chrome-addon). Windows sends web links to the default browser; the add-on spots YouTube ones there
 * and hands them to this app with Chrome's native messaging: Chrome starts SmartTube.exe with the add-on's address as
 * its argument, sends the link on its input, and reads the answer on its output.
 */
object ChromeLinks {
    private const val HOST = "app.smarttube.links"
    /** The add-on's ID (fixed by the "key" in its manifest.json). */
    private const val ADDON_ID = "gkgoimhahhkcjdlihfflldckfefiiogp"
    private val seenFile = File(android.content.Context.homeDir(), "chrome-addon.seen")

    /** This app's own .exe (null when not running as the installed app, e.g. from Gradle). */
    val exe: String? get() = ProcessHandle.current().info().command().orElse(null)
        ?.takeIf { it.endsWith("RedTV.exe", ignoreCase = true) }

    /** The add-on's folder (the one to pick in Chrome's "Load unpacked"). */
    val addonDir: File? get() = listOfNotNull(
        System.getProperty("compose.application.resources.dir")?.let { File(it, "chrome-addon") },
        File("chrome-addon"), File("app/chrome-addon"),
    ).firstOrNull { File(it, "manifest.json").isFile }?.absoluteFile

    /** True when the add-on has sent a link (so it's installed and working). */
    val addonWorks: Boolean get() = seenFile.isFile

    /** Started by Chrome for the add-on (Windows only: the add-on's set-up is Windows' registry). */
    fun isAddonCall(args: Array<String>) = windows.Platform.WINDOWS && args.any { it.startsWith("chrome-extension://") }

    /** Take one link from the add-on: give it to the open SmartTube, or start one with it; then answer. */
    fun serveAddon() {
        val input = DataInputStream(System.`in`)
        val reply = runCatching {
            val size = Integer.reverseBytes(input.readInt())
            require(size in 1..65536)
            val message = String(input.readNBytes(size), Charsets.UTF_8)
            val url = jsonString(message, "url") ?: error("no url")
            require(Links.parse(url) != null) { "not a YouTube link" }
            runCatching { seenFile.parentFile.mkdirs(); seenFile.writeText(url) }
            if (!Instance.handOff(url)) {
                // Not open yet: start it with the link (it outlives this one, which Chrome closes after the answer)
                val me = exe ?: error("not the installed app")
                ProcessBuilder(me, url).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            }
            """{"ok":true}"""
        }.getOrElse { """{"ok":false,"error":${quote(it.message ?: it.toString())}}""" }
        val bytes = reply.toByteArray(Charsets.UTF_8)
        System.out.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(bytes.size).array())
        System.out.write(bytes)
        System.out.flush()
    }

    /** At start: tell Chrome (and Edge) where SmartTube is, and take away the old "SmartTube as a browser" entries. */
    fun setUp() {
        if (!windows.Platform.WINDOWS) return
        val exe = exe ?: return
        runCatching {
            val manifest = File(android.content.Context.homeDir(), "chrome-host.json")
            manifest.parentFile.mkdirs()
            manifest.writeText(
                """{"name":"$HOST","description":"RedTV app for Windows","path":${quote(exe)},""" +
                    """"type":"stdio","allowed_origins":["chrome-extension://$ADDON_ID/"]}"""
            )
            for (browser in listOf("Google\\Chrome", "Microsoft\\Edge")) {
                val key = "Software\\$browser\\NativeMessagingHosts\\$HOST"
                Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, key)
                Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, "", manifest.path)
            }
        }
        removeOldBrowserEntries()
    }

    private fun removeOldBrowserEntries() {
        val hk = WinReg.HKEY_CURRENT_USER
        fun deleteTree(key: String) = runCatching {
            if (Advapi32Util.registryKeyExists(hk, key)) ProcessBuilder("reg", "delete", "HKCU\\$key", "/f").start().waitFor()
        }
        fun deleteValue(key: String, name: String) = runCatching {
            if (Advapi32Util.registryValueExists(hk, key, name)) Advapi32Util.registryDeleteValue(hk, key, name)
        }
        deleteValue("Software\\RegisteredApplications", "SmartTube")
        deleteTree("Software\\Clients\\StartMenuInternet\\SmartTube")
        deleteTree("Software\\Classes\\SmartTubeURL")
        deleteTree("Software\\Classes\\SmartTubeHTML")
        for (type in listOf(".htm", ".html", "http", "https")) {
            deleteValue("Software\\Classes\\$type\\OpenWithProgids", "SmartTubeHTML")
            deleteValue("Software\\Classes\\$type\\OpenWithProgids", "SmartTubeURL")
        }
        // The Start menu entry it made (the installer's own is in a SmartTube folder)
        File(System.getenv("APPDATA") ?: return, "Microsoft\\Windows\\Start Menu\\Programs\\SmartTube.lnk").delete()
        // Renamed to RedTV: the old desktop shortcut, if the old installer left it
        runCatching { File(System.getProperty("user.home"), "Desktop\\SmartTube.lnk").takeIf { it.isFile }?.delete() }
    }

    /** Open Chrome's extensions page (Windows can't open chrome:// links itself). */
    fun openChromeExtensions(): Boolean {
        if (!windows.Platform.WINDOWS) return false
        val chrome = listOf(WinReg.HKEY_CURRENT_USER, WinReg.HKEY_LOCAL_MACHINE).firstNotNullOfOrNull { root ->
            runCatching {
                Advapi32Util.registryGetStringValue(root, "Software\\Microsoft\\Windows\\CurrentVersion\\App Paths\\chrome.exe", "")
            }.getOrNull()
        } ?: return false
        return runCatching { ProcessBuilder(chrome, "chrome://extensions").start(); true }.getOrDefault(false)
    }

    /** A string value from a small JSON object. */
    private fun jsonString(json: String, name: String): String? {
        val start = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"").find(json)?.range?.last?.plus(1) ?: return null
        val out = StringBuilder()
        var i = start
        while (i < json.length) {
            val c = json[i]
            when {
                c == '"' -> return out.toString()
                c == '\\' && i + 1 < json.length -> {
                    val e = json[++i]
                    when (e) {
                        'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r')
                        'b' -> out.append('\b'); 'f' -> out.append('\u000C')
                        'u' -> { out.append(json.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                        else -> out.append(e)
                    }
                }
                else -> out.append(c)
            }
            i++
        }
        return null
    }

    private fun quote(s: String) = buildString {
        append('"')
        for (c in s) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}

package smarttube.app

import java.io.File

/**
 * "Save a problem report to the Desktop" (Settings > About): RedTV's log as one text file on the Desktop, shown in
 * Finder / File Explorer, so anyone can attach it to an email without knowing where the log lives.
 */
object ProblemReport {
    private const val NAME = "RedTV problem report.txt"
    /** The newest part of the log is what matters; keep the file small enough to email. */
    private const val MAX_BYTES = 4_000_000

    /** Saves the report and shows it; returns what to tell the user. */
    fun saveToDesktop(): String = runCatching {
        System.err.flush()
        val logs = File(android.content.Context.homeDir(), "logs")
        val log = listOf(File(logs, "app.old.log"), File(logs, "app.log")).filter { it.isFile }
            .map { it.readBytes() }.fold(ByteArray(0)) { all, part -> all + part }
        val tail = if (log.size > MAX_BYTES) log.copyOfRange(log.size - MAX_BYTES, log.size) else log
        val header = buildString {
            appendLine("RedTV ${System.getProperty("jpackage.app-version") ?: "(not installed)"} problem report, ${java.time.LocalDateTime.now()}")
            appendLine("${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), Java ${System.getProperty("java.version")}")
            appendLine()
        }
        val file = File(desktop(), NAME)
        file.writeBytes(header.toByteArray() + tail)
        show(file)
        "Saved on your Desktop as \"$NAME\". Attach it to an email or message to whoever is helping you."
    }.getOrElse { "Couldn't save the report: ${it.message ?: it}" }

    private fun desktop(): File {
        val dir = if (windows.Platform.WINDOWS) javax.swing.filechooser.FileSystemView.getFileSystemView().homeDirectory // the real Desktop, even in OneDrive
            else File(System.getProperty("user.home"), "Desktop")
        return dir.takeIf { it.isDirectory } ?: File(System.getProperty("user.home"))
    }

    /** Opens the file's folder with the file selected. */
    private fun show(file: File) {
        runCatching {
            when {
                windows.Platform.MAC -> ProcessBuilder("/usr/bin/open", "-R", file.absolutePath).start()
                windows.Platform.WINDOWS -> ProcessBuilder("explorer.exe", "/select,", file.absolutePath).start()
            }
        }
    }
}

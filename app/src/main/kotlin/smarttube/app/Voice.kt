package smarttube.app

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Voice search: Windows' own speech recognition (the same dictation as Windows voice typing), run through
 * PowerShell so the app needs nothing extra. It listens until you stop talking, then gives the words.
 */
object Voice {
    sealed interface Result {
        data class Heard(val text: String) : Result
        data object Nothing : Result
        data class Failed(val message: String) : Result
    }

    private val SCRIPT = """
        ${'$'}ErrorActionPreference = 'Stop'
        [Console]::OutputEncoding = [Text.Encoding]::UTF8
        try {
          Add-Type -AssemblyName System.Runtime.WindowsRuntime
          ${'$'}asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { ${'$'}_.Name -eq 'AsTask' -and ${'$'}_.GetParameters().Count -eq 1 -and ${'$'}_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
          function Await(${'$'}op, ${'$'}type) { ${'$'}t = ${'$'}asTask.MakeGenericMethod(${'$'}type).Invoke(${'$'}null, @(${'$'}op)); ${'$'}null = ${'$'}t.Wait(-1); ${'$'}t.Result }
          ${'$'}null = [Windows.Media.SpeechRecognition.SpeechRecognizer, Windows.Media.SpeechRecognition, ContentType = WindowsRuntime]
          ${'$'}r = New-Object Windows.Media.SpeechRecognition.SpeechRecognizer
          ${'$'}r.Timeouts.InitialSilenceTimeout = [TimeSpan]::FromSeconds(6)
          ${'$'}r.Timeouts.EndSilenceTimeout = [TimeSpan]::FromSeconds(1)
          ${'$'}null = Await (${'$'}r.CompileConstraintsAsync()) ([Windows.Media.SpeechRecognition.SpeechRecognitionCompilationResult])
          "READY"
          ${'$'}res = Await (${'$'}r.RecognizeAsync()) ([Windows.Media.SpeechRecognition.SpeechRecognitionResult])
          "TEXT:" + ${'$'}res.Text
        } catch {
          ${'$'}e = ${'$'}_.Exception; while (${'$'}e.InnerException) { ${'$'}e = ${'$'}e.InnerException }
          "ERROR:" + ('{0:X8}' -f ${'$'}e.HResult) + ":" + ${'$'}e.Message
        }
    """.trimIndent()

    private val scriptFile by lazy {
        File(System.getProperty("java.io.tmpdir"), "smarttube-voice.ps1").apply { writeText(SCRIPT, Charsets.UTF_8) }
    }

    /** Listen for a search (blocks up to ~25 s); [onReady] runs once the microphone is on. */
    fun listen(onReady: () -> Unit): Result = runCatching {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", scriptFile.path)
            .redirectErrorStream(true).start()
        var result: Result = Result.Nothing
        p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) when {
                line == "READY" -> onReady()
                line.startsWith("TEXT:") -> line.removePrefix("TEXT:").trim().trimEnd('.')
                    .takeIf { it.isNotBlank() }?.let { result = Result.Heard(it) }
                line.startsWith("ERROR:") -> result = Result.Failed(explain(line.removePrefix("ERROR:")))
            }
        }
        if (!p.waitFor(25, TimeUnit.SECONDS)) p.destroyForcibly()
        result
    }.getOrElse { Result.Failed("Voice search couldn't start (${it.message})") }

    private fun explain(error: String): String = when {
        // Windows' online speech recognition is turned off (Settings > Privacy & security > Speech)
        error.startsWith("80045509") -> "Turn on \"Online speech recognition\" in Windows Settings > Privacy & security > Speech"
        // No microphone, or apps aren't allowed to use it
        error.startsWith("80070005") || error.contains("denied", true) ->
            "Windows didn't let SmartTube use the microphone (Settings > Privacy & security > Microphone)"
        error.contains("audio", true) || error.contains("microphone", true) -> "No microphone found"
        else -> "Voice search didn't work: ${error.substringAfter(':')}"
    }
}

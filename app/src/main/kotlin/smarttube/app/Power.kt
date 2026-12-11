package smarttube.app

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase

/**
 * Keeping the computer awake: Windows' power requests (call from one thread, the UI's: the request belongs to the
 * thread that made it); on macOS the system's `caffeinate -i`, for as long as it's on.
 */
object Power {
    private var awake = false
    private var caffeinate: Process? = null

    /** On: the computer doesn't go to sleep on its idle timer (the display can still turn off). Off: back to normal. */
    fun keepSystemAwake(on: Boolean) {
        if (on == awake) return
        when {
            windows.Platform.WINDOWS -> Kernel32.INSTANCE.SetThreadExecutionState(
                if (on) WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS)
            windows.Platform.MAC -> if (on) {
                // -i: no idle sleep (the display may sleep); -w: ends by itself if RedTV does
                caffeinate = runCatching {
                    ProcessBuilder("/usr/bin/caffeinate", "-i", "-w", ProcessHandle.current().pid().toString()).start()
                }.onFailure { System.err.println("Power: caffeinate: $it") }.getOrNull()
            } else {
                caffeinate?.destroy(); caffeinate = null
            }
            else -> return
        }
        awake = on
    }
}

package smarttube.app

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase

/** Windows' power requests. Call from one thread (the UI's): the request belongs to the thread that made it. */
object Power {
    private var awake = false

    /** On: the computer doesn't go to sleep on its idle timer (the display can still turn off). Off: back to normal. */
    fun keepSystemAwake(on: Boolean) {
        if (on == awake || !System.getProperty("os.name").startsWith("Windows")) return
        awake = on
        Kernel32.INSTANCE.SetThreadExecutionState(
            if (on) WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED else WinBase.ES_CONTINUOUS)
    }
}

package smarttube.app

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState

/**
 * Real fullscreen on Windows, the way video players do it: drop the window's frame and cover its monitor
 * (Compose's Fullscreen placement only maximizes on Windows, under a visible title bar and taskbar).
 * On macOS, Compose's Fullscreen placement is the system's own full screen (a space of its own).
 */
object Fullscreen {
    private const val WS_CAPTION = 0x00C00000
    private const val WS_THICKFRAME = 0x00040000
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOOWNERZORDER = 0x0200

    /** macOS: left full screen the system's way (green button, Esc, a swipe): the player leaves it too. */
    fun onPlacementChanged(placement: WindowPlacement) {
        if (windows.Platform.MAC && macBefore != null && placement != WindowPlacement.Fullscreen) {
            macBefore = null
            Player.fullscreen = false
        }
    }

    private var savedStyle = 0
    private var savedRect: WinDef.RECT? = null

    /** macOS: the placement before full screen (null: not in a full screen of the player's). */
    private var macBefore: WindowPlacement? = null

    fun set(window: java.awt.Window, state: WindowState, on: Boolean) {
        if (windows.Platform.MAC) {
            if (on && macBefore == null) {
                macBefore = state.placement
                state.placement = WindowPlacement.Fullscreen
            } else if (!on) {
                macBefore?.let { state.placement = it }
                macBefore = null
            }
            return
        }
        if (!windows.Platform.WINDOWS) return
        val hwnd = WinDef.HWND(Native.getComponentPointer(window) ?: return)
        val user32 = User32.INSTANCE
        if (on) {
            if (savedRect != null) return
            savedStyle = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
            savedRect = WinDef.RECT().also { user32.GetWindowRect(hwnd, it) }
            val monitor = user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST)
            val info = WinUser.MONITORINFO()
            user32.GetMonitorInfo(monitor, info)
            val r = info.rcMonitor
            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle and (WS_CAPTION or WS_THICKFRAME).inv())
            user32.SetWindowPos(hwnd, WinDef.HWND(Pointer.createConstant(0)), r.left, r.top, r.right - r.left, r.bottom - r.top,
                SWP_FRAMECHANGED or SWP_NOOWNERZORDER)
        } else {
            val r = savedRect ?: return
            savedRect = null
            user32.SetWindowLong(hwnd, WinUser.GWL_STYLE, savedStyle)
            user32.SetWindowPos(hwnd, null, r.left, r.top, r.right - r.left, r.bottom - r.top,
                SWP_FRAMECHANGED or SWP_NOZORDER or SWP_NOOWNERZORDER)
        }
    }
}

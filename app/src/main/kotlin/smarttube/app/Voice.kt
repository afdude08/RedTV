package smarttube.app

import java.awt.Robot
import java.awt.event.KeyEvent

/**
 * Voice search through Windows voice typing (the Win+H dictation): the microphone button puts the cursor in the
 * search box and starts it, Windows types what's said, and the search runs once the words stop coming.
 *
 * (Windows' speech recognizers run from the app itself didn't work here: the online one never returned words for a
 * desktop app, and the offline one got most searches wrong. Voice typing is Windows' best dictation.)
 */
object Voice {
    /** Start Windows voice typing in the focused text box (as if Win+H were pressed). */
    fun startVoiceTyping(): Boolean = windows.Platform.WINDOWS && runCatching {
        Robot().apply {
            keyPress(KeyEvent.VK_WINDOWS)
            keyPress(KeyEvent.VK_H)
            keyRelease(KeyEvent.VK_H)
            keyRelease(KeyEvent.VK_WINDOWS)
        }
        true
    }.onFailure { System.err.println("Voice: couldn't start voice typing: $it") }.getOrDefault(false)
}

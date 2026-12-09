package dev.openstream

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The screens opened over the tabs, and the one video being watched apart from them. The video lies over
 * everything while [expanded]; going back shrinks it to a bar at the bottom instead of closing it, and it plays on
 * there while the tabs and other screens are used, until it is closed or another video takes its place.
 */
class Navigation<S : Any>(private val isVideo: (S) -> Boolean) {
    /** Each screen stays alive under the next one, so going back returns to the same list at the same place. */
    val stack = mutableStateListOf<S>()
    var video by mutableStateOf<S?>(null)
        private set
    var expanded by mutableStateOf(false)
        private set

    /** False when back has nothing of the app's left to do, and is the system's. */
    val canGoBack: Boolean get() = (video != null && expanded) || stack.isNotEmpty()

    /** A video takes the place of the one before; any other screen goes on the stack, shrinking the video. */
    fun open(screen: S) {
        if (isVideo(screen)) {
            video = screen
            expanded = true
        } else {
            stack.add(screen)
            expanded = false
        }
    }

    fun back(): Boolean = when {
        video != null && expanded -> {
            expanded = false
            true
        }
        stack.isNotEmpty() -> {
            stack.removeAt(stack.lastIndex)
            true
        }
        else -> false
    }

    fun expand() {
        if (video != null) expanded = true
    }

    fun close() {
        video = null
        expanded = false
    }
}

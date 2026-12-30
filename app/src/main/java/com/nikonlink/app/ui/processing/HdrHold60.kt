package com.nikonlink.app.ui.processing

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

/** The SDR preview has its own gesture handler. Use this only while the HDR owner
 * exists, including the interval in which the original replaces its image. */
internal fun Modifier.hdrHold60(owner: Any, enabled: Boolean, compare: (Boolean) -> Unit): Modifier {
    if (!enabled) return this
    return pointerInput(owner) {
        var pressed = false
        fun release() {
            if (pressed) {
                pressed = false
                compare(false)
            }
        }
        try {
            detectTapGestures(
                onLongPress = {
                    pressed = true
                    compare(true)
                },
                onPress = { try { tryAwaitRelease() } finally { release() } },
            )
        } finally {
            release()
        }
    }
}

package com.nikonlink.app.ui.component

import android.os.Build
import android.view.HapticFeedbackConstants as H
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

internal enum class FieldTouch { TAP, CHOICE, ENABLE, DISABLE }

internal fun touchEffect(kind: FieldTouch, sdk: Int): Int = when {
    sdk >= 34 -> when(kind) {
        FieldTouch.TAP -> H.VIRTUAL_KEY
        FieldTouch.CHOICE -> H.SEGMENT_TICK
        FieldTouch.ENABLE -> H.TOGGLE_ON
        FieldTouch.DISABLE -> H.TOGGLE_OFF
    }
    kind == FieldTouch.CHOICE -> H.CLOCK_TICK
    else -> H.VIRTUAL_KEY
}

/** Use the OS touch engine (including vendor tuning), with system haptics preferences intact. */
@Composable internal fun fieldTap(kind: FieldTouch = FieldTouch.TAP): () -> Unit {
    val view = LocalView.current
    return remember(view,kind) {
        val action: () -> Unit = {
            if (view.isAttachedToWindow && view.isHapticFeedbackEnabled && !view.isInEditMode) {
                view.performHapticFeedback(touchEffect(kind, Build.VERSION.SDK_INT))
            }
        }
        action
    }
}

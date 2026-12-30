package com.nikonlink.app.ui.component

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkTheme
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults

@Composable
internal fun FieldSwitch(
    checked: Boolean, onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true
) {
    val isChecked by rememberUpdatedState(checked)
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)

    val interactionSource = remember { MutableInteractionSource() }
    var dragOffset by remember(checked, enabled) { mutableFloatStateOf(0f) }
    val alpha = if (enabled) 1f else .45f
    val density = LocalDensity.current.density
    val on = fieldTap(FieldTouch.ENABLE)
    val off = fieldTap(FieldTouch.DISABLE)
    val update: (Boolean) -> Unit = { value ->
        if (enabled && value != isChecked) {
            if (value) on() else off()
            currentOnCheckedChange(value)
        }
    }
    val latestUpdate by rememberUpdatedState(update)
    // Miuix 0.4.6 has two independent drag detectors, each with its own haptics.
    // Keep its animated visual read-only behind one accessible, density-aware hit area.
    Box(contentAlignment = Alignment.Center) {
        Switch(
            checked = if (checked) dragOffset > -11f else dragOffset > 11f,
            onCheckedChange = null,
            enabled = false,
            modifier = Modifier.wrapContentSize().clearAndSetSemantics {},
            colors = SwitchDefaults.switchColors(
                disabledCheckedThumbColor = Color.White,
                disabledUncheckedThumbColor = Color.White,
                disabledCheckedTrackColor = NLinkTheme.colors.accent.copy(alpha = alpha),
                disabledUncheckedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = .19f * alpha),
            ),
        )
        Box(
            modifier.size(50.dp, 48.dp)
                .hoverable(interactionSource, enabled)
                .toggleable(
                    value = isChecked, interactionSource = interactionSource, indication = null,
                    enabled = enabled, role = Role.Switch, onValueChange = update,
                )
                .draggable(
                    state = rememberDraggableState { delta ->
                        dragOffset = (dragOffset + delta / density)
                            .coerceIn(if (isChecked) -22f else 0f, if (isChecked) 0f else 22f)
                    },
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    interactionSource = interactionSource,
                    reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl,
                    onDragStopped = {
                        val next = if (isChecked) dragOffset > -11f else dragOffset > 11f
                        dragOffset = 0f
                        latestUpdate(next)
                    },
                )
        )
    }
}

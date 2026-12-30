package com.nikonlink.app.ui.component

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkMotion
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.utils.SmoothRoundedCornerShape

@Composable
fun NLinkPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = NLinkSpacing.space20, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val c = NLinkTheme.colors
    FieldButton(onClick, modifier, enabled, contentPadding, c.accent, c.onAccent,
        pressedColor = c.accentPressed, content = content)
}

@Composable
internal fun FieldButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    contentPadding: PaddingValues,
    background: Color,
    foreground: Color,
    pressedColor: Color = background,
    outline: Color? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val tap = fieldTap()
    val animate = !LocalView.current.isInEditMode && ValueAnimator.areAnimatorsEnabled()
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && animate) NLinkMotion.PRESS_SCALE else 1f,
        animationSpec = if (pressed) NLinkMotion.pressInSpec else NLinkMotion.pressOutSpec,
        label = "field_button_scale",
    )
    val radius = 24.dp
    val frame = if (outline == null) Modifier else
        Modifier.border(1.dp, outline, SmoothRoundedCornerShape(radius))
    val bounds = if (outline == null) Modifier.height(NLinkSpacing.space48)
        else Modifier.heightIn(min = NLinkSpacing.space48)
    Button(
        onClick = { tap(); onClick() },
        enabled = enabled,
        cornerRadius = radius,
        minHeight = NLinkSpacing.space48,
        colors = ButtonDefaults.buttonColors(
            color = if (pressed) pressedColor else background,
            disabledColor = if (outline == null) scheme.surfaceContainerHighest else Color.Transparent,
        ),
        insideMargin = contentPadding,
        modifier = modifier.then(bounds)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(frame)
            // Observe only. Miuix owns cancellation, accessibility and click dispatch.
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pressed = true
                    try {
                        waitForUpOrCancellation(pass = PointerEventPass.Initial)
                    } finally {
                        pressed = false
                    }
                }
            },
    ) {
        val ink = if (enabled) foreground else scheme.onSurface.copy(alpha = .38f)
        CompositionLocalProvider(
            LocalContentColor provides ink,
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) {
            content()
        }
    }
}

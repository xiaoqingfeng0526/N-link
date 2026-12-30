package com.nikonlink.app.ui.component.buttons

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button as MiButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults as MiButtonDefaults
import top.yukonga.miuix.kmp.utils.SmoothRoundedCornerShape

/**
 * Dense actions retain the surrounding screen's padding, content colors and touch target.
 * Explicit button imports keep existing return labels and callbacks intact. Miuix owns
 * click/press feedback. Existing command handlers decide when haptics are appropriate.
 */
@Composable
internal fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    content: @Composable RowScope.() -> Unit,
) = CompactButton(onClick, modifier, enabled, colors, null, contentPadding, content)

@Composable
internal fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = CompactButton(onClick, modifier, enabled, colors, null, contentPadding, content)

@Composable
internal fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(),
    border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) = CompactButton(onClick, modifier, enabled, colors, border, contentPadding, content)

@Composable
private fun CompactButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: ButtonColors,
    border: BorderStroke?,
    padding: PaddingValues,
    content: @Composable RowScope.() -> Unit,
) {
    val radius = 20.dp
    val frame = if (border == null) Modifier else Modifier.border(border, SmoothRoundedCornerShape(radius))
    MiButton(
        onClick = onClick,
        modifier = modifier.minimumInteractiveComponentSize().then(frame),
        enabled = enabled,
        cornerRadius = radius,
        minWidth = ButtonDefaults.MinWidth,
        minHeight = ButtonDefaults.MinHeight,
        colors = MiButtonDefaults.buttonColors(colors.containerColor, colors.disabledContainerColor),
        insideMargin = padding,
    ) {
        val ink = if (enabled) colors.contentColor else colors.disabledContentColor
        CompositionLocalProvider(
            LocalContentColor provides ink,
            LocalTextStyle provides MaterialTheme.typography.labelLarge,
        ) {
            content()
        }
    }
}

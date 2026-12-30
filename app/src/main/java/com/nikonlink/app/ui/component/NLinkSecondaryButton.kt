package com.nikonlink.app.ui.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun NLinkSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = NLinkSpacing.space16, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val c = NLinkTheme.colors
    FieldButton(onClick, modifier, enabled, contentPadding, Color.Transparent,
        MaterialTheme.colorScheme.onSurface,
        outline = if (enabled) c.borderStrong else c.borderHairline, content = content)
}

/** Compact action for dense toolbars and secondary choices. Keep navigation and tabs unboxed. */
@Composable
internal fun NLinkActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = NLinkSpacing.space8),
    content: @Composable RowScope.() -> Unit,
) = NLinkSecondaryButton(onClick, modifier.padding(horizontal = 2.dp), enabled, contentPadding, content)


@Composable
fun NLinkTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = NLinkSpacing.space16, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    FieldButton(onClick, modifier, enabled, contentPadding,
        scheme.secondaryContainer, scheme.onSecondaryContainer, content = content)
}

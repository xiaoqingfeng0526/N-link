package com.nikonlink.app.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import top.yukonga.miuix.kmp.basic.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun NLinkChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderWidth: Dp = 1.dp,
) {
    FieldFilterChip(
        selected = selected, onClick = onClick, enabled = enabled,
        borderWidth = borderWidth,
        modifier = modifier.height(NLinkSpacing.space32 + NLinkSpacing.space4),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

// Retain the editor's 32 dp chip and separate 48 dp touch target.
@Composable
internal fun FieldFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    borderWidth: Dp = 1.dp,
) {
    val palette = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        if (selected) palette.primary else palette.surfaceContainer,
        animationSpec = tween(120), label = "filter fill"
    )
    val ink by animateColorAsState(
        if (selected) palette.onPrimary else palette.onSurfaceVariant,
        animationSpec = tween(120), label = "filter text"
    )
    Surface(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        color = if (enabled) fill else fill.copy(alpha = .38f),
        border = if (selected || borderWidth <= 0.dp) null
            else BorderStroke(borderWidth, NLinkTheme.colors.borderHairline.copy(alpha = .28f)),
        modifier = modifier.minimumInteractiveComponentSize().heightIn(min = 32.dp)
            .semantics { this.selected = selected; role = Role.Checkbox },
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides if (enabled) ink else ink.copy(alpha = .48f)) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge, label)
            }
        }
    }
}

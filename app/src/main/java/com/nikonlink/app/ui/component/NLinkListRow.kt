package com.nikonlink.app.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.RightActionColors
import top.yukonga.miuix.kmp.extra.SuperArrow

private val listMargin = PaddingValues(horizontal = NLinkSpacing.pageMargin, vertical = NLinkSpacing.rowGap)

@Composable
private fun rowTitleColors() = MaterialTheme.colorScheme.onSurface.let {
    BasicComponentDefaults.titleColor(it, it.copy(alpha = .38f))
}

@Composable
private fun rowSummaryColors() = MaterialTheme.colorScheme.onSurfaceVariant.let {
    BasicComponentDefaults.summaryColor(it, it.copy(alpha = .38f))
}

@Composable
fun NLinkListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    value: String? = null,
    valueColor: Color = NLinkTheme.colors.textTertiary,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val tap = fieldTap()
    val bounds = modifier.heightIn(min = NLinkSpacing.space64)
    val summary = subtitle?.takeIf { it.isNotBlank() }
    val action = value?.takeIf { it.isNotBlank() }
    val activate: (() -> Unit)? = onClick?.let { callback -> { tap(); callback() } }
    if (showChevron && activate != null) {
        SuperArrow(
            title = title, titleColor = rowTitleColors(),
            summary = summary, summaryColor = rowSummaryColors(),
            rightText = action, rightActionColor = RightActionColors(valueColor, valueColor.copy(alpha = .38f)),
            modifier = bounds, insideMargin = listMargin,
            enabled = enabled, onClick = activate,
        )
    } else {
        BasicComponent(
            title = title, titleColor = rowTitleColors(),
            summary = summary, summaryColor = rowSummaryColors(),
            modifier = bounds, insideMargin = listMargin,
            enabled = enabled, onClick = activate,
            rightActions = {
                if (action != null) Text(
                    text = action, modifier = Modifier.widthIn(max = 132.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) valueColor else valueColor.copy(alpha = .38f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}

@Composable
fun NLinkSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    statusText: String? = null,
    onStatusClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Column(modifier) {
        BasicComponent(
            title = title, titleColor = rowTitleColors(),
            summary = subtitle?.takeIf { it.isNotBlank() }, summaryColor = rowSummaryColors(),
            modifier = Modifier.heightIn(min = NLinkSpacing.space64),
            insideMargin = listMargin, enabled = enabled,
            rightActions = {
                FieldSwitch(
                    checked = checked, onCheckedChange = onCheckedChange, enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = title },
                )
            },
        )
        if (!statusText.isNullOrBlank()) {
            val tap = fieldTap()
            val action = if (onStatusClick != null) Modifier.clickable { tap(); onStatusClick() } else Modifier
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = NLinkTheme.colors.stateInfo,
                modifier = Modifier.padding(horizontal = NLinkSpacing.pageMargin)
                    .then(action).padding(bottom = NLinkSpacing.rowGap),
            )
        }
    }
}

@Composable
fun NLinkListDivider(modifier: Modifier = Modifier) {
    // In Miuix 0.4.6 a literal 0.dp is skipped by the canvas.
    HorizontalDivider(
        modifier = modifier.padding(start = NLinkSpacing.pageMargin),
        thickness = with(LocalDensity.current) { 1f.toDp() },
        color = NLinkTheme.colors.borderHairline,
    )
}

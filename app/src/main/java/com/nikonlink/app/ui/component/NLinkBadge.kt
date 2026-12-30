package com.nikonlink.app.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

enum class NLinkBadgeVariant {
    Success,
    Warning,
    Danger,
    Neutral,
}

@Composable
fun NLinkBadge(
    text: String,
    variant: NLinkBadgeVariant = NLinkBadgeVariant.Neutral,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    val (bg, fg) = when (variant) {
        NLinkBadgeVariant.Success -> c.stateSuccess.copy(alpha = 0.12f) to c.stateSuccess
        NLinkBadgeVariant.Warning -> c.stateWarning.copy(alpha = 0.12f) to c.stateWarning
        NLinkBadgeVariant.Danger -> c.stateDanger.copy(alpha = 0.12f) to c.stateDanger
        NLinkBadgeVariant.Neutral -> c.surfaceSunken to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .height(NLinkSpacing.space20)
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = NLinkSpacing.space8),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
fun NLinkStatusDot(
    connected: Boolean,
    label: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val c = NLinkTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(NLinkSpacing.space8)
                .clip(CircleShape)
                .background(if (connected) c.stateSuccess else MaterialTheme.colorScheme.onSurfaceVariant),
        )
        Spacer(modifier = Modifier.width(NLinkSpacing.space8))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
        )
    }
}

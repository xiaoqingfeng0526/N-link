package com.nikonlink.app.ui.dashboard.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.nikonlink.app.ui.component.NLinkBadge
import com.nikonlink.app.ui.component.NLinkBadgeVariant
import com.nikonlink.app.ui.dashboard.WifiCandidateUi
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun WifiCandidateItem(
    item: WifiCandidateUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = NLinkTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(c.surfaceAlt)
            .clickable(onClick = onClick)
            .padding(horizontal = NLinkSpacing.blockGap, vertical = NLinkSpacing.rowGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.ipAddress}:${item.port}",
                style = MaterialTheme.typography.labelMedium,
                color = c.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.width(NLinkSpacing.inlineGap))
        NLinkBadge(
            text = item.sourceLabel,
            variant = NLinkBadgeVariant.Neutral,
        )
    }
}

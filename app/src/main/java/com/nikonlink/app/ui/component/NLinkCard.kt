package com.nikonlink.app.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

@Composable
fun NLinkCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = NLinkTheme.colors.borderHairline,
    contentPadding: PaddingValues = PaddingValues(NLinkSpacing.blockGap),
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = glassAppearance() && containerColor == MaterialTheme.colorScheme.surfaceContainerLow
    val shape = if (glass) MaterialTheme.shapes.large else MaterialTheme.shapes.medium
    // Equal-height dashboard cards can be taller than their content column.
    val material = if (glass) Modifier.clip(shape).background(Brush.linearGradient(listOf(
        MaterialTheme.colorScheme.surfaceBright.copy(alpha = .68f),
        containerColor.copy(alpha = .85f), MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .54f)
    ))) else Modifier
    OutlinedCard(
        modifier = modifier.fillMaxWidth().then(material),
        shape = shape,
        colors = CardDefaults.outlinedCardColors(containerColor = if (glass) Color.Transparent else containerColor),
        border = BorderStroke(Dp.Hairline, borderColor),
        elevation = CardDefaults.outlinedCardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content,
        )
    }
}

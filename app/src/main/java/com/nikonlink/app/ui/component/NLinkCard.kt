package com.nikonlink.app.ui.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.utils.SmoothRoundedCornerShape

@Composable
fun NLinkCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    borderColor: Color = NLinkTheme.colors.borderHairline,
    contentPadding: PaddingValues = PaddingValues(NLinkSpacing.blockGap),
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = glassAppearance() && containerColor == MaterialTheme.colorScheme.surfaceContainerLow
    val surface = if (glass) containerColor.copy(alpha = .96f) else containerColor
    val radius = 26.dp
    val frame = if (borderColor == NLinkTheme.colors.borderHairline) Modifier
        else Modifier.border(Dp.Hairline, borderColor, SmoothRoundedCornerShape(radius))
    // The Color overload has no card-level pointer recognizer.
    Card(modifier.fillMaxWidth().then(frame), surface, radius, contentPadding) {
        CompositionLocalProvider(LocalContentColor provides contentColorFor(containerColor)) {
            content()
        }
    }
}

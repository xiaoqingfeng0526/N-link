package com.nikonlink.app.ui.component

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nikonlink.app.ui.theme.NLinkMotion
import com.nikonlink.app.ui.theme.NLinkSpacing
import com.nikonlink.app.ui.theme.NLinkTheme

/**
 * Primary CTA button (max 1 per screen).
 * Product TBD: in light mode, retains brand yellow (#FFE100) fill with 1dp accentEdge (#9A8600, 3.24:1)
 * border + e1 elevation. Pending product sign-off.
 */
@Composable
fun NLinkPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = NLinkSpacing.space20, vertical = 0.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val c = NLinkTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val view = LocalView.current
    val animEnabled = !view.isInEditMode && ValueAnimator.areAnimatorsEnabled()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && animEnabled) NLinkMotion.PRESS_SCALE else 1f,
        animationSpec = if (pressed) NLinkMotion.pressInSpec else NLinkMotion.pressOutSpec,
        label = "nlink_primary_btn_scale",
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = MaterialTheme.shapes.small,
        border = if (enabled) BorderStroke(Dp.Hairline, c.accentEdge) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (pressed) c.accentPressed else c.accent,
            contentColor = c.onAccent,
            disabledContainerColor = c.accent.copy(alpha = 0.38f),
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (c.isDark) 0.dp else NLinkSpacing.space2,
            pressedElevation = 0.dp,
        ),
        contentPadding = contentPadding,
        modifier = modifier
            .height(NLinkSpacing.space48)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        content = content,
    )
}

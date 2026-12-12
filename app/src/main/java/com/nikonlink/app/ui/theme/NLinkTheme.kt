package com.nikonlink.app.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

object NLinkMotion {
    const val PRESS_SCALE = 0.97f
    const val DURATION_INSTANT = 80
    const val DURATION_FAST = 150
    const val DURATION_BASE = 220
    const val DURATION_SLOW = 380

    // Spec §3.8 fallback motion specs (used when MotionScheme.expressive() is unavailable under compileSdk 35)
    val pressInSpec: TweenSpec<Float> = tween(durationMillis = 100, easing = FastOutSlowInEasing)
    val pressOutSpec: SpringSpec<Float> = spring(dampingRatio = 0.75f, stiffness = 400f)
}

object NLinkTheme {
    val colors: NLinkColors
        @Composable
        @ReadOnlyComposable
        get() = LocalNLinkColors.current
}

@Composable
fun NLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalNLinkColors provides if (darkTheme) NLinkDarkExtColors else NLinkLightExtColors,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) NLinkDarkColorScheme else NLinkLightColorScheme,
            typography = NLinkTypography,
            shapes = NLinkShapes,
            content = content,
        )
    }
}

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

internal val LocalPanelGlass = androidx.compose.runtime.staticCompositionLocalOf { false }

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
    val palette = if (darkTheme) NLinkDarkColorScheme else NLinkLightColorScheme
    CompositionLocalProvider(
        androidx.compose.material3.LocalContentColor provides palette.onSurface,
        LocalPanelGlass provides com.nikonlink.app.ui.component.observePanelAppearance(),
        LocalNLinkColors provides if (darkTheme) NLinkDarkExtColors else NLinkLightExtColors,
    ) {
        MaterialTheme(
            colorScheme = palette,
            typography = NLinkTypography,
            shapes = NLinkShapes,
            content = {
                val colors = androidx.compose.runtime.remember(darkTheme) {
                    val base = if (darkTheme) top.yukonga.miuix.kmp.theme.darkColorScheme()
                        else top.yukonga.miuix.kmp.theme.lightColorScheme()
                    base.copy(
                        primary = palette.primary, onPrimary = palette.onPrimary,
                        primaryVariant = palette.primary, onPrimaryVariant = palette.onPrimary,
                        background = palette.background, onBackground = palette.onBackground,
                        onBackgroundVariant = palette.onSurfaceVariant,
                        surface = palette.surfaceContainer, onSurface = palette.onSurface,
                        surfaceVariant = palette.surfaceContainer, onSurfaceSecondary = palette.onSurfaceVariant,
                        surfaceContainer = palette.surfaceContainer, onSurfaceContainer = palette.onSurface,
                        surfaceContainerHigh = palette.surfaceContainerHigh,
                        outline = palette.outline, dividerLine = palette.outlineVariant,
                        secondary = palette.surfaceContainerHigh, onSecondary = palette.onSurface,
                    )
                }
                val styles = androidx.compose.runtime.remember {
                    with(NLinkTypography) {
                        top.yukonga.miuix.kmp.theme.defaultTextStyles(
                            main = bodyLarge, paragraph = bodyMedium, body1 = bodyLarge,
                            body2 = bodyMedium, button = labelLarge, footnote1 = bodySmall,
                            footnote2 = labelSmall, headline1 = titleMedium, headline2 = titleMedium,
                            subtitle = titleSmall, title1 = headlineLarge, title2 = headlineSmall,
                            title3 = titleLarge, title4 = titleMedium,
                        )
                    }
                }
                top.yukonga.miuix.kmp.theme.MiuixTheme(colors, styles, content)
            },
        )
    }
}

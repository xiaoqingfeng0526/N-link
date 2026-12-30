package com.nikonlink.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontVariation
import com.nikonlink.app.R

// MiSans VF uses 330 for Regular and 630 for Bold, independent of CSS weights.
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun mi(weight: FontWeight, axis: Int) = Font(
    R.font.misans, weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(axis))
)

internal val MiSans = FontFamily(
    mi(FontWeight.Normal, 330), mi(FontWeight.Medium, 380),
    mi(FontWeight.SemiBold, 520), mi(FontWeight.Bold, 630)
)

private fun nLinkStyle(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    tracking: Double,
): TextStyle = TextStyle(
    fontFamily = MiSans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
)

internal val NLinkTypography = Typography(
    displayLarge = nLinkStyle(54, 66, FontWeight.Medium, -0.7),
    displayMedium = nLinkStyle(44, 54, FontWeight.Medium, -0.6),
    displaySmall = nLinkStyle(36, 46, FontWeight.Medium, -0.5),
    headlineLarge = nLinkStyle(32, 42, FontWeight.SemiBold, -0.4),
    headlineMedium = nLinkStyle(28, 36, FontWeight.SemiBold, -0.3),
    headlineSmall = nLinkStyle(24, 32, FontWeight.SemiBold, -0.2),
    titleSmall = nLinkStyle(14, 21, FontWeight.SemiBold, 0.0),
    bodySmall = nLinkStyle(12, 18, FontWeight.Normal, 0.0),
    titleLarge = nLinkStyle(19, 26, FontWeight.Medium, -0.1),
    titleMedium = nLinkStyle(16, 22, FontWeight.Medium, 0.0),
    bodyLarge = nLinkStyle(16, 24, FontWeight.Normal, 0.0),
    bodyMedium = nLinkStyle(14, 20, FontWeight.Normal, 0.0),
    labelLarge = nLinkStyle(14, 18, FontWeight.Medium, 0.1),
    labelMedium = nLinkStyle(12, 16, FontWeight.Medium, 0.2),
    labelSmall = nLinkStyle(11, 14, FontWeight.Medium, 0.4),
)

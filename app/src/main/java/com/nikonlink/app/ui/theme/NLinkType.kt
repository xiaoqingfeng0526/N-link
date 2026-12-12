package com.nikonlink.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private fun nLinkStyle(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    tracking: Double,
): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = tracking.sp,
)

internal val NLinkTypography = Typography(
    headlineSmall = nLinkStyle(24, 32, FontWeight.Bold, -0.2),
    titleLarge = nLinkStyle(19, 26, FontWeight.Medium, -0.1),
    titleMedium = nLinkStyle(16, 22, FontWeight.Medium, 0.0),
    bodyLarge = nLinkStyle(16, 24, FontWeight.Normal, 0.0),
    bodyMedium = nLinkStyle(14, 20, FontWeight.Normal, 0.0),
    labelLarge = nLinkStyle(14, 18, FontWeight.Medium, 0.1),
    labelMedium = nLinkStyle(12, 16, FontWeight.Medium, 0.2),
    labelSmall = nLinkStyle(11, 14, FontWeight.Medium, 0.4),
)

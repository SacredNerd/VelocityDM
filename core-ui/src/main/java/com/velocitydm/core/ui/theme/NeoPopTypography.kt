package com.velocitydm.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Typography tokens pairing crisp geometric headers with tabular monospace metrics
 * so live speed, ETA, and connection counters never jitter.
 */
object NeoPopTypography {
    val DisplayFontFamily: FontFamily = FontFamily.SansSerif
    val MonoFontFamily: FontFamily = FontFamily.Monospace

    val HeadlineLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp,
        color = ObsidianColors.PureWhite
    )

    val HeadlineMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp,
        color = ObsidianColors.PureWhite
    )

    val TitleMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        color = ObsidianColors.OffWhite
    )

    val BodyMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = ObsidianColors.MutedText
    )

    val LabelUppercase = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 1.2.sp,
        color = ObsidianColors.MutedText
    )

    val MetricLarge = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 32.sp,
        fontFeatureSettings = "tnum",
        color = ObsidianColors.ElectricMint
    )

    val MetricMedium = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
        color = ObsidianColors.PureWhite
    )

    val MetricSmall = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontFeatureSettings = "tnum",
        color = ObsidianColors.MutedText
    )

    val Material3Typography = Typography(
        headlineLarge = HeadlineLarge,
        headlineMedium = HeadlineMedium,
        titleMedium = TitleMedium,
        bodyMedium = BodyMedium,
        labelSmall = LabelUppercase
    )
}

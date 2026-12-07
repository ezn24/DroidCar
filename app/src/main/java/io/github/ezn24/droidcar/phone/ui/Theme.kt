/*
 * Theme ported from Morphe Manager (GPL-3.0), https://github.com/MorpheApp/morphe-manager:
 * ui/theme/Theme.kt (dynamic colour + pure black), ui/theme/Type.kt. Adapted for DroidCar.
 */
@file:Suppress("ktlint:standard:function-naming", "ktlint:standard:property-naming")

package io.github.ezn24.droidcar.phone.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BaseTypography = Typography()

/**
 * Balanced line breaking: lines of a paragraph get similar lengths, so a Chinese description does not end on a
 * line of one or two characters (the greedy default filled every line and left that orphan).
 */
private val Balanced =
    LineBreak(LineBreak.Strategy.Balanced, LineBreak.Strictness.Strict, LineBreak.WordBreak.Default)

/**
 * For long multi-paragraph text (dialog messages, step lists): Balanced evens a paragraph's lines out, which on long
 * mixed Chinese / English paragraphs wrapped every line at about two thirds of the width (Android Auto help,
 * 2026-12-07). High quality still avoids short last lines without shrinking the rest.
 */
val LongTextBreak =
    LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Strict, LineBreak.WordBreak.Default)

/** Material 3 type scale with Morphe's body line, CJK-friendly line heights (Chinese glyphs sit taller). */
val PhoneTypography =
    BaseTypography.copy(
        bodyLarge =
            TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
                letterSpacing = 0.5.sp,
                lineBreak = Balanced,
            ),
        bodyMedium = BaseTypography.bodyMedium.copy(lineHeight = 21.sp, lineBreak = Balanced),
        bodySmall = BaseTypography.bodySmall.copy(lineHeight = 18.sp, lineBreak = Balanced),
        titleMedium = BaseTypography.titleMedium.copy(lineBreak = Balanced),
        titleSmall = BaseTypography.titleSmall.copy(lineBreak = Balanced),
        labelLarge = BaseTypography.labelLarge.copy(lineBreak = Balanced),
        labelMedium = BaseTypography.labelMedium.copy(lineBreak = Balanced),
    )

/** Name heading a card or dialog, a step under titleLarge (Morphe headerTitle). */
val Typography.headerTitle: TextStyle
    get() = titleLarge.copy(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)

/** Large page title of a top bar. */
val Typography.pageTitle: TextStyle
    get() = headlineMedium.copy(fontWeight = FontWeight.Bold)

/**
 * The phone theme: the system's dynamic palette (Android 12+), light or dark with the system, and pure black when
 * the user turned it on (background, surface and surfaceDim black, as Morphe does).
 */
@Composable
fun PhoneTheme(
    pureBlack: Boolean,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme =
        remember(darkTheme, pureBlack, context) {
            val base = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (darkTheme && pureBlack) base.pureBlack() else base
        }
    MaterialTheme(colorScheme = scheme, typography = PhoneTypography, content = content)
}

private fun ColorScheme.pureBlack(): ColorScheme =
    copy(
        background = Color.Black,
        surface = Color.Black,
        surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
    )

/** Whether the theme in use is dark, read from its background. */
@Composable
@ReadOnlyComposable
fun isDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Fill of every card (Morphe cardFill). */
@Composable
@ReadOnlyComposable
fun cardFill(): Color = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp)

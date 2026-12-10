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
 * High-quality line breaking: lines are filled and only the last one is kept from ending on one or two characters.
 * Balanced (until 2026-12-10) evened the lines out, so descriptions next to a switch or chevron wrapped at about
 * half the width (user report: "字排版不合理").
 */
private val Balanced =
    LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Strict, LineBreak.WordBreak.Default)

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

private fun isCjk(c: Char) = c.code in 0x2E80..0x9FFF || c.code in 0xF900..0xFAFF || c.code in 0xFF00..0xFFEF && c.isLetterOrDigit()

private fun isWordChar(c: Char) = c.isLetterOrDigit() && !isCjk(c)

/**
 * Keeps the last two words of a text on one line: a CJK paragraph otherwise may end on a line of one character
 * ("可" / "用"), and a bracket may be split inside ("（實" / "驗）", "（需" / "Shizuku）") (user report 2026-12-10).
 * Word joiners go between those characters and a space between them becomes a no-break space; a long last word
 * (an intent action, a path) is left alone, it may need the break.
 */
fun keepTail(text: String): String {
    var end = text.length
    while (end > 0 && !text[end - 1].isLetterOrDigit()) end--
    if (end < 2) return text

    fun unitStart(e: Int): Int {
        if (isCjk(text[e - 1])) return e - 1
        var s = e
        while (s > 0 && isWordChar(text[s - 1])) s--
        return s
    }
    val last = unitStart(end)
    if (end - last > 12) return text
    var p = last
    while (p > 0 && !text[p - 1].isLetterOrDigit()) {
        if (text[p - 1] == '\n') return text
        p--
    }
    if (p == 0) return text
    var first = unitStart(p)
    if (p - first > 12) return text
    // A short bracket that closes the text stays whole ("（需已連線）")
    val open = maxOf(text.lastIndexOf('（', first), text.lastIndexOf('(', first))
    if (open >= 0 && first - open <= 10 && text.indexOfAny(charArrayOf('）', ')'), open) >= end) first = open + 1
    val out = StringBuilder(text.length + 16).append(text, 0, first)
    for (i in first until text.length) {
        val c = text[i]
        if (i > first) {
            val prev = text[i - 1]
            val bothWord = isWordChar(prev) && isWordChar(c)
            if (!bothWord && !c.isLowSurrogate() && c != ' ' && prev != ' ') out.append('⁠')
        }
        out.append(if (c == ' ') ' ' else c)
    }
    return out.toString()
}

/**
 * Descriptive text without full-width punctuation (user decision 2026-12-10): "，" and "；" become a space so the
 * clause flows on, each inner "。" and each " · " starts a new line and a closing "。" is dropped. Breaking at every comma (tried the
 * same day) turned long notes into a column of short lines. English (half-width) text is left as written.
 */

/**
 * Row descriptions and the hero line, one clause per line (`clauseLines`): a clause too long for one line splits into
 * two of similar length instead of leaving "靜音" alone under a full line.
 */
val CenteredBreak =
    LineBreak(LineBreak.Strategy.Balanced, LineBreak.Strictness.Strict, LineBreak.WordBreak.Default)

fun descriptionText(text: String): String =
    text
        .trimEnd()
        .removeSuffix("。")
        .split('。')
        .flatMap { splitDots(it) }
        .map { it.replace(Regex("\\s*[，；]\\s*"), " ").trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { keepTail(it) }

/**
 * Short centred text (the hero line): one clause per line, so "與車機藍牙完成配對後" and "點選下方按鈕發起無線連線"
 * sit on their own lines instead of leaving "連線" alone under a full line (user report 2026-12-10).
 */
fun clauseLines(text: String): String =
    text
        .split('，', '；', '。')
        .flatMap { splitDots(it) }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n") { keepTail(it) }

/** "·" lists of short words ("測試範圍 · 駕駛風險 · 系統許可權") stay on one line; longer parts get a line each. */
private fun splitDots(text: String): List<String> {
    val parts = text.split('·').map { it.trim() }.filter { it.isNotEmpty() }
    return if (parts.all { it.length <= 6 }) listOf(parts.joinToString(" · ")) else parts
}

/*
 * Parts adapted from AARE (https://github.com/prototux/AARE) ui/theme/CarTheme.kt, ui/theme/AndroidAutoTheme.kt
 * and ui/car/CarFocus.kt, licensed under the GNU General Public License v3.0 (same as DroidCar); see NOTICE.
 * Modified for DroidCar.
 */
package io.github.ezn24.droidcar.carapp

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * What AARE's template renderers expect from AARE's own car shell, reduced to what DroidCar needs: the car sizes,
 * the extra colours, a clickable, the split-pane flag and a theme. The look is Android Auto's (AARE's
 * AndroidAutoTheme), so a navigation app looks the way it does in a car with Android Auto.
 */

/** Car-screen sizes (touch targets >= 76 dp, read at a glance from ~70 cm). */
@Immutable
data class CarDimens(
    val touchTarget: Dp = 76.dp,
    val railWidth: Dp = 96.dp,
    val gutter: Dp = 12.dp,
    val cardRadius: Dp = 28.dp,
    val iconSize: Dp = 36.dp,
)

val LocalCarDimens = staticCompositionLocalOf { CarDimens() }

/** Colours Material's scheme has no slot for (call buttons, CarColor's standard colours, ink on light). */
@Immutable
data class CarColors(
    val accept: Color,
    val decline: Color,
    val onCall: Color,
    val red: Color,
    val green: Color,
    val blue: Color,
    val yellow: Color,
    val inkOnLight: Color,
)

/** Android Auto's colours (AARE's AndroidAutoTheme: documented by Google or measured from its renders). */
private val AutoCarColors =
    CarColors(
        accept = Color(0xFF188038),
        decline = Color(0xFFD93025),
        onCall = Color.White,
        red = Color(0xFFF28B82),
        green = Color(0xFF81C995),
        blue = Color(0xFF8AB4F8),
        yellow = Color(0xFFFDD663),
        inkOnLight = Color(0xFF202124),
    )

val LocalCarColors = staticCompositionLocalOf { AutoCarColors }

/** True inside a split pane (AARE's side-by-side apps); DroidCar shows one car app per display. */
val LocalInSplitPane = staticCompositionLocalOf { false }

/**
 * Templates drawn over the app's live map. AARE makes glass themes' translucent cards solid here; DroidCar's car
 * colours are opaque already, so nothing changes.
 */
@Composable
fun OverMap(content: @Composable () -> Unit) = content()

/** A clickable car element; [onClick] null = not clickable now (a no-op, like AARE's). */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.carClickable(
    shape: Shape,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    onClick: (() -> Unit)?,
): Modifier =
    when {
        onClick == null -> this
        onLongClick != null ->
            combinedClickable(enabled = enabled, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
        else -> clickable(enabled = enabled, onClick = onClick)
    }

/** The car type scale (AARE's): big enough to read at a glance. */
private val CarTypography =
    Typography(
        displaySmall = TextStyle(fontSize = 44.sp, lineHeight = 52.sp, fontWeight = FontWeight.Medium),
        headlineMedium = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium),
        headlineSmall = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium),
        titleLarge = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium),
        titleMedium = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium),
        bodyLarge = TextStyle(fontSize = 24.sp, lineHeight = 32.sp),
        bodyMedium = TextStyle(fontSize = 22.sp, lineHeight = 30.sp),
        labelLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
        labelMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    )

/** Android Auto's corners (estimated from its renders, as in AARE's AndroidAutoTheme). */
private val CarShapes =
    Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )

/**
 * Android Auto's current design (AARE's AndroidAutoTheme; not affiliated with Google): true black background in day
 * and night, white text at 88 % (day) / 96 % (night), secondary text at 72 %, Google's dark-theme greys and blue.
 */
private fun autoScheme(text: Color) =
    darkColorScheme(
        primary = Color(0xFF8AB4F8),
        onPrimary = Color(0xFF062E6F),
        primaryContainer = Color(0xFF1F3A5F),
        onPrimaryContainer = Color(0xFFD3E3FD),
        secondary = Color(0xFFBDC1C6),
        onSecondary = Color(0xFF202124),
        secondaryContainer = Color(0xFF3C4043),
        onSecondaryContainer = Color(0xFFE8EAED),
        tertiary = Color(0xFFFDD663),
        onTertiary = Color(0xFF3C2F00),
        background = Color.Black,
        onBackground = text,
        surface = Color.Black,
        onSurface = text,
        surfaceVariant = Color(0xFF303134),
        onSurfaceVariant = Color(0xFFB8B8B8),
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF202124),
        surfaceContainer = Color(0xFF303134),
        surfaceContainerHigh = Color(0xFF35363A),
        surfaceContainerHighest = Color(0xFF3C4043),
        outline = Color(0xFF5F6368),
        outlineVariant = Color(0xFF3C4043),
        error = Color(0xFFF28B82),
    )

private val NightScheme = autoScheme(text = Color(0xFFF5F5F5))
private val DayScheme = autoScheme(text = Color(0xFFE0E0E0))

/** The car app host's theme: Android Auto's look (colours, corners) with AARE's car type scale. */
@Composable
fun CarHostTheme(
    night: Boolean,
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = if (night) NightScheme else DayScheme, typography = CarTypography, shapes = CarShapes) {
        CompositionLocalProvider(
            LocalCarColors provides AutoCarColors,
            LocalCarDimens provides CarDimens(cardRadius = 24.dp),
            content = content,
        )
    }
}

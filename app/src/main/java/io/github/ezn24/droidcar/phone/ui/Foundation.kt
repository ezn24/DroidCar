/*
 * Ported from Morphe Manager (GPL-3.0), https://github.com/MorpheApp/morphe-manager:
 * ui/screen/shared/Defaults.kt, Animations.kt, PressFeedback.kt, ShapedInteraction.kt, ConnectedShapes.kt.
 * Adapted for DroidCar (trimmed to what the phone UI uses).
 */
@file:Suppress("ktlint:standard:function-naming", "ktlint:standard:property-naming")

package io.github.ezn24.droidcar.phone.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Sizes, spacing and durations shared by every phone screen (Morphe's Defaults). */
object Defaults {
    val CardElevation = 2.dp
    val CornerExtraSmall = 4.dp
    val CornerSmall = 8.dp
    val CornerMedium = 12.dp
    val CornerLarge = 16.dp
    val CornerLargeIncreased = 20.dp
    val CornerExtraLarge = 28.dp
    val IconSize = 24.dp
    val IconSizeSmall = 20.dp
    val MinTouchTarget = 48.dp
    val TallTouchTarget = 52.dp
    val PillHeight = 36.dp
    val PillHeightLarge = 40.dp
    val PillShape = RoundedCornerShape(50)
    val ContentMaxWidth = 560.dp
    val SpaceExtraSmall = 4.dp
    val SpaceSmall = 8.dp
    val SpaceMedium = 12.dp
    val SpaceLarge = 16.dp
    val SpaceExtraLarge = 24.dp
    val SpaceExtraExtraLarge = 32.dp

    /** Dialog enter / exit and overlay transitions. */
    const val ANIMATION_DURATION = 220

    /** Shorter fade inside spring-based exits. */
    const val ANIMATION_DURATION_SHORT = 180

    /** Start / end scale of a dialog. */
    const val DIALOG_SCALE = 0.95f

    const val DISABLED_ALPHA = 0.38f
}

private const val SHARED_AXIS_DURATION = 300
private const val SHARED_AXIS_FADE_OUT = 90
private const val SHARED_AXIS_FADE_IN = SHARED_AXIS_DURATION - SHARED_AXIS_FADE_OUT
private const val SHARED_AXIS_Z_BELOW = 0.8f
private const val SHARED_AXIS_Z_ABOVE = 1.1f
private val SharedAxisScale = tween<Float>(SHARED_AXIS_DURATION, easing = FastOutSlowInEasing)
private val SharedAxisFadeIn = fadeIn(tween(SHARED_AXIS_FADE_IN, delayMillis = SHARED_AXIS_FADE_OUT, easing = LinearOutSlowInEasing))
private val SharedAxisFadeOut = fadeOut(tween(SHARED_AXIS_FADE_OUT, easing = FastOutLinearInEasing))

/** Material's shared Z axis for a screen opened deeper than the one it came from; back runs it in reverse. */
fun sharedAxisZEnter(forward: Boolean): EnterTransition =
    scaleIn(SharedAxisScale, initialScale = if (forward) SHARED_AXIS_Z_BELOW else SHARED_AXIS_Z_ABOVE) + SharedAxisFadeIn

/** The screen making way in a [sharedAxisZEnter]. */
fun sharedAxisZExit(forward: Boolean): ExitTransition =
    scaleOut(SharedAxisScale, targetScale = if (forward) SHARED_AXIS_Z_ABOVE else SHARED_AXIS_Z_BELOW) + SharedAxisFadeOut

/** Transitions shared by every dialog, fold and pill, so they move in step. */
object Animations {
    fun <T> defaultTween(
        duration: Int = Defaults.ANIMATION_DURATION,
        easing: androidx.compose.animation.core.Easing = LinearOutSlowInEasing,
    ) = tween<T>(duration, easing = easing)

    val fadeIn = fadeIn(animationSpec = defaultTween())
    val fadeOut = fadeOut(animationSpec = defaultTween())
    val dialogEnter = fadeIn + scaleIn(initialScale = Defaults.DIALOG_SCALE, animationSpec = defaultTween(easing = FastOutSlowInEasing))
    val dialogExit = fadeOut + scaleOut(targetScale = Defaults.DIALOG_SCALE, animationSpec = defaultTween(easing = FastOutSlowInEasing))

    /** The spring rows move on when a list filters, folds or reorders. */
    fun <T> listSpring(dampingRatio: Float = 0.8f): SpringSpec<T> = spring(stiffness = 400f, dampingRatio = dampingRatio)

    val expandFadeEnter = expandVertically(defaultTween()) + fadeIn(defaultTween())
    val shrinkFadeExit = shrinkVertically(defaultTween()) + fadeOut(defaultTween(Defaults.ANIMATION_DURATION_SHORT))
    val pillEnter = fadeIn + scaleIn(defaultTween(), initialScale = 0.8f)
    val pillExit = fadeOut + scaleOut(defaultTween(), targetScale = 0.8f)
    val popEnter =
        scaleIn(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), initialScale = 0.6f) +
            fadeIn(tween(Defaults.ANIMATION_DURATION_SHORT))
    val popExit = fadeOut + scaleOut(defaultTween(), targetScale = 0.8f)
    val springSlideUpEnter =
        slideInVertically(spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) { it / 2 } +
            fadeIn(tween(Defaults.ANIMATION_DURATION_SHORT))
    val springSlideDownExit =
        slideOutVertically(defaultTween(200, FastOutLinearInEasing)) { it / 2 } + fadeOut(tween(Defaults.ANIMATION_DURATION_SHORT))
}

// ---- Press feedback (Morphe PressFeedback.kt) ----

/** How far a control sinks while held, shared so every button pushes back the same. */
const val PressedScale = 0.97f
private const val PressedCornerScale = 0.5f

@Composable
fun rememberPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = PressedScale,
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press_scale",
    )
}

/** Sinks the node while [interactionSource] reports a press, read in the layer so holding only repaints. */
@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = PressedScale,
): Modifier {
    val scale = rememberPressScale(interactionSource, enabled, pressedScale)
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

@Composable
fun rememberPressProgress(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (enabled && pressed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "press_progress",
    )
}

/** [shape] with its corners rounding down while pressed, so the button answers with its outline too. */
@Composable
fun rememberPressShape(
    interactionSource: InteractionSource,
    shape: Shape,
    enabled: Boolean = true,
): Shape {
    val progress by rememberPressProgress(interactionSource, enabled)
    return remember(shape, progress) { shape.pressed(progress) }
}

fun Shape.pressed(progress: Float): Shape {
    if (this !is CornerBasedShape || progress == 0f) return this
    val scale = lerp(1f, PressedCornerScale, progress)
    return copy(
        topStart = ScaledCornerSize(topStart, scale),
        topEnd = ScaledCornerSize(topEnd, scale),
        bottomEnd = ScaledCornerSize(bottomEnd, scale),
        bottomStart = ScaledCornerSize(bottomStart, scale),
    )
}

private data class ScaledCornerSize(
    val base: CornerSize,
    val scale: Float,
) : CornerSize {
    override fun toPx(
        shapeSize: Size,
        density: Density,
    ): Float = base.toPx(shapeSize, density) * scale
}

/** [onClick] preceded by a key-press haptic tick. */
@Composable
fun rememberHapticClick(onClick: () -> Unit): () -> Unit {
    val view = LocalView.current
    return remember(view, onClick) {
        {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }
}

// ---- Shaped interaction (Morphe ShapedInteraction.kt) ----

/** Clickable on [shape]: clipped, rippled, sinking and with a haptic tick, the way every Morphe control answers. */
@Composable
fun Modifier.pressClickable(
    shape: Shape,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressedShape = rememberPressShape(source, shape, enabled)
    val click = rememberHapticClick(onClick)
    return this
        .pressScale(source, enabled)
        .clip(pressedShape)
        .clickable(interactionSource = source, indication = ripple(), enabled = enabled, role = role, onClick = click)
}

/** Toggleable on [shape], with the same press answer as [pressClickable]. */
@Composable
fun Modifier.pressToggleable(
    shape: Shape,
    value: Boolean,
    enabled: Boolean = true,
    onValueChange: (Boolean) -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressedShape = rememberPressShape(source, shape, enabled)
    val view = LocalView.current
    return this
        .pressScale(source, enabled)
        .clip(pressedShape)
        .toggleable(value = value, interactionSource = source, indication = ripple(), enabled = enabled, role = Role.Switch) {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onValueChange(it)
        }
}

// ---- Connected shapes (Morphe ConnectedShapes.kt) ----

private val InnerCorner = CornerSize(4.dp)

/** Shapes of the members of a connected group: [outer] on the group's edges, nearly square where two meet. */
@Immutable
class ConnectedShapes private constructor(
    outer: CornerSize,
) {
    private val single = RoundedCornerShape(outer)
    val top = RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = InnerCorner, bottomEnd = InnerCorner)
    val middle = RoundedCornerShape(InnerCorner)
    val bottom = RoundedCornerShape(topStart = InnerCorner, topEnd = InnerCorner, bottomStart = outer, bottomEnd = outer)
    val leading = RoundedCornerShape(topStart = outer, bottomStart = outer, topEnd = InnerCorner, bottomEnd = InnerCorner)
    val trailing = RoundedCornerShape(topStart = InnerCorner, bottomStart = InnerCorner, topEnd = outer, bottomEnd = outer)

    fun inColumn(
        index: Int,
        count: Int,
    ): RoundedCornerShape =
        when {
            count == 1 -> single
            index == 0 -> top
            index == count - 1 -> bottom
            else -> middle
        }

    fun inRow(
        index: Int,
        count: Int,
    ): RoundedCornerShape =
        when {
            count == 1 -> single
            index == 0 -> leading
            index == count - 1 -> trailing
            else -> middle
        }

    companion object {
        val Pill = ConnectedShapes(CornerSize(50))
        val Card = ConnectedShapes(CornerSize(Defaults.CornerLargeIncreased))
    }
}

/** Gap between the members of a connected group. */
val SegmentGap = 3.dp

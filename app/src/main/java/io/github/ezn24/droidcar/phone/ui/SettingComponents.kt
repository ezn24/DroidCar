/*
 * Ported from Morphe Manager (GPL-3.0), https://github.com/MorpheApp/morphe-manager:
 * ui/screen/shared/SettingComponents.kt (SurfaceCard, SettingsItem, SettingsSwitchItem, ToggleSwitch, SectionTitle,
 * ExpandChevron, StatusCircleIcon, IconTextRow), ExpandableSurface.kt, ActionPillButton.kt.
 * Adapted for DroidCar: drawable icons, groups shaped by index instead of a segment registry.
 */
@file:Suppress("ktlint:standard:function-naming", "ktlint:standard:property-naming")

package io.github.ezn24.droidcar.phone.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R

/** Hairline of a card: the outline at low alpha, so cards hold apart from a black background too. */
@Composable
fun cardBorder(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDarkTheme()) 0.5f else 0.7f))

/** Base card: [cardFill] surface, outlined, clickable with Morphe's press answer when [onClick] is set. */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerLarge),
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    color: Color = cardFill(),
    content: @Composable () -> Unit,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.pressClickable(shape, enabled, onClick = onClick) else Modifier),
        shape = shape,
        color = color,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = cardBorder(),
        content = content,
    )
}

/**
 * Rows of a connected group: each gets its place's shape (outer corners on the group's edges, 4dp where two meet)
 * and the groups's gap, so they read as one piece of separate rows.
 */
@Composable
fun SettingsGroup(
    rows: List<@Composable (Shape) -> Unit>,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
        rows.forEachIndexed { i, row -> row(ConnectedShapes.Card.inColumn(i, rows.size)) }
    }
}

/** Title over a section, lighter than the cards below so they carry the weight. */
@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = Defaults.SpaceLarge, end = Defaults.SpaceLarge, top = Defaults.SpaceLarge, bottom = Defaults.SpaceSmall)
                .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke(this)
    }
}

/** 24dp icon in the primary colour (Morphe ThemedIcon). */
@Composable
fun ThemedIcon(
    icon: Int,
    modifier: Modifier = Modifier,
    size: Dp = Defaults.IconSize,
    tint: Color = MaterialTheme.colorScheme.primary,
    contentDescription: String? = null,
) {
    Icon(painterResource(icon), contentDescription = contentDescription, tint = tint, modifier = modifier.size(size))
}

@Composable
fun ForwardChevron(tint: Color = MaterialTheme.colorScheme.primary) {
    ThemedIcon(R.drawable.ic_chev_right, tint = tint, size = 22.dp)
}

/** Chevron that turns over as [expanded] changes, so a fold reads as one control in both states. */
@Composable
fun ExpandChevron(
    expanded: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, tween(Defaults.ANIMATION_DURATION), label = "expand_chevron")
    Icon(
        painterResource(R.drawable.ic_chev_down),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = rotation },
    )
}

/** Icon, title over a description, and a trailing slot (Morphe IconTextRow). */
@Composable
fun IconTextRow(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceMedium + 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(keepTail(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = titleColor)
            if (!description.isNullOrEmpty()) {
                Text(
                    clauseLines(description),
                    style = MaterialTheme.typography.bodyMedium.copy(lineBreak = CenteredBreak),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke()
    }
}

/** Standard settings row: icon, title, subtitle, a trailing chevron or [status]. */
@Composable
fun SettingsItem(
    title: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerLarge),
    icon: Int? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
    status: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = if (onClick != null) ({ ForwardChevron() }) else null,
) {
    SurfaceCard(modifier = modifier, shape = shape, onClick = onClick, enabled = enabled) {
        IconTextRow(
            title = title,
            description = subtitle,
            modifier = Modifier.padding(Defaults.SpaceLarge),
            leading = icon?.let { { ThemedIcon(it) } },
            trailing = status ?: trailing,
        )
    }
}

/** Switch with a check / close icon in the thumb (Morphe ToggleSwitch). */
@Composable
fun ToggleSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = SwitchDefaults.colors(checkedIconColor = MaterialTheme.colorScheme.primary),
        thumbContent = {
            Icon(
                painterResource(if (checked) R.drawable.ic_check_solid else R.drawable.ic_close),
                contentDescription = null,
                modifier = Modifier.size(SwitchDefaults.IconSize),
            )
        },
    )
}

/** Settings row trailed by a switch; tapping anywhere on the row toggles it. */
@Composable
fun SettingsSwitchItem(
    title: String,
    checked: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerLarge),
    icon: Int? = null,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Surface(
        modifier = modifier.fillMaxWidth().pressToggleable(shape, checked, enabled) { onToggle(it) },
        shape = shape,
        color = cardFill(),
        border = cardBorder(),
    ) {
        IconTextRow(
            title = title,
            description = subtitle,
            modifier = Modifier.padding(Defaults.SpaceLarge),
            leading = icon?.let { { ThemedIcon(it) } },
            trailing = { ToggleSwitch(checked = checked, onCheckedChange = null, enabled = enabled) },
        )
    }
}

/** Small filled circle with an icon, a compact status mark. */
@Composable
fun StatusCircleIcon(
    icon: Int,
    container: Color,
    content: Color,
    size: Dp = 24.dp,
) {
    Box(modifier = Modifier.size(size).background(container, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(size * 0.6f))
    }
}

/** A short state chip (pending / action hints). */
@Composable
fun StateChip(
    text: String,
    container: Color = MaterialTheme.colorScheme.tertiaryContainer,
    content: Color = MaterialTheme.colorScheme.onTertiaryContainer,
) {
    Box(
        modifier = Modifier.heightIn(min = 28.dp).background(container, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

enum class PillTone { Primary, Tonal, Outlined, Destructive }

/** Pill button (Morphe ActionPillButton): 52dp tall, filled / tonal / outlined / destructive, press answer + haptics. */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: PillTone = PillTone.Primary,
    icon: Int? = null,
    enabled: Boolean = true,
    height: Dp = Defaults.TallTouchTarget,
) {
    val scheme = MaterialTheme.colorScheme
    val (fill, content) =
        when (tone) {
            PillTone.Primary -> null to scheme.onPrimary
            PillTone.Tonal -> scheme.secondaryContainer to scheme.onSecondaryContainer
            PillTone.Outlined -> Color.Transparent to scheme.onSurface
            PillTone.Destructive -> scheme.errorContainer to scheme.onErrorContainer
        }
    val shape = Defaults.PillShape
    Surface(
        modifier =
            modifier
                .height(height)
                .pressClickable(shape, enabled, onClick = onClick),
        shape = shape,
        color = Color.Transparent,
        border = if (tone == PillTone.Outlined) BorderStroke(1.dp, scheme.outline) else null,
    ) {
        Row(
            modifier =
                Modifier
                    .then(
                        if (tone == PillTone.Primary) {
                            Modifier.background(Brush.horizontalGradient(listOf(scheme.primary, scheme.tertiary)), shape)
                        } else {
                            Modifier.background(fill ?: Color.Transparent, shape)
                        },
                    ).padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
            }
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/**
 * A card that folds open: a header row with a turning chevron, and [content] unrolling under it
 * (Morphe ExpandableSurface).
 */
@Composable
fun ExpandableCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerLargeIncreased),
    icon: Int? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth().animateContentSize(Animations.listSpring()),
        shape = shape,
        color = cardFill(),
        border = cardBorder(),
    ) {
        Column {
            Box(Modifier.pressClickable(shape, onClick = onToggle)) {
                IconTextRow(
                    title = title,
                    description = subtitle,
                    modifier = Modifier.padding(Defaults.SpaceLarge),
                    leading = icon?.let { { ThemedIcon(it) } },
                    trailing = { ExpandChevron(expanded) },
                )
            }
            AnimatedVisibility(visible = expanded, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                Column(
                    Modifier.padding(start = Defaults.SpaceLarge, end = Defaults.SpaceLarge, bottom = Defaults.SpaceLarge),
                    content = content,
                )
            }
        }
    }
}

/** Two values on a line inside a card (label / value), for details blocks. */
@Composable
fun InfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.4f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.6f),
            textAlign = TextAlign.End,
        )
    }
}

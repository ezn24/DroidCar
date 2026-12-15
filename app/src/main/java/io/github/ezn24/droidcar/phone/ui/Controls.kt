/*
 * Ported from Morphe Manager (GPL-3.0), https://github.com/MorpheApp/morphe-manager:
 * ui/screen/shared/MorpheDialog.kt (dialog shell, enter / exit), SettingsSlider.kt, ConnectedButtonGroup.kt,
 * SearchBar.kt. Adapted for DroidCar: plain Compose Dialog, drawable icons, no Morphe branding.
 */
package io.github.ezn24.droidcar.phone.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.AppIcons
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import kotlin.math.roundToInt

/** A launcher icon with rounded corners, rendered once per app. */
@Composable
fun AppIcon(
    entry: VirtualLauncher.AppEntry,
    size: Dp = 36.dp,
) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bitmap = remember(entry.component, px) { AppIcons.rounded(entry.icon, px).asImageBitmap() }
    Image(bitmap, contentDescription = null, modifier = Modifier.size(size))
}

/**
 * Slider row: title and the live value on one line, the note under it, the slider below (Morphe SettingsSlider).
 * [steps] count the stops between the ends, so integer settings snap.
 */
@Composable
fun SettingsSliderItem(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueText: String,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(Defaults.CornerLarge),
    icon: Int? = null,
    subtitle: String? = null,
    onFinished: () -> Unit = {},
) {
    SurfaceCard(modifier = modifier, shape = shape) {
        Column(
            Modifier.padding(
                start = Defaults.SpaceLarge,
                end = Defaults.SpaceLarge,
                top = Defaults.SpaceLarge,
                bottom = Defaults.SpaceSmall,
            ),
        ) {
            IconTextRow(
                title = title,
                description = subtitle,
                leading = icon?.let { { ThemedIcon(it) } },
                trailing = {
                    Box(
                        Modifier
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                CircleShape,
                            ).padding(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            valueText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                },
            )
            // More than a handful of stops draws a row of dots; the caller snaps those values itself instead
            Slider(
                value = value,
                onValueChange = onChange,
                valueRange = range,
                steps =
                    if (steps <=
                        10
                    ) {
                        steps
                    } else {
                        0
                    },
                onValueChangeFinished = onFinished,
            )
        }
    }
}

/** Snaps a slider position to the integer grid of [step] starting at [min]. */
fun snapTo(
    value: Float,
    min: Int,
    step: Int,
): Int = min + ((value - min) / step).roundToInt() * step

/**
 * One choice of a few, as connected buttons that share a group outline (Morphe ConnectedButtonGroup): the selected
 * one fills with the accent, its neighbours stay tonal.
 */
@Composable
fun SegmentedChoice(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(SegmentGap)) {
        options.forEachIndexed { i, label ->
            val shape = ConnectedShapes.Pill.inRow(i, options.size)
            val on = i == selected
            // M3 outlined segmented button: every segment carries a 1dp outline so the choices read apart; the selected
            // one is filled with the primary colour and outlined in it, the others stay unfilled
            val fill by animateColorAsState(
                if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                label = "segment_fill",
            )
            val stroke by animateColorAsState(
                if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                label = "segment_stroke",
            )
            val text by animateColorAsState(
                if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "segment_text",
            )
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .pressClickable(shape, enabled) { if (!on) onSelect(i) }
                    .background(fill, shape)
                    .border(1.dp, stroke, shape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = text,
                    maxLines = 1,
                )
            }
        }
    }
}

/** A row holding a title / note and a [SegmentedChoice] under it. */
@Composable
fun SettingsSegmentItem(
    title: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    shape: Shape,
    icon: Int? = null,
    subtitle: String? = null,
) {
    SurfaceCard(shape = shape) {
        Column(Modifier.padding(Defaults.SpaceLarge)) {
            IconTextRow(title = title, description = subtitle, leading = icon?.let { { ThemedIcon(it) } })
            Spacer(Modifier.height(Defaults.SpaceMedium))
            SegmentedChoice(options, selected, onSelect)
        }
    }
}

/** A row that shows its current value and opens a choice dialog. */
@Composable
fun SettingsValueItem(
    title: String,
    value: String,
    onClick: () -> Unit,
    shape: Shape,
    icon: Int? = null,
    subtitle: String? = null,
) {
    SurfaceCard(shape = shape, onClick = onClick) {
        Row(Modifier.padding(Defaults.SpaceLarge), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                ThemedIcon(icon)
                Spacer(Modifier.width(Defaults.SpaceMedium + 4.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                // The value sits under the title, so a long note keeps the full row width
                Text(
                    value,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        clauseLines(subtitle),
                        style = MaterialTheme.typography.bodyMedium.copy(lineBreak = CenteredBreak),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(Defaults.SpaceSmall))
            ForwardChevron()
        }
    }
}

/**
 * The dialog shell (Morphe MorpheDialog): 28dp sheet on the surface colour, title + optional message, a body, and
 * the actions at the bottom right; it scales in from 0.95 and fades.
 */
@Composable
fun PhoneDialog(
    onDismiss: () -> Unit,
    title: String,
    message: String? = null,
    actions: @Composable () -> Unit = {},
    body: @Composable ColumnScope.() -> Unit = {},
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogSheet(title, message, actions, body = body)
    }
}

/**
 * The sheet of [PhoneDialog] without a window of its own, for hosts that already are one (the View dialogs drawn
 * with Compose, `ui/ComposeDialogs`). [scrollMessage] lets a long message scroll inside a capped height.
 */
@Composable
fun DialogSheet(
    title: String,
    message: String?,
    actions: @Composable () -> Unit,
    stackedActions: Boolean = false,
    scrollMessage: Boolean = false,
    body: @Composable ColumnScope.() -> Unit = {},
) {
    val state = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(state, enter = Animations.dialogEnter, exit = Animations.dialogExit) {
        Surface(
            modifier =
                Modifier
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = 640.dp),
            shape = RoundedCornerShape(Defaults.CornerExtraLarge),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = cardBorder(),
        ) {
            Column(Modifier.padding(top = 24.dp, bottom = 16.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.headerTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                if (!message.isNullOrEmpty()) {
                    Text(
                        descriptionText(message),
                        style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LongTextBreak),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier =
                            Modifier
                                .padding(start = 24.dp, end = 24.dp, top = 12.dp)
                                .then(
                                    if (scrollMessage) Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()) else Modifier,
                                ),
                    )
                }
                Column(Modifier.weight(1f, fill = false).padding(top = 12.dp), content = body)
                if (stackedActions) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                    ) { actions() }
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall, Alignment.End),
                    ) { actions() }
                }
            }
        }
    }
}

/** Text button of a dialog. */
@Composable
fun DialogButton(
    text: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val color =
        when {
            !enabled -> scheme.onSurface.copy(alpha = 0.38f)
            filled && danger -> scheme.onErrorContainer
            filled -> scheme.onPrimary
            danger -> scheme.error
            else -> scheme.primary
        }
    val fill =
        when {
            !filled -> androidx.compose.ui.graphics.Color.Transparent
            !enabled -> scheme.onSurface.copy(alpha = 0.12f)
            danger -> scheme.errorContainer
            else -> scheme.primary
        }
    Box(
        modifier
            .heightIn(min = 44.dp)
            .pressClickable(Defaults.PillShape, enabled, onClick = onClick)
            .background(fill, Defaults.PillShape)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** Single choice in a dialog: radio rows, closing on pick. */
@Composable
fun ChoiceDialog(
    title: String,
    options: List<String>,
    selected: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    PhoneDialog(onDismiss = onDismiss, title = title) {
        options.forEachIndexed { i, label ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .pressClickable(RoundedCornerShape(Defaults.CornerLarge)) {
                        onSelect(i)
                        onDismiss()
                    }.padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioMark(i == selected)
                Spacer(Modifier.width(Defaults.SpaceLarge))
                Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
fun RadioMark(on: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val ring by animateColorAsState(if (on) scheme.primary else scheme.outline, label = "radio_ring")
    Box(
        Modifier
            .size(22.dp)
            .background(ring, CircleShape)
            .padding(2.dp)
            .background(scheme.surfaceContainerHigh, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(on, enter = Animations.popEnter, exit = Animations.popExit) {
            Box(Modifier.size(11.dp).background(scheme.primary, CircleShape))
        }
    }
}

@Composable
fun CheckMark(on: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (on) scheme.primary else androidx.compose.ui.graphics.Color.Transparent, label = "check_fill")
    val ring by animateColorAsState(if (on) scheme.primary else scheme.outline, label = "check_ring")
    Box(
        Modifier
            .size(
                24.dp,
            ).clip(
                RoundedCornerShape(7.dp),
            ).background(ring)
            .padding(2.dp)
            .background(if (on) fill else scheme.surfaceContainerHigh, RoundedCornerShape(5.dp)),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedVisibility(on, enter = Animations.popEnter, exit = Animations.popExit) {
            Icon(
                painterResource(R.drawable.ic_check_solid),
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Rounded search field with a leading magnifier (Morphe SearchBar). */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(scheme.surfaceContainerHighest, CircleShape)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(Defaults.SpaceMedium))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AnimatedVisibility(value.isNotEmpty(), enter = Animations.popEnter, exit = Animations.popExit) {
            Box(Modifier.size(32.dp).pressClickable(CircleShape) { onValueChange("") }, contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * App picker dialog: search field over a list of apps, each with a radio ([multi] false, closes on pick) or a
 * check mark ([multi] true, kept open until the actions).
 */
@Composable
fun AppPickerDialog(
    title: String,
    apps: List<VirtualLauncher.AppEntry>,
    isSelected: (VirtualLauncher.AppEntry) -> Boolean,
    onPick: (VirtualLauncher.AppEntry) -> Unit,
    onDismiss: () -> Unit,
    searchPlaceholder: String,
    emptyText: String,
    matches: (String, VirtualLauncher.AppEntry) -> Boolean,
    multi: Boolean = false,
    header: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, apps) { apps.filter { matches(query, it) } }
    PhoneDialog(onDismiss = onDismiss, title = title, actions = actions) {
        header()
        SearchField(query, { query = it }, searchPlaceholder, Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(Defaults.SpaceSmall))
        if (filtered.isEmpty()) {
            Text(
                descriptionText(emptyText),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            items(filtered, key = { it.component.flattenToString() }) { entry ->
                Row(
                    Modifier
                        .animateItem(placementSpec = Animations.listSpring())
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .pressClickable(RoundedCornerShape(Defaults.CornerLarge)) {
                            onPick(entry)
                            if (!multi) onDismiss()
                        }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(entry, 36.dp)
                    Spacer(Modifier.width(Defaults.SpaceLarge))
                    Text(
                        entry.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (multi) CheckMark(isSelected(entry)) else RadioMark(isSelected(entry))
                }
            }
        }
    }
}

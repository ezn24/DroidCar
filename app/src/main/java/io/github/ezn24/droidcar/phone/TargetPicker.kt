/*
 * Target car picker sheet. Dialog shell, rows and motion follow Morphe Manager (GPL-3.0,
 * https://github.com/MorpheApp/morphe-manager); the pairing / scan logic stays in MainActivity.
 */
package io.github.ezn24.droidcar.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.phone.ui.Animations
import io.github.ezn24.droidcar.phone.ui.ConnectedShapes
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.DialogSheet
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SegmentGap
import io.github.ezn24.droidcar.phone.ui.StateChip
import io.github.ezn24.droidcar.phone.ui.SurfaceCard
import io.github.ezn24.droidcar.phone.ui.ThemedIcon

/** One device of the picker; [device] is the platform BluetoothDevice the activity acts on. */
class TargetRow(
    val name: String,
    val detail: String,
    val current: Boolean,
    val device: Any?,
)

/** Observable state of the open picker: MainActivity's scan and pairing callbacks write it, the sheet reads it. */
class TargetPickerUi {
    var autoCurrent by mutableStateOf(false)
    val bonded = mutableStateListOf<TargetRow>()
    val scanned = mutableStateListOf<TargetRow>()
    var status by mutableStateOf<String?>(null)
    var warn by mutableStateOf(false)
    var scanning by mutableStateOf(false)
}

/**
 * Picker body: "Auto" on top (a mode, not a device), the paired devices, then nearby devices from the live scan with
 * a rescan button. The current choice carries a filled "current" chip; others a tonal "select" / "pair".
 */
@Composable
fun TargetPickerSheet(
    ui: TargetPickerUi,
    onAuto: () -> Unit,
    onPick: (TargetRow) -> Unit,
    onPair: (TargetRow) -> Unit,
    onRescan: () -> Unit,
    onCancel: () -> Unit,
) {
    val current = stringResource(R.string.screen_065)
    val select = stringResource(R.string.ui_110)
    val pair = stringResource(R.string.screen_069)
    DialogSheet(
        title = stringResource(R.string.ui_074),
        message = stringResource(R.string.ui_075),
        actions = { DialogButton(stringResource(R.string.ui_081), onCancel) },
    ) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).padding(horizontal = 16.dp)) {
            item(key = "auto") {
                DeviceRow(
                    TargetRow(stringResource(R.string.screen_063), stringResource(R.string.screen_064), ui.autoCurrent, null),
                    if (ui.autoCurrent) current else select,
                    R.drawable.ic_restart,
                    ConnectedShapes.Card.inColumn(0, 1),
                ) { onAuto() }
            }
            item(key = "bonded_title") { SectionTitle(stringResource(R.string.ui_076)) }
            if (ui.bonded.isEmpty()) {
                item(key = "bonded_empty") {
                    Text(
                        io.github.ezn24.droidcar.phone.ui
                            .descriptionText(stringResource(R.string.ui_077)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            itemsIndexed(ui.bonded, key = { _, r -> "b" + r.detail }) { i, row ->
                DeviceRow(
                    row,
                    if (row.current) current else select,
                    R.drawable.ic_car,
                    ConnectedShapes.Card.inColumn(i, ui.bonded.size),
                    Modifier.animateItem(placementSpec = Animations.listSpring()),
                ) {
                    onPick(row)
                }
            }
            item(key = "scan_title") {
                SectionTitle(stringResource(R.string.ui_078)) {
                    Box(Modifier.padding(start = 8.dp)) { DialogButton(stringResource(R.string.ui_079), onRescan) }
                }
            }
            item(key = "scan_status") {
                AnimatedVisibility(ui.status != null, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (ui.scanning && !ui.warn) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            io.github.ezn24.droidcar.phone.ui
                                .descriptionText(ui.status.orEmpty()),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ui.warn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            itemsIndexed(ui.scanned, key = { _, r -> "s" + r.detail }) { i, row ->
                DeviceRow(
                    row,
                    pair,
                    R.drawable.ic_bluetooth,
                    ConnectedShapes.Card.inColumn(i, ui.scanned.size),
                    Modifier.animateItem(placementSpec = Animations.listSpring()),
                ) {
                    onPair(row)
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(
    row: TargetRow,
    action: String,
    icon: Int,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.padding(bottom = SegmentGap)) {
        SurfaceCard(shape = shape, onClick = onClick) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier.size(36.dp).background(if (row.current) scheme.primary else scheme.surfaceContainerHighest, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ThemedIcon(icon, size = 20.dp, tint = if (row.current) scheme.onPrimary else scheme.primary)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        row.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = if (row.current) scheme.primary else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        io.github.ezn24.droidcar.phone.ui
                            .descriptionText(row.detail),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StateChip(
                    if (row.current) "✓ $action" else action,
                    container = if (row.current) scheme.primary else scheme.secondaryContainer,
                    content = if (row.current) scheme.onPrimary else scheme.onSecondaryContainer,
                )
            }
        }
    }
}

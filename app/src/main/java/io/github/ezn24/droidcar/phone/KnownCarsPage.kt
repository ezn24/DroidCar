/*
 * Phone-only page: the head units that connected at least once, per protocol, with what each one keeps for itself.
 * Layout follows Morphe Manager's settings lists (GPL-3.0, https://github.com/MorpheApp/morphe-manager).
 */
package io.github.ezn24.droidcar.phone

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.CarCompatibility
import io.github.ezn24.droidcar.HeadUnitProfile
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.bt.TargetDevicePrefs
import io.github.ezn24.droidcar.cars.KnownCars
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol
import io.github.ezn24.droidcar.phone.ui.ChoiceDialog
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.PhoneDialog
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SettingsItem

/** [PhoneUiModel.route] of this page: outside the car menu ids, so the car's settings never list it. */
const val KNOWN_CARS_ROUTE = 100

internal fun protocolLabel(p: ConnectProtocol): String =
    when (p) {
        ConnectProtocol.CARPLAY -> "CarPlay"
        ConnectProtocol.ANDROID_AUTO -> "Android Auto"
        ConnectProtocol.CARLIFE -> "CarLife"
        ConnectProtocol.CARLINK -> "CarLink"
        else -> p.name
    }

@Composable
internal fun KnownCarsPage(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var cars by remember { mutableStateOf(KnownCars.list(context)) }
    DisposableEffect(Unit) {
        val l: () -> Unit = { cars = KnownCars.list(context) }
        KnownCars.addListener(l)
        onDispose { KnownCars.removeListener(l) }
    }
    var forget by remember { mutableStateOf<KnownCars.Car?>(null) }
    SubpageScaffold(stringResource(R.string.known_cars_title), onBack) {
        val targets =
            cars
                .filter {
                    it.protocol == ConnectProtocol.CARPLAY && !it.key.startsWith("wifi:")
                }.associate { it.key to it.name }
                .toMutableMap()
        TargetDevicePrefs.get(context)?.let { targets[it.address] = it.name }
        // Only cars of a platform with sibling profiles (BMW MGU, VW, GM A2) have anything to choose here; ChairPlay, boxes
        // and cars not identified yet only offered "automatic / original" and listed every car a second time (2026-12-16).
        val identities = cars.filter { it.protocol == ConnectProtocol.CARPLAY }.associate { it.key to it.detail }
        targets.keys.retainAll { CarCompatibility.family(context, it, identities[it]).options().isNotEmpty() }
        if (targets.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.compat_title)) }
            item {
                SettingsGroup(
                    targets.map { (address, name) ->
                        val row: @Composable (Shape) -> Unit = { shape ->
                            androidx.compose.runtime.key(address) { CompatibilityRow(address, name, identities[address], shape) }
                        }
                        row
                    },
                )
            }
            item { PageNote(stringResource(R.string.compat_hint)) }
        }
        if (cars.isEmpty() && targets.isEmpty()) {
            item { SectionTitle(stringResource(R.string.known_cars_empty)) }
        }
        for (protocol in ConnectProtocol.entries) {
            val group = cars.filter { it.protocol == protocol }
            if (group.isEmpty()) continue
            item { SectionTitle(protocolLabel(protocol)) }
            item {
                SettingsGroup(
                    group.map { car ->
                        val row: @Composable (Shape) -> Unit = { s ->
                            val last =
                                DateUtils
                                    .getRelativeTimeSpanString(car.lastMillis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                                    .toString()
                            val sub =
                                listOfNotNull(
                                    car.detail.takeIf { it.isNotBlank() },
                                    stringResource(R.string.known_cars_last, last, car.count),
                                ).joinToString("\n")
                            SettingsItem(
                                title = car.name,
                                subtitle = sub,
                                icon = R.drawable.ic_car,
                                onClick = { forget = car },
                                shape = s,
                            )
                        }
                        row
                    },
                )
            }
        }
        if (cars.isNotEmpty()) item { PageNote(stringResource(R.string.known_cars_note)) }
    }
    forget?.let { car ->
        PhoneDialog(
            onDismiss = { forget = null },
            title = stringResource(R.string.known_cars_forget_title, car.name),
            message = stringResource(R.string.known_cars_forget_msg),
            actions = {
                DialogButton(stringResource(R.string.ui_081), { forget = null })
                DialogButton(stringResource(R.string.known_cars_forget), {
                    forget = null
                    KnownCars.forget(context, car.protocol, car.key)
                }, danger = true)
            },
        )
    }
}

@Composable
private fun CompatibilityRow(
    address: String,
    name: String,
    identity: String?,
    shape: Shape,
) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var revision by remember(address) { mutableStateOf(0L) }
    DisposableEffect(context, address) {
        val release = CarCompatibility.observeChanges(context, address) { revision++ }
        onDispose { release() }
    }
    val family = remember(revision, address) { CarCompatibility.family(context, address, identity) }
    val manual = CarCompatibility.manual(context, address)
    val saved = CarCompatibility.saved(context, address)
    val next = manual ?: CarCompatibility.pending(context, address)
    val original = stringResource(R.string.compat_original)
    val auto = stringResource(R.string.compat_auto)
    val choices = listOf(null, HeadUnitProfile.GENERIC) + family.options()

    fun label(profile: HeadUnitProfile?) =
        when (profile) {
            null -> auto
            HeadUnitProfile.GENERIC -> original
            else -> profile.label
        }
    val summary =
        when {
            manual == HeadUnitProfile.GENERIC -> original
            next != null -> stringResource(R.string.compat_next, label(next))
            saved != null -> stringResource(R.string.compat_saved, label(saved))
            else -> auto
        }
    SettingsItem(title = name, subtitle = summary, icon = R.drawable.ic_car, onClick = { open = true }, shape = shape)
    if (open) {
        ChoiceDialog(
            title = name,
            options = choices.map { label(it) } + stringResource(R.string.compat_reset),
            selected = choices.indexOf(manual),
            onDismiss = { open = false },
            onSelect = { index ->
                CarCompatibility.learnFamily(context, address, identity)
                CarCompatibility.select(context, address, choices.getOrNull(index), reset = index == choices.size)
            },
        )
    }
}

/** Size slider of every installed map app on the car [carKey] (the Map settings page). */
@Composable
internal fun MapScaleList(carKey: String) {
    val context = LocalContext.current.applicationContext
    // Every installed map app: car screens (Waze, Google Maps) get a density for their car UI, the others for the map display
    val apps by androidx.compose.runtime.produceState<List<Pair<String, String>>?>(null) {
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val pm = context.packageManager
                    val carUi =
                        io.github.ezn24.droidcar.carapp.CarAppCatalog
                            .query(context, 48)
                            .filter { it.isNavigation }
                            .map { it.packageName }
                    (
                        carUi +
                            io.github.ezn24.droidcar.launcher.VirtualLauncher
                                .installedMapPackages(context)
                    ).distinct()
                        .mapNotNull { pkg ->
                            runCatching { pkg to pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
                        }.sortedBy { it.second.lowercase() }
                }.getOrDefault(emptyList())
            }
    }
    val list = apps ?: return
    if (list.isEmpty()) {
        androidx.compose.material3.Text(
            io.github.ezn24.droidcar.phone.ui
                .descriptionText(stringResource(R.string.car_ui_scale_none)),
            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        )
        return
    }
    androidx.compose.foundation.layout.Column(
        verticalArrangement =
            androidx.compose.foundation.layout.Arrangement
                .spacedBy(8.dp),
    ) {
        list.forEach { (pkg, label) -> ScaleRow(carKey, pkg, label) }
    }
}

@Composable
private fun ScaleRow(
    carKey: String,
    pkg: String,
    label: String,
) {
    val context = LocalContext.current.applicationContext
    var value by remember { mutableStateOf(KnownCars.carUiScale(context, carKey, pkg)) }
    val shown = value ?: 1f
    androidx.compose.foundation.layout.Column {
        io.github.ezn24.droidcar.phone.ui.SettingsSliderItem(
            title = label,
            value = shown,
            range = 0.6f..1.5f,
            steps = 17,
            valueText =
                value?.let { "${(it * 100).toInt()}%" } ?: stringResource(R.string.car_ui_scale_auto),
            onChange = { value = Math.round(it * 20f) / 20f },
            onFinished = { KnownCars.setCarUiScale(context, carKey, pkg, value) },
        )
        if (value != null) {
            DialogButton(stringResource(R.string.car_ui_scale_reset), {
                value = null
                KnownCars.setCarUiScale(context, carKey, pkg, null)
            })
        }
    }
}

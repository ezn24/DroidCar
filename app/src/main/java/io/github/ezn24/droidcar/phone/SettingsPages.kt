/*
 * Phone settings subpages. Layout and interaction patterns follow Morphe Manager (GPL-3.0,
 * https://github.com/MorpheApp/morphe-manager: settings screens, connected groups, dialogs); the logic is DroidCar's
 * own, the same preferences the car settings panels write (launcher/settings/SettingsFragments.kt).
 */
package io.github.ezn24.droidcar.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.assist.AssistantMode
import io.github.ezn24.droidcar.audio.MusicInterruption
import io.github.ezn24.droidcar.bt.AutoConnectPrefs
import io.github.ezn24.droidcar.input.TouchRouter
import io.github.ezn24.droidcar.launcher.AssistiveDot
import io.github.ezn24.droidcar.launcher.ChatMode
import io.github.ezn24.droidcar.launcher.DefaultMapPrefs
import io.github.ezn24.droidcar.launcher.DefaultMusicPrefs
import io.github.ezn24.droidcar.launcher.DesktopApps
import io.github.ezn24.droidcar.launcher.DockPrefs
import io.github.ezn24.droidcar.launcher.SupersamplePrefs
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.AppOrientationCompat
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.launcher.settings.SettingsMenus
import io.github.ezn24.droidcar.launcher.settings.matchesAppSearch
import io.github.ezn24.droidcar.phone.ui.Animations
import io.github.ezn24.droidcar.phone.ui.AppIcon
import io.github.ezn24.droidcar.phone.ui.AppPickerDialog
import io.github.ezn24.droidcar.phone.ui.CheckMark
import io.github.ezn24.droidcar.phone.ui.ChoiceDialog
import io.github.ezn24.droidcar.phone.ui.ConnectedShapes
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.PhoneDialog
import io.github.ezn24.droidcar.phone.ui.RadioMark
import io.github.ezn24.droidcar.phone.ui.SearchField
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SegmentGap
import io.github.ezn24.droidcar.phone.ui.SegmentedChoice
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SettingsItem
import io.github.ezn24.droidcar.phone.ui.SettingsSegmentItem
import io.github.ezn24.droidcar.phone.ui.SettingsSliderItem
import io.github.ezn24.droidcar.phone.ui.SettingsSwitchItem
import io.github.ezn24.droidcar.phone.ui.SettingsValueItem
import io.github.ezn24.droidcar.phone.ui.SurfaceCard
import io.github.ezn24.droidcar.phone.ui.pageTitle
import io.github.ezn24.droidcar.phone.ui.pressClickable
import io.github.ezn24.droidcar.phone.ui.snapTo
import io.github.ezn24.droidcar.ui.UiStrings
import io.github.ezn24.droidcar.util.Bg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A settings subpage: a top bar with back and the page's large title, the page's list under it. */
@Composable
fun SettingsSubpage(
    model: PhoneUiModel,
    id: Int,
    onBack: () -> Unit,
) {
    when (id) {
        // App lists are real lazy items (hundreds of apps), so these pages build their own list
        SettingsMenus.DESKTOP -> DesktopPage(model, onBack)
        SettingsMenus.SUPERSAMPLE -> SupersamplePage(model, onBack)
        SettingsMenus.ORIENTATION -> OrientationPage(model, onBack)
        SettingsMenus.DOCK -> SubpageScaffold(id, onBack, dockPage(model))
        SettingsMenus.WALLPAPER -> SubpageScaffold(id, onBack, wallpaperPage(model))
        SettingsMenus.DISPLAY -> SubpageScaffold(id, onBack, displayPage(model))
        SettingsMenus.DEFAULT_MUSIC -> SubpageScaffold(id, onBack, musicPage())
        KNOWN_CARS_ROUTE -> KnownCarsPage(onBack)
        PICTURE_ROUTE -> SubpageScaffold(stringResource(R.string.sp_sec_video), onBack) { item { PictureSettings(model) } }
        DASHBOARD_ROUTE -> SubpageScaffold(stringResource(R.string.sp_sec_dashboard), onBack) { item { DashboardSettings(model) } }
        APP_LAYOUT_ROUTE -> SubpageScaffold(stringResource(R.string.page_app_layout), onBack) { item { AppLayoutSettings() } }
        else -> SubpageScaffold(id, onBack, mapPage(model))
    }
}

@Composable
private fun SubpageScaffold(
    id: Int,
    onBack: () -> Unit,
    body: LazyListScope.() -> Unit,
) = SubpageScaffold(SettingsMenus.titleOf(id), onBack, body)

/** A phone-only subpage (not one of the car's settings menus) with the same top bar. */
@Composable
internal fun SubpageScaffold(
    title: String,
    onBack: () -> Unit,
    body: LazyListScope.() -> Unit,
) {
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 8 } }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Surface(color = MaterialTheme.colorScheme.background, shadowElevation = if (scrolled) 3.dp else 0.dp) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).pressClickable(CircleShape, onClick = onBack), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_chev_left),
                        contentDescription = stringResource(R.string.sp_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.pageTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    start = Defaults.SpaceLarge,
                    end = Defaults.SpaceLarge,
                    top = Defaults.SpaceSmall,
                    bottom = Defaults.SpaceExtraLarge,
                ),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            body()
            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
}

// ---- Shared ----

/** The launchable apps, from the shared cache or scanned in the background (null while scanning). */
@Composable
private fun rememberApps(): List<VirtualLauncher.AppEntry>? {
    val context = LocalContext.current.applicationContext
    val apps by produceState(VirtualLauncher.peekCachedApps()?.takeIf { it.isNotEmpty() }) {
        if (value == null) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching {
                        VirtualLauncher
                            .launchableApps(
                                context,
                            ).also { VirtualLauncher.adoptAppsCache(it) }
                    }.getOrDefault(emptyList())
                }
        }
    }
    return apps
}

@Composable
internal fun PageNote(text: String) {
    Text(
        io.github.ezn24.droidcar.phone.ui
            .descriptionText(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = Defaults.SpaceMedium),
    )
}

@Composable
private fun Loading() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
        Spacer(Modifier.width(Defaults.SpaceMedium))
        Text(
            io.github.ezn24.droidcar.phone.ui
                .descriptionText(stringResource(R.string.ui_082)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One app row of a connected list ([index] of [count] gives its corners). */
@Composable
private fun AppRow(
    entry: VirtualLauncher.AppEntry,
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    note: @Composable (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val shape = ConnectedShapes.Card.inColumn(index, count)
    Box(modifier.padding(bottom = if (index < count - 1) SegmentGap else 0.dp)) {
        SurfaceCard(shape = shape, onClick = onClick) {
            Row(
                Modifier.padding(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceMedium),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(entry, 40.dp)
                Spacer(Modifier.width(Defaults.SpaceLarge))
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    note?.invoke()
                }
                Spacer(Modifier.width(Defaults.SpaceSmall))
                trailing()
            }
        }
    }
}

private fun LazyListScope.gap() = item { Spacer(Modifier.size(Defaults.SpaceMedium)) }

// ---- Desktop apps ----

@Composable
private fun DesktopPage(
    model: PhoneUiModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val apps = rememberApps()
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateMapOf<String, Boolean>() }
    var loaded by remember { mutableStateOf(false) }
    if (apps != null && !loaded) {
        DesktopApps.selected(context, apps).forEach { selected[it] = true }
        loaded = true
    }
    val searchHint = stringResource(R.string.search_desktop_apps)
    val noMatch = stringResource(R.string.no_matching_apps)
    val filtered = remember(apps, query) { apps?.filter { matchesAppSearch(query, it.label, it.component.packageName) } }
    SubpageScaffold(SettingsMenus.DESKTOP, onBack) {
        item(key = "search") { SearchField(query, { query = it }, searchHint) }
        item(key = "count") { SectionTitle(UiStrings.format(R.string.selected_apps, selected.count { it.value })) }
        if (filtered == null) {
            item(key = "loading") { Loading() }
            return@SubpageScaffold
        }
        if (filtered.isEmpty()) item(key = "empty") { PageNote(noMatch) }
        itemsIndexed(filtered, key = { _, e -> e.component.flattenToString() }) { i, entry ->
            val key = entry.component.flattenToString()
            val on = selected[key] == true
            AppRow(entry, i, filtered.size, modifier = Modifier.animateItem(placementSpec = Animations.listSpring()), onClick = {
                selected[key] = !on
                DesktopApps.save(context, selected.filterValues { it }.keys)
                model.snack(
                    if (!on) UiStrings.format(R.string.app_shown, entry.label) else UiStrings.format(R.string.app_hidden, entry.label),
                )
            }) { CheckMark(on) }
        }
    }
}

// ---- Supersampling ----

@Composable
private fun SupersamplePage(
    model: PhoneUiModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val apps = rememberApps()
    val modes = remember { mutableStateMapOf<String, Int>() }
    val labels = listOf(stringResource(R.string.ui_106), stringResource(R.string.ui_107), stringResource(R.string.ui_108))
    val values = listOf(SupersamplePrefs.MODE_AUTO, SupersamplePrefs.MODE_ON, SupersamplePrefs.MODE_OFF)
    SubpageScaffold(SettingsMenus.SUPERSAMPLE, onBack) {
        item(key = "note") { PageNote(UiStrings.text(R.string.ui_105)) }
        if (apps == null) {
            item(key = "loading") { Loading() }
            return@SubpageScaffold
        }
        itemsIndexed(apps, key = { _, e -> e.component.flattenToString() }) { i, entry ->
            val key = entry.component.flattenToString()
            val mode = modes[key] ?: SupersamplePrefs.mode(context, entry.component)
            val shape = ConnectedShapes.Card.inColumn(i, apps.size)
            Box(Modifier.padding(bottom = if (i < apps.size - 1) SegmentGap else 0.dp)) {
                SurfaceCard(shape = shape) {
                    Column(Modifier.padding(Defaults.SpaceLarge)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIcon(entry, 36.dp)
                            Spacer(Modifier.width(Defaults.SpaceMedium))
                            Text(
                                entry.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.size(Defaults.SpaceMedium))
                        SegmentedChoice(labels, values.indexOf(mode).coerceAtLeast(0), { idx ->
                            SupersamplePrefs.setMode(context, entry.component, values[idx])
                            modes[key] = values[idx]
                            model.snack(UiStrings.format(R.string.supersampling_saved, entry.label, labels[idx]))
                        })
                    }
                }
            }
        }
    }
}

// ---- Force landscape ----

@Composable
private fun OrientationPage(
    model: PhoneUiModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val apps = rememberApps()
    var supported by remember { mutableStateOf<Boolean?>(null) }
    var systemOn by remember { mutableStateOf<Set<String>?>(null) }
    val shown = remember { mutableStateMapOf<String, Boolean>() }
    var confirm by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        supported = withContext(Dispatchers.IO) { AppOrientationCompat.changeIdsRegistered() }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        systemOn = withContext(Dispatchers.IO) { AppOrientationCompat.systemEnabled() }
    }
    val scheme = MaterialTheme.colorScheme
    val orphans =
        remember(apps, systemOn) {
            val known = apps?.map { it.component.packageName }?.toSet() ?: return@remember emptyList()
            systemOn?.filter { it !in known }?.sorted().orEmpty()
        }
    val enabled = supported != false
    SubpageScaffold(SettingsMenus.ORIENTATION, onBack) {
        item(key = "note") { PageNote(UiStrings.text(R.string.ui_104)) }
        item(key = "unsupported") {
            AnimatedVisibility(supported == false) {
                Banner(
                    UiStrings.text(R.string.ui_117) + UiStrings.text(R.string.ui_118).trim() +
                        " (Android ${android.os.Build.VERSION.RELEASE}, SDK ${android.os.Build.VERSION.SDK_INT})",
                    scheme.errorContainer,
                    scheme.onErrorContainer,
                )
            }
        }
        if (apps == null) {
            item(key = "loading") { Loading() }
            return@SubpageScaffold
        }
        item(key = "orphans") {
            AnimatedVisibility(orphans.isNotEmpty()) {
                Banner(stringResource(R.string.sp_ori_orphans, orphans.size), scheme.tertiaryContainer, scheme.onTertiaryContainer) {
                    confirm =
                        UiStrings.text(R.string.ui_120) + orphans.joinToString("\n") { "· $it" } + UiStrings.text(R.string.ui_129) to
                        orphans
                }
            }
        }
        itemsIndexed(apps, key = { _, e -> e.component.flattenToString() }) { i, entry ->
            val pkg = entry.component.packageName
            val on = shown[pkg] ?: AppOrientationCompat.isEnabled(context, pkg)
            val onSystem = systemOn?.contains(pkg) == true
            AppRow(
                entry,
                i,
                apps.size,
                modifier = Modifier.alpha(if (enabled) 1f else 0.38f),
                onClick =
                    if (!enabled) {
                        null
                    } else {
                        {
                            val target = !on
                            shown[pkg] = target
                            AppOrientationCompat.setEnabledAsync(context, pkg, target) { result ->
                                when (result) {
                                    AppOrientationCompat.WriteResult.OK -> {
                                        systemOn = (systemOn ?: emptySet()).let { if (target) it + pkg else it - pkg }
                                        model.snack(
                                            UiStrings.format(
                                                R.string.orientation_saved,
                                                entry.label,
                                                if (target) UiStrings.text(R.string.ui_085) else UiStrings.text(R.string.ui_086),
                                            ),
                                        )
                                    }
                                    AppOrientationCompat.WriteResult.UNSUPPORTED -> {
                                        shown[pkg] = !target
                                        supported = false
                                        model.snack(
                                            UiStrings.text(
                                                if (AppOrientationCompat.changeIdsRegistered()) R.string.ui_124 else R.string.ui_125,
                                            ),
                                        )
                                    }
                                    AppOrientationCompat.WriteResult.FAILED -> {
                                        shown[pkg] = !target
                                        model.snack(UiStrings.text(R.string.ui_126))
                                    }
                                }
                            }
                        }
                    },
                note = {
                    when {
                        onSystem && on ->
                            Text(
                                io.github.ezn24.droidcar.phone.ui
                                    .descriptionText(stringResource(R.string.ui_127)),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        onSystem ->
                            Text(
                                io.github.ezn24.droidcar.phone.ui
                                    .descriptionText(stringResource(R.string.ui_128)),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = scheme.error,
                                modifier =
                                    Modifier.pressClickable(RoundedCornerShape(6.dp)) {
                                        confirm =
                                            UiStrings.format(R.string.sp_ori_row_leftover, entry.label) + UiStrings.text(R.string.ui_129) to
                                            listOf(pkg)
                                    },
                            )
                    }
                },
            ) {
                io.github.ezn24.droidcar.phone.ui
                    .ToggleSwitch(on, null, enabled)
            }
        }
    }
    confirm?.let { (message, keys) ->
        PhoneDialog(
            onDismiss = { confirm = null },
            title = stringResource(R.string.ui_119),
            message = message.trim(),
            actions = {
                DialogButton(stringResource(R.string.ui_081), { confirm = null })
                DialogButton(stringResource(R.string.ui_123), {
                    confirm = null
                    Bg.run("orientation-clear") {
                        val cleared = keys.count { AppOrientationCompat.clearSystemOnly(it) }
                        systemOn = systemOn?.minus(keys.toSet())
                        model.snack(UiStrings.format(R.string.overrides_cleared, cleared, keys.size))
                    }
                }, danger = true)
            },
        )
    }
}

@Composable
private fun Banner(
    text: String,
    container: androidx.compose.ui.graphics.Color,
    content: androidx.compose.ui.graphics.Color,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier =
            Modifier.fillMaxWidth().padding(bottom = Defaults.SpaceMedium).then(
                if (onClick !=
                    null
                ) {
                    Modifier.pressClickable(RoundedCornerShape(Defaults.CornerLarge), onClick = onClick)
                } else {
                    Modifier
                },
            ),
        shape = RoundedCornerShape(Defaults.CornerLarge),
        color = container,
    ) {
        Row(Modifier.padding(Defaults.SpaceLarge), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_info_circle), contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Defaults.SpaceMedium))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = content, modifier = Modifier.weight(1f))
            if (onClick !=
                null
            ) {
                Icon(
                    painterResource(R.drawable.ic_chev_right),
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// ---- Dock ----

private fun dockPage(model: PhoneUiModel): LazyListScope.() -> Unit =
    {
        item { PageNote(UiStrings.text(R.string.ui_098)) }
        item { DockSettings(model) }
        item { DockFloatingSetting() }
        item { DockStatusSettings() }
    }

/** Floating dock panel (DockPrefs.floating, DockPanel). */
@Composable
private fun DockFloatingSetting() {
    val context = LocalContext.current
    var floating by remember { mutableStateOf(DockPrefs.floating(context)) }
    Spacer(Modifier.height(Defaults.SpaceLarge))
    SettingsGroup(
        listOf { s ->
            SettingsSwitchItem(stringResource(R.string.dock_floating), floating, {
                floating = it
                DockPrefs.setFloating(context, it)
            }, shape = s, icon = R.drawable.ic_menu_dock, subtitle = stringResource(R.string.dock_floating_note))
        },
    )
}

/** Clock and status icons on the car's dock (DockPrefs, user request 2026-12-10). */
@Composable
private fun DockStatusSettings() {
    val context = LocalContext.current
    var clockSize by remember { mutableFloatStateOf(DockPrefs.clockSize(context).toFloat()) }
    var iconSize by remember { mutableFloatStateOf(DockPrefs.iconSize(context).toFloat()) }
    var showClock by remember { mutableStateOf(DockPrefs.showClock(context)) }
    var showSignal by remember { mutableStateOf(DockPrefs.showSignal(context)) }
    var showBattery by remember { mutableStateOf(DockPrefs.showBattery(context)) }
    var showWifi by remember { mutableStateOf(DockPrefs.showWifi(context)) }
    val steps = (DockPrefs.SIZE_MAX - DockPrefs.SIZE_MIN) / DockPrefs.SIZE_STEP - 1
    Spacer(Modifier.height(Defaults.SpaceLarge))
    SectionTitle(stringResource(R.string.dock_status_title))
    SettingsGroup(
        listOf(
            { s ->
                SettingsSwitchItem(stringResource(R.string.dock_show_clock), showClock, {
                    showClock = it
                    DockPrefs.setShowClock(context, it)
                }, shape = s, icon = R.drawable.ic_clock)
            },
            { s ->
                SettingsSliderItem(
                    title = stringResource(R.string.dock_clock_size),
                    value = clockSize,
                    range = DockPrefs.SIZE_MIN.toFloat()..DockPrefs.SIZE_MAX.toFloat(),
                    steps = steps,
                    valueText = "${snapTo(clockSize, DockPrefs.SIZE_MIN, DockPrefs.SIZE_STEP)}%",
                    onChange = { clockSize = it },
                    onFinished = { DockPrefs.setClockSize(context, snapTo(clockSize, DockPrefs.SIZE_MIN, DockPrefs.SIZE_STEP)) },
                    shape = s,
                )
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.dock_show_signal), showSignal, {
                    showSignal = it
                    DockPrefs.setShowSignal(context, it)
                }, shape = s, icon = R.drawable.ic_signal)
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.dock_show_wifi), showWifi, {
                    showWifi = it
                    DockPrefs.setShowWifi(context, it)
                }, shape = s, icon = R.drawable.ic_wifi)
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.dock_show_battery), showBattery, {
                    showBattery = it
                    DockPrefs.setShowBattery(context, it)
                }, shape = s, icon = R.drawable.ic_battery)
            },
            { s ->
                SettingsSliderItem(
                    title = stringResource(R.string.dock_icon_size),
                    value = iconSize,
                    range = DockPrefs.SIZE_MIN.toFloat()..DockPrefs.SIZE_MAX.toFloat(),
                    steps = steps,
                    valueText = "${snapTo(iconSize, DockPrefs.SIZE_MIN, DockPrefs.SIZE_STEP)}%",
                    onChange = { iconSize = it },
                    onFinished = { DockPrefs.setIconSize(context, snapTo(iconSize, DockPrefs.SIZE_MIN, DockPrefs.SIZE_STEP)) },
                    shape = s,
                )
            },
        ),
    )
    // Where the clock and the status icons sit, each on its own, for a side and a bottom dock separately
    DockPlaceGroup(
        title = stringResource(R.string.dock_side_title),
        startLabel = stringResource(R.string.dock_status_top),
        endLabel = stringResource(R.string.dock_status_bottom),
        clock = DockPrefs.DockItem.SIDE_CLOCK,
        status = DockPrefs.DockItem.SIDE_STATUS,
    )
    DockPlaceGroup(
        title = stringResource(R.string.dock_bar_title),
        startLabel = stringResource(R.string.dock_status_left),
        endLabel = stringResource(R.string.dock_status_right),
        clock = DockPrefs.DockItem.BAR_CLOCK,
        status = DockPrefs.DockItem.BAR_STATUS,
    )
}

@Composable
private fun DockPlaceGroup(
    title: String,
    startLabel: String,
    endLabel: String,
    clock: DockPrefs.DockItem,
    status: DockPrefs.DockItem,
) {
    val context = LocalContext.current
    var clockStart by remember { mutableStateOf(DockPrefs.atStart(context, clock)) }
    var statusStart by remember { mutableStateOf(DockPrefs.atStart(context, status)) }
    Spacer(Modifier.height(Defaults.SpaceLarge))
    SectionTitle(title)
    SettingsGroup(
        listOf(
            { s ->
                SettingsSegmentItem(
                    title = stringResource(R.string.dock_clock_place),
                    options = listOf(startLabel, endLabel),
                    selected = if (clockStart) 0 else 1,
                    onSelect = { i ->
                        clockStart = i == 0
                        DockPrefs.setAtStart(context, clock, clockStart)
                    },
                    shape = s,
                )
            },
            { s ->
                SettingsSegmentItem(
                    title = stringResource(R.string.dock_icons_place),
                    options = listOf(startLabel, endLabel),
                    selected = if (statusStart) 0 else 1,
                    onSelect = { i ->
                        statusStart = i == 0
                        DockPrefs.setAtStart(context, status, statusStart)
                    },
                    shape = s,
                )
            },
        ),
    )
}

@Composable
private fun DockSettings(model: PhoneUiModel) {
    val context = LocalContext.current
    var width by remember { mutableFloatStateOf(DockPrefs.widthPercent(context).toFloat()) }
    var scrim by remember { mutableFloatStateOf(DockPrefs.scrimOpacity(context).toFloat()) }
    var right by remember { mutableStateOf(DockPrefs.rightHandDrive(context)) }
    // Follows the floating switch further down the page (DockFloatingSetting writes DockPrefs)
    var floating by remember { mutableStateOf(DockPrefs.floating(context)) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val listener: () -> Unit = { floating = DockPrefs.floating(context) }
        DockPrefs.addListener(listener)
        onDispose { DockPrefs.removeListener(listener) }
    }
    CarPreview(
        Modifier.padding(bottom = Defaults.SpaceMedium),
        dockWidthPercent = snapTo(width, DockPrefs.WIDTH_MIN, DockPrefs.WIDTH_STEP),
        dockScrim = scrim.toInt(),
        dockBlur = DockPrefs.blur(context),
        dockFloating = floating,
        rightHandDrive = right,
        swapped = previewSwapped(context),
        showWallpaper = true,
    )
    SettingsGroup(
        listOf(
            { s ->
                SettingsSegmentItem(
                    stringResource(R.string.dock_right),
                    listOf(stringResource(R.string.dock_status_left), stringResource(R.string.dock_status_right)),
                    if (right) 1 else 0,
                    { index ->
                        right = index == 1
                        DockPrefs.setRightHandDrive(context, right)
                    },
                    s,
                    icon = R.drawable.ic_menu_dock,
                    subtitle = stringResource(R.string.dock_right_note),
                )
            },
            { s ->
                SettingsSliderItem(
                    title = stringResource(R.string.ui_101),
                    subtitle = stringResource(R.string.ui_102),
                    icon = R.drawable.ic_menu_dock,
                    value = width,
                    range = DockPrefs.WIDTH_MIN.toFloat()..DockPrefs.WIDTH_MAX.toFloat(),
                    steps = (DockPrefs.WIDTH_MAX - DockPrefs.WIDTH_MIN) / DockPrefs.WIDTH_STEP - 1,
                    valueText = "${snapTo(width, DockPrefs.WIDTH_MIN, DockPrefs.WIDTH_STEP)}%",
                    onChange = { width = it },
                    onFinished = {
                        val percent = snapTo(width, DockPrefs.WIDTH_MIN, DockPrefs.WIDTH_STEP)
                        DockPrefs.setWidthPercent(context, percent)
                        model.snack(UiStrings.format(R.string.dock_scale_saved, percent))
                    },
                    shape = s,
                )
            },
            { s ->
                SettingsSliderItem(
                    title = stringResource(R.string.ui_099),
                    icon = R.drawable.ic_brightness,
                    value = scrim,
                    range = 0f..100f,
                    steps = 0,
                    valueText = "${scrim.toInt()}%",
                    onChange = {
                        scrim = it
                        DockPrefs.setScrimOpacity(context, it.toInt())
                    },
                    shape = s,
                )
            },
        ),
    )
}

private fun previewSwapped(context: android.content.Context): Boolean =
    context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("dashboardPanesSwapped", false)

// ---- Wallpaper ----

private fun wallpaperPage(model: PhoneUiModel): LazyListScope.() -> Unit =
    {
        item { PageNote(UiStrings.text(R.string.ui_037)) }
        item {
            SurfaceCard(shape = RoundedCornerShape(Defaults.CornerLargeIncreased)) {
                Column(Modifier.padding(bottom = Defaults.SpaceLarge)) {
                    WallpaperStrip(stringResource(R.string.wp_dark_title), model.wallpaperDark) { model.onWallpaper(true, it) }
                    WallpaperStrip(stringResource(R.string.wp_light_title), model.wallpaperLight) { model.onWallpaper(false, it) }
                }
            }
        }
        gap()
        item { GlassSlider(model.wallpaperDark.firstOrNull { it.selected }?.key to model.wallpaperLight.firstOrNull { it.selected }?.key) }
    }

@Composable
private fun GlassSlider(wallpaperKey: Any?) {
    val context = LocalContext.current
    var blur by remember { mutableFloatStateOf(DockPrefs.blur(context).toFloat()) }
    CarPreview(
        Modifier.padding(bottom = Defaults.SpaceMedium),
        dockWidthPercent = DockPrefs.widthPercent(context),
        dockScrim = DockPrefs.scrimOpacity(context),
        dockBlur = blur.toInt(),
        dockFloating = DockPrefs.floating(context),
        swapped = previewSwapped(context),
        showWallpaper = true,
        wallpaperKey = wallpaperKey,
    )
    SettingsSliderItem(
        title = stringResource(R.string.wp_glass_title),
        subtitle = stringResource(R.string.wp_glass_desc),
        icon = R.drawable.ic_layers,
        value = blur,
        range = 0f..100f,
        steps = 0,
        valueText = "${blur.toInt()}%",
        onChange = {
            blur = it
            DockPrefs.setBlur(context, it.toInt())
        },
        shape = RoundedCornerShape(Defaults.CornerLargeIncreased),
    )
}

// ---- Default map ----

private fun mapPage(model: PhoneUiModel): LazyListScope.() -> Unit =
    {
        item { PageNote(UiStrings.text(R.string.ui_103)) }
        item { MapChoices() }
        item { MapSizes() }
        item { AlertDuration() }
    }

/** How long car UI alerts (Waze's hazards ahead) stay on the map (CarUiMaps.alertSeconds). */
@Composable
private fun AlertDuration() {
    val context = LocalContext.current.applicationContext
    val choices = io.github.ezn24.droidcar.carapp.CarUiMaps.ALERT_SECONDS
    var selected by remember {
        mutableStateOf(
            choices
                .indexOf(
                    io.github.ezn24.droidcar.carapp.CarUiMaps
                        .alertSeconds(context),
                ).coerceAtLeast(0),
        )
    }
    var dialog by remember { mutableStateOf(false) }
    val names =
        choices.map {
            when (it) {
                0 -> stringResource(R.string.alert_duration_app)
                -1 -> stringResource(R.string.alert_duration_never)
                else -> stringResource(R.string.alert_duration_seconds, it)
            }
        }
    Spacer(Modifier.height(Defaults.SpaceLarge))
    SettingsGroup(
        listOf { s ->
            SettingsValueItem(stringResource(R.string.alert_duration), names[selected], { dialog = true }, s, icon = R.drawable.ic_bell)
        },
    )
    PageNote(stringResource(R.string.alert_duration_note))
    if (dialog) {
        ChoiceDialog(stringResource(R.string.alert_duration), names, selected, { dialog = false }) { i ->
            selected = i
            io.github.ezn24.droidcar.carapp.CarUiMaps
                .setAlertSeconds(context, choices[i])
            dialog = false
        }
    }
}

/** Size of each map app on the car in use (per car, see KnownCars.carUiScale). */
@Composable
private fun MapSizes() {
    val context = LocalContext.current.applicationContext
    val car =
        remember {
            io.github.ezn24.droidcar.cars.KnownCars
                .selectedCar(context)
        }
    SectionTitle(
        car?.let { stringResource(R.string.map_size_title_car, it.name) } ?: stringResource(R.string.map_size_title),
    )
    if (car == null) {
        PageNote(stringResource(R.string.map_size_no_car))
        return
    }
    PageNote(stringResource(R.string.car_ui_scale_note))
    MapScaleList(car.key)
}

@Composable
private fun MapChoices() {
    val context = LocalContext.current
    val apps = rememberApps() ?: return Loading()
    var current by remember { mutableStateOf(DefaultMapPrefs.resolve(context)?.packageName) }
    var picking by remember { mutableStateOf(false) }
    val suggested =
        remember(apps, current) {
            apps
                .filter {
                    it.component.packageName in VirtualLauncher.MAP_PACKAGES_PRIORITY || it.component.packageName == current
                }.distinctBy { it.component.packageName }
        }

    fun select(pkg: String) {
        DefaultMapPrefs.set(context, pkg)
        current = DefaultMapPrefs.resolve(context)?.packageName
        val app = context.applicationContext
        Bg.run("default-map-changed") {
            if (VirtualLauncher.mapFullscreen) {
                DefaultMapPrefs.resolve(app)?.let { VirtualLauncher.launchApp(it) }
            } else if (VirtualLauncher.dashboardMode) {
                DefaultMapPrefs.resolve(app)?.let { VirtualLauncher.switchMap(it) }
            }
        }
    }
    val count = suggested.size + 1
    Column {
        suggested.forEachIndexed { i, entry ->
            AppRow(entry, i, count, onClick = { select(entry.component.packageName) }) { RadioMark(entry.component.packageName == current) }
        }
        SettingsItem(
            title = stringResource(R.string.choose_other_map),
            onClick = { picking = true },
            icon = R.drawable.ic_menu_grid,
            shape = ConnectedShapes.Card.inColumn(count - 1, count),
        )
    }
    if (picking) {
        AppPickerDialog(
            title = stringResource(R.string.choose_other_map),
            apps = apps.distinctBy { it.component.packageName },
            isSelected = { it.component.packageName == current },
            onPick = { select(it.component.packageName) },
            onDismiss = { picking = false },
            searchPlaceholder = stringResource(R.string.search_desktop_apps),
            emptyText = stringResource(R.string.no_matching_apps),
            matches = { q, e -> matchesAppSearch(q, e.label, e.component.packageName) },
        )
    }
}

// ---- Default music app ----

private fun musicPage(): LazyListScope.() -> Unit =
    {
        item { PageNote(stringResource(R.string.default_music_note)) }
        item { MusicChoices() }
    }

@Composable
private fun MusicChoices() {
    val context = LocalContext.current.applicationContext
    val apps = rememberApps() ?: return Loading()
    var players by remember { mutableStateOf<List<VirtualLauncher.AppEntry>?>(null) }
    LaunchedEffect(apps) { players = withContext(Dispatchers.IO) { DefaultMusicPrefs.players(context, apps) } }
    val known = players ?: return Loading()
    var chosen by remember { mutableStateOf(DefaultMusicPrefs.chosen(context)) }
    var picking by remember { mutableStateOf(false) }
    // A chosen app that was uninstalled works (and reads) as "last used"
    val current = chosen?.takeIf { pkg -> apps.any { it.component.packageName == pkg } }
    val shown = (known + apps.filter { it.component.packageName == current }).distinctBy { it.component.packageName }

    fun select(pkg: String?) {
        DefaultMusicPrefs.choose(context, pkg)
        chosen = pkg
    }
    val count = shown.size + 2
    Column {
        SettingsItem(
            title = stringResource(R.string.default_music_last),
            onClick = { select(null) },
            icon = R.drawable.ic_music,
            shape = ConnectedShapes.Card.inColumn(0, count),
            trailing = { RadioMark(current == null) },
        )
        shown.forEachIndexed { i, entry ->
            AppRow(entry, i + 1, count, onClick = { select(entry.component.packageName) }) {
                RadioMark(entry.component.packageName == current)
            }
        }
        SettingsItem(
            title = stringResource(R.string.choose_other_map),
            onClick = { picking = true },
            icon = R.drawable.ic_menu_grid,
            shape = ConnectedShapes.Card.inColumn(count - 1, count),
        )
    }
    if (picking) {
        AppPickerDialog(
            title = stringResource(R.string.choose_other_map),
            apps = apps.distinctBy { it.component.packageName },
            isSelected = { it.component.packageName == current },
            onPick = { select(it.component.packageName) },
            onDismiss = { picking = false },
            searchPlaceholder = stringResource(R.string.search_desktop_apps),
            emptyText = stringResource(R.string.no_matching_apps),
            matches = { q, e -> matchesAppSearch(q, e.label, e.component.packageName) },
        )
    }
}

// ---- Display ----

private fun displayPage(model: PhoneUiModel): LazyListScope.() -> Unit =
    {
        item { DisplaySettings(model) }
    }

/** Size of the ordinary apps on the car selected last (user request 2026-12-10, issue #3). */
@Composable
private fun AppSize() {
    val context = LocalContext.current.applicationContext
    val car =
        io.github.ezn24.droidcar.cars.KnownCars
            .selectedCar(context) ?: return
    var value by remember(car.key) {
        mutableStateOf(
            io.github.ezn24.droidcar.cars.KnownCars
                .appScale(context, car.key),
        )
    }

    fun save(scale: Float?) =
        io.github.ezn24.droidcar.cars.KnownCars
            .setAppScale(context, car.key, scale)
    SectionTitle(stringResource(R.string.app_size_title_car, car.name))
    PageNote(stringResource(R.string.app_size_note))
    Column {
        io.github.ezn24.droidcar.phone.ui.SettingsSliderItem(
            title = stringResource(R.string.app_size),
            value = value ?: 1f,
            range = 0.8f..1.5f,
            steps = 13,
            valueText = value?.let { "${(it * 100).toInt()}%" } ?: stringResource(R.string.car_ui_scale_auto),
            onChange = { value = Math.round(it * 20f) / 20f },
            onFinished = { save(value?.takeIf { it != 1f }) },
        )
        if (value != null) {
            io.github.ezn24.droidcar.phone.ui.DialogButton(stringResource(R.string.car_ui_scale_reset), {
                value = null
                save(null)
            })
        }
    }
}

/** Phone-only subpages of the Car tab (the car's own menus keep their [SettingsMenus] ids). */
internal const val PICTURE_ROUTE = 101
internal const val DASHBOARD_ROUTE = 102
internal const val APP_LAYOUT_ROUTE = 104

private val LANGUAGE_TAGS = listOf("", "zh-Hant", "zh-Hans", "en")

/** The Display page of the car's own menu still lists everything; the phone splits it over the pages below. */
@Composable
private fun DisplaySettings(model: PhoneUiModel) {
    Column {
        PictureSettings(model)
        DashboardSettings(model)
        SettingsGroup(
            listOf(
                { sh -> AssistiveDotSizeRow(sh) },
                { sh -> NotificationAppsRow(model, sh) },
                { sh -> AssistOverlayRow(sh) },
            ),
        )
        AppLayoutSettings()
        SectionTitle(stringResource(R.string.car_sec_connection))
        ConnectionSettings(model)
        SectionTitle(stringResource(R.string.car_sec_phone))
        PhoneOwnSettings(model)
    }
}

/** Resolution, frame rate, picture quality, touch and the edges the car covers. */
@Composable
internal fun PictureSettings(model: PhoneUiModel) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(DisplayPrefs.scalePercent(context).toFloat()) }
    var fps by remember { mutableIntStateOf(DisplayPrefs.fps(context)) }
    var clarity by remember { mutableStateOf(DisplayPrefs.clarityFirst(context)) }
    var hevc by remember { mutableStateOf(DisplayPrefs.hevc(context)) }
    var throttle by remember { mutableFloatStateOf(DisplayPrefs.moveThrottleMs(context).toFloat()) }
    val live = VirtualLauncher.streamFps != null
    Column {
        SettingsGroup(
            listOf(
                { s ->
                    SettingsSliderItem(
                        title = stringResource(R.string.ui_092),
                        subtitle =
                            if (live) {
                                UiStrings.text(R.string.ui_137) +
                                    UiStrings.format(R.string.resolution_active, SessionController.activeScalePercent)
                            } else {
                                stringResource(R.string.ui_093)
                            },
                        icon = R.drawable.ic_menu_zoom,
                        value = scale,
                        range = DisplayPrefs.SCALE_MIN.toFloat()..DisplayPrefs.SCALE_MAX.toFloat(),
                        steps = (DisplayPrefs.SCALE_MAX - DisplayPrefs.SCALE_MIN) / DisplayPrefs.SCALE_STEP - 1,
                        valueText = "${snapTo(scale, DisplayPrefs.SCALE_MIN, DisplayPrefs.SCALE_STEP)}%",
                        onChange = { scale = it },
                        onFinished = {
                            val percent = snapTo(scale, DisplayPrefs.SCALE_MIN, DisplayPrefs.SCALE_STEP)
                            DisplayPrefs.setScalePercent(context, percent)
                            model.snack(UiStrings.format(R.string.resolution_saved, percent))
                        },
                        shape = s,
                    )
                },
                { s ->
                    SettingsSegmentItem(stringResource(R.string.ui_094), listOf("30 fps", "60 fps"), if (fps < 60) 0 else 1, { i ->
                        val value = if (i == 0) 30 else 60
                        fps = value
                        DisplayPrefs.setFps(context, value)
                        VirtualLauncher.setStreamFps(value)
                        model.snack(UiStrings.format(R.string.frame_rate_saved, value))
                    }, s, icon = R.drawable.ic_speed, subtitle = stringResource(R.string.ui_095))
                },
                { s ->
                    SettingsSwitchItem(stringResource(R.string.clarity_first), clarity, {
                        clarity = it
                        DisplayPrefs.setClarityFirst(context, it)
                    }, shape = s, icon = R.drawable.ic_sparkle, subtitle = stringResource(R.string.clarity_first_note))
                },
                { s ->
                    SettingsSwitchItem(stringResource(R.string.hevc_video), hevc, {
                        hevc = it
                        DisplayPrefs.setHevc(context, it)
                    }, shape = s, icon = R.drawable.ic_menu_display, subtitle = stringResource(R.string.hevc_video_note))
                },
                { s ->
                    SettingsSliderItem(
                        title = stringResource(R.string.ui_096),
                        subtitle = stringResource(R.string.ui_097),
                        icon = R.drawable.ic_touch,
                        value = throttle,
                        range = 0f..DisplayPrefs.MOVE_THROTTLE_MAX.toFloat(),
                        steps = DisplayPrefs.MOVE_THROTTLE_MAX / 8 - 1,
                        valueText = snapTo(throttle, 0, 8).let { if (it <= 0) UiStrings.text(R.string.touch_off) else "${it}ms" },
                        onChange = {
                            throttle = it
                            val ms = snapTo(it, 0, 8)
                            DisplayPrefs.setMoveThrottleMs(context, ms)
                            TouchRouter.moveThrottleMs = ms.toLong()
                        },
                        shape = s,
                    )
                },
            ),
        )
        CoveredEdges()
    }
}

/** Dashboard layout, the map / music order and the turn info for the instrument cluster. */
@Composable
internal fun DashboardSettings(model: PhoneUiModel) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    val layoutKeys =
        listOf(io.github.ezn24.droidcar.render.DashLayout.PREF_SIDE, io.github.ezn24.droidcar.render.DashLayout.PREF_DOCK_BOTTOM)
    var ratioDialog by remember { mutableStateOf(false) }
    var share by remember { mutableIntStateOf(DisplayPrefs.mapShare(context)) }
    val shares = DisplayPrefs.shareLabels(stringResource(R.string.car_ui_scale_auto))
    val layoutNames = listOf(stringResource(R.string.dash_layout_side), stringResource(R.string.dash_layout_dock_bottom))
    var layout by remember { mutableIntStateOf(layoutKeys.indexOf(DisplayPrefs.dashboardLayout(context)).coerceAtLeast(0)) }
    var swapped by remember { mutableStateOf(previewSwapped(context)) }
    Column {
        CarPreview(
            Modifier.padding(bottom = Defaults.SpaceMedium),
            dockWidthPercent = DockPrefs.widthPercent(context),
            dockScrim = DockPrefs.scrimOpacity(context),
            dockBlur = DockPrefs.blur(context),
            dockFloating = DockPrefs.floating(context),
            showWallpaper = true,
            layoutPref = layoutKeys[layout],
            mapShare = share,
            swapped = swapped,
            dotPercent = AssistiveDot.sizePercent(context).takeIf { AssistiveDot.enabled(context) },
        )
        SettingsGroup(
            listOf(
                { s ->
                    SettingsValueItem(stringResource(R.string.dash_layout), layoutNames[layout], {
                        dialog = true
                    }, s, icon = R.drawable.ic_dock_dashboard, subtitle = stringResource(R.string.dash_layout_note))
                },
                { s ->
                    SettingsValueItem(stringResource(R.string.dashboard_ratio), shares[DisplayPrefs.mapShares.indexOf(share)], {
                        ratioDialog = true
                    }, s, icon = R.drawable.ic_dock_dashboard, subtitle = stringResource(R.string.dashboard_ratio_note))
                },
                { s ->
                    SettingsSwitchItem(stringResource(R.string.swap_dashboard_panes), swapped, {
                        swapped = it
                        VirtualLauncher.setDashboardPanesSwapped(context, it)
                    }, shape = s, icon = R.drawable.ic_swap, subtitle = stringResource(R.string.dashboard_layout_note))
                },
            ),
        )
    }
    if (ratioDialog) {
        ChoiceDialog(
            stringResource(R.string.dashboard_ratio),
            shares,
            DisplayPrefs.mapShares.indexOf(share),
            { ratioDialog = false },
        ) { i ->
            share = DisplayPrefs.mapShares[i]
            DisplayPrefs.setMapShare(context, share)
        }
    }
    if (dialog) {
        ChoiceDialog(stringResource(R.string.dash_layout), layoutNames, layout, { dialog = false }) { i ->
            layout = i
            DisplayPrefs.setDashboardLayout(context, layoutKeys[i])
        }
    }
}

/** Size of the assistive dot (its switch is in the quick settings). */
@Composable
internal fun AssistiveDotSizeRow(shape: androidx.compose.ui.graphics.Shape) {
    val context = LocalContext.current
    var dotSize by remember { mutableFloatStateOf(AssistiveDot.sizePercent(context).toFloat()) }
    SettingsSliderItem(
        title = stringResource(R.string.assistive_dot_size),
        icon = R.drawable.ic_dot,
        value = dotSize,
        range = AssistiveDot.SIZE_MIN.toFloat()..AssistiveDot.SIZE_MAX.toFloat(),
        steps = 0,
        valueText = "${dotSize.toInt()}%",
        onChange = {
            dotSize = it
            AssistiveDot.setSizePercent(context, it.toInt())
        },
        shape = shape,
    )
}

/** Which apps may show a banner on the car (the banners' switch is in the quick settings). */
@Composable
private fun MusicControlRow(shape: androidx.compose.ui.graphics.Shape) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    var calls by remember { mutableIntStateOf(MusicInterruption.preference(context, true)) }
    var voice by remember { mutableIntStateOf(MusicInterruption.preference(context, false)) }
    val choices = listOf(stringResource(R.string.music_system), stringResource(R.string.music_duck), stringResource(R.string.music_pause))
    val title = stringResource(R.string.music_control)
    val summary = if (calls == voice) choices[calls] else stringResource(R.string.music_custom)
    SettingsValueItem(title, summary, { dialog = true }, shape, icon = R.drawable.ic_music)
    if (dialog) {
        PhoneDialog(
            onDismiss = { dialog = false },
            title = title,
            actions = { DialogButton(stringResource(R.string.notif_apps_done), { dialog = false }, filled = true) },
        ) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionTitle(stringResource(R.string.music_call))
                SegmentedChoice(choices, calls, { index ->
                    calls = index
                    MusicInterruption.setPreference(context, true, index)
                })
                Spacer(Modifier.height(Defaults.SpaceLarge))
                SectionTitle(stringResource(R.string.music_voice))
                SegmentedChoice(choices, voice, { index ->
                    voice = index
                    MusicInterruption.setPreference(context, false, index)
                })
            }
        }
    }
}

@Composable
internal fun NotificationAppsRow(
    model: PhoneUiModel,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(DisplayPrefs.hideNotificationText(context)) }
    // On / off stays the Connect tab's quick switch (AGENTS.md section 15: those switches appear nowhere else);
    // this row only shows it and sets which apps and how much of each banner.
    val mode = if (hidden) 1 else 0
    val choices = listOf(stringResource(R.string.banner_full), stringResource(R.string.banner_app))
    var notifApps by remember { mutableStateOf(DisplayPrefs.notificationApps(context)) }
    SettingsValueItem(
        stringResource(R.string.notif_apps),
        if (model.carNotifications.isChecked) choices[mode] else stringResource(R.string.banner_off),
        { dialog = true },
        shape,
        icon = R.drawable.ic_bell,
    )
    if (dialog) {
        NotificationAppsDialog(notifApps, choices, mode, onDismiss = { dialog = false }) { chosen, privacy ->
            hidden = privacy == 1
            DisplayPrefs.setHideNotificationText(context, hidden)
            DisplayPrefs.setNotificationApps(context, chosen)
            notifApps = chosen
            dialog = false
        }
    }
}

@Composable
internal fun AssistOverlayRow(shape: androidx.compose.ui.graphics.Shape) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(DisplayPrefs.assistMode(context)) }
    SettingsSegmentItem(
        stringResource(R.string.show_assist_overlay),
        listOf(stringResource(R.string.banner_off), stringResource(R.string.assist_glow), stringResource(R.string.assist_native)),
        mode.ordinal,
        {
            mode = AssistantMode.entries[it]
            DisplayPrefs.setAssistMode(context, mode)
        },
        shape,
        icon = R.drawable.ic_sparkle,
        subtitle = stringResource(R.string.assist_overlay_note),
    )
}

/** App size per car and the tablet layout of chat apps. */
@Composable
internal fun AppLayoutSettings() {
    val context = LocalContext.current
    var chat by remember { mutableStateOf(ChatMode.enabled(context)) }
    Column {
        AppSize()
        Spacer(Modifier.height(Defaults.SpaceMedium))
        SettingsGroup(
            listOf(
                { s ->
                    SettingsSwitchItem(stringResource(R.string.chat_mode), chat, {
                        chat = it
                        ChatMode.setEnabled(context, it)
                    }, shape = s, icon = R.drawable.ic_chat, subtitle = stringResource(R.string.chat_mode_note))
                },
            ),
        )
    }
}

/** How a connection starts and what it does to the phone's own music. */
@Composable
internal fun ConnectionSettings(model: PhoneUiModel) {
    val context = LocalContext.current
    var autoConnect by remember { mutableStateOf(AutoConnectPrefs.enabled(context)) }
    var mute by remember { mutableStateOf(DisplayPrefs.mutePhoneAudio(context)) }
    var split by remember { mutableStateOf(DisplayPrefs.splitPhoneAudio(context)) }
    var notify by remember { mutableStateOf(DisplayPrefs.carNotificationSounds(context)) }
    SettingsGroup(
        listOf(
            { s ->
                SettingsSwitchItem(stringResource(R.string.ui_088), autoConnect, {
                    autoConnect = it
                    AutoConnectPrefs.setEnabled(context, it)
                    model.snack(UiStrings.text(if (it) R.string.ui_133 else R.string.ui_134))
                }, shape = s, icon = R.drawable.ic_bluetooth, subtitle = stringResource(R.string.ui_089))
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.mute_phone_audio), mute, {
                    mute = it
                    DisplayPrefs.setMutePhoneAudio(context, it)
                }, shape = s, icon = R.drawable.ic_volume_off_small, subtitle = stringResource(R.string.mute_phone_audio_note))
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.split_phone_audio), split, {
                    split = it
                    DisplayPrefs.setSplitPhoneAudio(context, it)
                }, shape = s, icon = R.drawable.ic_volume_off_small, subtitle = stringResource(R.string.split_phone_audio_note))
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.car_notification_sounds), notify, {
                    notify = it
                    DisplayPrefs.setCarNotificationSounds(context, it)
                }, shape = s, icon = R.drawable.ic_bell, subtitle = stringResource(R.string.car_notification_sounds_note))
            },
            { s -> MusicControlRow(s) },
        ),
    )
}

/** Settings of the phone itself: language, dark mode, and what its screen does during a connection. */
@Composable
internal fun PhoneOwnSettings(model: PhoneUiModel) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    val languageNames = listOf(stringResource(R.string.follow_system), "繁體中文", "简体中文", "English")
    val language =
        LANGUAGE_TAGS
            .indexOf(
                io.github.ezn24.droidcar.ui.AppLanguage
                    .current(context),
            ).coerceAtLeast(0)
    var screenOff by remember { mutableStateOf(DisplayPrefs.screenOffOnConnect(context)) }
    SettingsGroup(
        listOf(
            { s ->
                SettingsValueItem(
                    stringResource(R.string.language),
                    languageNames[language],
                    { dialog = true },
                    s,
                    icon = R.drawable.ic_language,
                )
            },
            { s ->
                SettingsSwitchItem(
                    title = stringResource(R.string.pure_black_title),
                    subtitle = stringResource(R.string.pure_black_desc),
                    icon = R.drawable.ic_moon,
                    checked = model.pureBlackToggle.isChecked,
                    onToggle = { model.pureBlackToggle.toggle(it) },
                    shape = s,
                )
            },
            { s ->
                SettingsSwitchItem(stringResource(R.string.ui_084), screenOff, {
                    screenOff = it
                    DisplayPrefs.setScreenOffOnConnect(context, it)
                    SessionController.applyScreenOffPreference(it)
                    model.snack(UiStrings.text(if (it) R.string.ui_131 else R.string.ui_132))
                }, shape = s, icon = R.drawable.ic_power, subtitle = stringResource(R.string.ui_087))
            },
        ),
    )
    if (dialog) {
        ChoiceDialog(stringResource(R.string.language), languageNames, language, { dialog = false }) { i ->
            if (i != language) {
                io.github.ezn24.droidcar.ui.AppLanguage
                    .set(context, LANGUAGE_TAGS[i])
            }
        }
    }
}

/** Raw HID reports in the log, for button calibration (moved to Diagnostics 2026-12-10). */
@Composable
internal fun HidRawLogRow(
    model: PhoneUiModel,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val context = LocalContext.current
    var hidRaw by remember { mutableStateOf(DisplayPrefs.hidRawLog(context)) }
    SettingsSwitchItem(stringResource(R.string.ui_090), hidRaw, {
        hidRaw = it
        DisplayPrefs.setHidRawLog(context, it)
        model.snack(UiStrings.text(if (it) R.string.ui_135 else R.string.ui_136))
    }, shape = shape, icon = R.drawable.ic_terminal, subtitle = stringResource(R.string.ui_091))
}

@Composable
private fun NotificationAppsDialog(
    initial: Set<String>,
    choices: List<String>,
    mode: Int,
    onDismiss: () -> Unit,
    onSave: (Set<String>, Int) -> Unit,
) {
    var privacy by remember { mutableIntStateOf(mode) }
    val apps = rememberApps()
    val chosen = remember { mutableStateMapOf<String, Boolean>().apply { initial.forEach { put(it, true) } } }
    if (apps == null) {
        PhoneDialog(onDismiss, stringResource(R.string.notif_apps)) { Loading() }
        return
    }
    val sorted =
        remember(apps) {
            apps.distinctBy { it.component.packageName }.sortedWith(
                compareBy({
                    if (it.component.packageName in
                        initial
                    ) {
                        0
                    } else {
                        1
                    }
                }, { it.label.lowercase() }),
            )
        }
    AppPickerDialog(
        title = stringResource(R.string.notif_apps),
        header = {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionTitle(stringResource(R.string.banner_privacy))
                SegmentedChoice(choices, privacy, { privacy = it })
                Spacer(Modifier.height(Defaults.SpaceMedium))
            }
        },
        apps = sorted,
        isSelected = { chosen[it.component.packageName] == true },
        onPick = { e ->
            val pkg = e.component.packageName
            chosen[pkg] = chosen[pkg] != true
        },
        onDismiss = onDismiss,
        searchPlaceholder = stringResource(R.string.search_desktop_apps),
        emptyText = stringResource(R.string.no_matching_apps),
        matches = { q, e -> matchesAppSearch(q, e.label, e.component.packageName) },
        multi = true,
        actions = {
            DialogButton(stringResource(R.string.notif_apps_all), { onSave(emptySet(), privacy) })
            DialogButton(
                stringResource(R.string.notif_apps_done),
                { onSave(chosen.filterValues { it }.keys.toSet(), privacy) },
                filled = true,
            )
        },
    )
}

/** Edges of the screen the car draws over (instruments, a status strip): the launcher stays out of them. */
@Composable
private fun CoveredEdges() {
    val context = LocalContext.current
    val sides =
        DisplayPrefs.safetyKeys.zip(
            listOf(
                R.string.covered_top,
                R.string.covered_bottom,
                R.string.covered_left,
                R.string.covered_right,
                R.string.corner_tl,
                R.string.corner_tr,
                R.string.corner_bl,
                R.string.corner_br,
                R.string.covered_left_bottom,
                R.string.covered_right_bottom,
            ),
        )
    var mode by remember { mutableIntStateOf(DisplayPrefs.safety(context).mode.ordinal) }
    val values = remember { sides.map { (side, _) -> mutableFloatStateOf(DisplayPrefs.covered(context, side).toFloat()) } }
    // Saved values; the sliders only preview on the car until Apply (owner's request 2026-12-16)
    var saved by remember { mutableStateOf(DisplayPrefs.manualValues(context)) }
    val current = values.map { it.floatValue.toInt() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            io.github.ezn24.droidcar.launcher.VirtualLauncher
                .previewSafety(context, null)
        }
    }
    SectionTitle(stringResource(R.string.covered_title))
    SettingsGroup(
        listOf { shape ->
            SettingsSegmentItem(
                title = stringResource(R.string.safety_fit),
                options =
                    listOf(
                        stringResource(R.string.car_ui_scale_auto),
                        stringResource(R.string.safety_manual),
                        stringResource(R.string.banner_off),
                    ),
                selected = mode,
                onSelect = {
                    mode = it
                    DisplayPrefs.safetyMode(context, it)
                },
                shape = shape,
            )
        },
    )
    PageNote(stringResource(R.string.covered_note))
    val safety = DisplayPrefs.manualSafety(current).copy(mode = io.github.ezn24.droidcar.launcher.SafetyMode.entries[mode])
    CoveredPreview(safety, Modifier.padding(bottom = Defaults.SpaceMedium))
    if (mode != 1) return
    SettingsGroup(
        DisplayPrefs.safetySliderOrder.map<Int, @Composable (androidx.compose.ui.graphics.Shape) -> Unit> { i ->
            val (side, label) = sides[i]
            { shape ->
                SettingsSliderItem(
                    title = stringResource(label),
                    subtitle = if (i == 4) stringResource(R.string.corner_note) else null,
                    icon = R.drawable.ic_menu_display,
                    value = values[i].floatValue,
                    range = 0f..DisplayPrefs.maxMargin(side).toFloat(),
                    steps = 0,
                    valueText = "${values[i].floatValue.toInt()}%",
                    onChange = {
                        // A side whose bottom end still equals its top is straight: the bottom follows the top
                        DisplayPrefs.linkedBottom(i)?.let { b ->
                            if (values[b].floatValue.toInt() == values[i].floatValue.toInt()) values[b].floatValue = it
                        }
                        values[i].floatValue = it
                        io.github.ezn24.droidcar.launcher.VirtualLauncher.previewSafety(
                            context,
                            DisplayPrefs.manualSafety(values.map { v -> v.floatValue.toInt() }),
                        )
                    },
                    onFinished = {},
                    shape = shape,
                )
            }
        } +
            listOf { shape ->
                SettingsItem(
                    title = stringResource(R.string.safety_apply),
                    subtitle = stringResource(if (current != saved) R.string.safety_apply_pending else R.string.safety_apply_done),
                    onClick = {
                        DisplayPrefs.applySafety(context, current)
                        saved = current
                    },
                    enabled = current != saved,
                    icon = R.drawable.ic_menu_display,
                    shape = shape,
                    trailing = null,
                )
            },
    )
}

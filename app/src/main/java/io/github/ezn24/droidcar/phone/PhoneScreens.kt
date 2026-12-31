package io.github.ezn24.droidcar.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.launcher.settings.SettingsMenus
import io.github.ezn24.droidcar.phone.ui.Animations
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.ExpandableCard
import io.github.ezn24.droidcar.phone.ui.FloatingBarsLayout
import io.github.ezn24.droidcar.phone.ui.FloatingPillBar
import io.github.ezn24.droidcar.phone.ui.FloatingPillItem
import io.github.ezn24.droidcar.phone.ui.InfoRow
import io.github.ezn24.droidcar.phone.ui.LocalBackdropHaze
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.phone.ui.PillButton
import io.github.ezn24.droidcar.phone.ui.PillTone
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SettingsItem
import io.github.ezn24.droidcar.phone.ui.SettingsSwitchItem
import io.github.ezn24.droidcar.phone.ui.StateChip
import io.github.ezn24.droidcar.phone.ui.StatusCircleIcon
import io.github.ezn24.droidcar.phone.ui.SurfaceCard
import io.github.ezn24.droidcar.phone.ui.ThemedIcon
import io.github.ezn24.droidcar.phone.ui.cardFill
import io.github.ezn24.droidcar.phone.ui.pageTitle
import io.github.ezn24.droidcar.phone.ui.pressClickable
import io.github.ezn24.droidcar.update.UpdateCheck
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/** The phone home screen: three pages side by side under a floating pill (Morphe MainPagerScaffold). */
@Composable
fun PhoneApp(model: PhoneUiModel) {
    PhoneTheme(pureBlack = model.pureBlack) {
        BackHandler(enabled = model.route != null) { model.route = null }
        // A subpage opens over the home pages on the shared Z axis (Morphe: deeper screens grow in, back shrinks out)
        val homeState =
            androidx.compose.runtime.saveable
                .rememberSaveableStateHolder()
        AnimatedContent(
            targetState = model.route,
            transitionSpec = {
                val forward = targetState != null
                io.github.ezn24.droidcar.phone.ui
                    .sharedAxisZEnter(forward) togetherWith
                    io.github.ezn24.droidcar.phone.ui
                        .sharedAxisZExit(forward)
            },
            label = "settings_route",
        ) { route ->
            if (route == null) {
                // The home pages leave composition while a subpage is open: keep their lists' scroll positions and the
                // tab, so back returns to the row that was tapped (user report 2026-12-10)
                Box(Modifier.fillMaxSize()) { homeState.SaveableStateProvider("home") { HomePages(model) } }
            } else {
                Box(Modifier.fillMaxSize()) {
                    SettingsSubpage(model, route) { model.route = null }
                    SnackbarHost(model, bottom = 24.dp)
                }
            }
        }
    }
}

@Composable
private fun HomePages(model: PhoneUiModel) {
    run {
        val pager = rememberPagerState(initialPage = model.tab) { 3 }
        val scope = rememberCoroutineScope()
        LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { model.tab = it } }
        // Back on a side page returns to the first one, as leaving any other tab does
        BackHandler(enabled = pager.currentPage != 0) { scope.launch { pager.animateScrollToPage(0) } }
        val haze = remember { HazeState() }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            // Drifts only on the Connect page (the other pages cover it with their own lists anyway)
            AnimatedBackground(active = model.animationsActive && pager.currentPage == 0)
            FloatingBarsLayout(
                modifier = Modifier.fillMaxSize(),
                bottomBar = {
                    androidx.compose.runtime.CompositionLocalProvider(LocalBackdropHaze provides haze) {
                        FloatingPillBar(
                            items =
                                listOf(
                                    Triple(R.drawable.ic_car, R.string.md_nav_connect, 0),
                                    Triple(R.drawable.ic_menu_display, R.string.md_nav_car, 1),
                                    Triple(R.drawable.ic_pulse, R.string.md_nav_diag, 2),
                                ).map { (icon, label, page) ->
                                    FloatingPillItem(icon, stringResource(label), pager.currentPage == page) {
                                        scope.launch { pager.animateScrollToPage(page) }
                                    }
                                },
                        )
                    }
                },
            ) { _, bottomHeight ->
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().hazeSource(haze)) { page ->
                    when (page) {
                        0 -> ConnectPage(model, bottomHeight)
                        1 -> CarPage(model, bottomHeight)
                        else -> DiagPage(model, bottomHeight)
                    }
                }
            }
            SnackbarHost(model)
        }
    }
}

// ---- Shared page scaffolding ----

@Composable
private fun PageList(
    bottomHeight: Dp,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding =
            PaddingValues(
                start = Defaults.SpaceLarge,
                end = Defaults.SpaceLarge,
                top = Defaults.SpaceSmall,
                bottom =
                    bottomHeight + Defaults.SpaceExtraLarge,
            ),
        content = content,
    )
}

@Composable
private fun PageHeader(
    title: String,
    subtitle: String? = null,
    logo: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = Defaults.SpaceLarge, bottom = Defaults.SpaceLarge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (logo) {
            Image(painterResource(R.drawable.ic_logo_mark), contentDescription = null, modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(Defaults.SpaceMedium))
        }
        Column {
            Text(title, style = MaterialTheme.typography.pageTitle, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(
                    io.github.ezn24.droidcar.phone.ui
                        .descriptionText(subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---- Connect ----

@Composable
private fun ConnectPage(
    model: PhoneUiModel,
    bottomHeight: Dp,
) {
    PageList(bottomHeight) {
        item { PageHeader(stringResource(R.string.app_name), logo = true) }
        item { HeroCard(model) }
        item {
            SectionTitle(stringResource(R.string.ui_012)) {
                Text(
                    model.readyCount.text.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        item { ReadinessGroup(model) }
        item { SectionTitle(stringResource(R.string.md_quick_settings)) }
        item {
            SettingsGroup(
                listOf(
                    { s -> ToggleRow(model.alwaysOn, R.drawable.ic_brightness, R.string.ui_029, R.string.ui_030, s) },
                    { s -> ToggleRow(model.autoPlay, R.drawable.ic_play, R.string.md_auto_play, R.string.md_auto_play_desc, s) },
                    { s ->
                        ToggleRow(
                            model.waitReconnect,
                            R.drawable.ic_bluetooth,
                            R.string.md_wait_reconnect,
                            R.string.md_wait_reconnect_desc,
                            s,
                        )
                    },
                    { s -> ToggleRow(model.assistiveDot, R.drawable.ic_dot, R.string.assistive_dot, R.string.assistive_dot_note, s) },
                    { s ->
                        ToggleRow(
                            model.clusterNavigation,
                            R.drawable.ic_menu_map,
                            R.string.ui_nav_cluster_title,
                            R.string.ui_nav_cluster_note,
                            s,
                        )
                    },
                    { s ->
                        ToggleRow(
                            model.carNotifications,
                            R.drawable.ic_bell,
                            R.string.show_car_notifications,
                            R.string.car_notifications_note,
                            s,
                        )
                    },
                ),
            )
        }
    }
}

@Composable
internal fun ToggleRow(
    toggle: UiToggle,
    icon: Int,
    title: Int,
    subtitle: Int,
    shape: Shape,
) {
    SettingsSwitchItem(
        title = stringResource(title),
        subtitle = stringResource(subtitle),
        icon = icon,
        checked = toggle.isChecked,
        onToggle = { toggle.toggle(it) },
        shape = shape,
    )
}

@Composable
private fun HeroCard(model: PhoneUiModel) {
    val phase = model.heroPhase
    val scheme = MaterialTheme.colorScheme
    val connected = phase == HeroPhase.CONNECTED
    val tint by animateFloatAsState(
        if (connected) {
            1f
        } else if (phase == HeroPhase.CONNECTING) {
            0.5f
        } else {
            0f
        },
        tween(420),
        label = "hero_tint",
    )
    Surface(
        modifier = Modifier.fillMaxWidth().animateContentSizeSpring(),
        shape = RoundedCornerShape(Defaults.CornerExtraLarge),
        color = cardFill(),
        border = androidx.compose.foundation.BorderStroke(1.dp, scheme.primary.copy(alpha = 0.15f + 0.3f * tint)),
    ) {
        Box(
            Modifier.background(
                Brush.linearGradient(
                    listOf(
                        scheme.primary.copy(alpha = 0.06f + 0.16f * tint),
                        scheme.tertiary.copy(
                            alpha =
                                0.04f + 0.14f * tint,
                        ),
                    ),
                ),
            ),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HeroPlate(phase, model.animationsActive)
                AnimatedVisibility(connected && model.heroChip.isNotEmpty(), enter = Animations.pillEnter, exit = Animations.pillExit) {
                    Box(Modifier.padding(top = 14.dp)) {
                        StateChip(model.heroChip, container = scheme.primaryContainer, content = scheme.onPrimaryContainer)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AnimatedContent(
                        targetState = model.heroStateText.text.toString(),
                        transitionSpec = {
                            (fadeIn(tween(220, 90)) + slideInVertically(tween(300)) { it / 3 }) togetherWith
                                (fadeOut(tween(90)) + slideOutVertically(tween(300)) { -it / 3 })
                        },
                        label = "hero_title",
                    ) { text ->
                        Text(
                            text,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                    }
                    AnimatedVisibility(model.residualCleanup.visible, enter = Animations.pillEnter, exit = Animations.pillExit) {
                        Box(Modifier.padding(start = 10.dp).pressClickable(CircleShape) { model.residualCleanup.performClick() }) {
                            StateChip(
                                model.residualCleanup.text.toString(),
                                container = scheme.errorContainer,
                                content = scheme.onErrorContainer,
                            )
                        }
                    }
                }
                AnimatedVisibility(model.heroSubline.visible && model.heroSubline.text.isNotEmpty()) {
                    Text(
                        io.github.ezn24.droidcar.phone.ui
                            .clauseLines(model.heroSubline.text.toString()),
                        style = MaterialTheme.typography.bodyMedium.copy(lineBreak = io.github.ezn24.droidcar.phone.ui.CenteredBreak),
                        color = scheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                AnimatedVisibility(model.heroProgress.visible, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                    LinearProgressIndicator(modifier = Modifier.padding(top = 16.dp).width(220.dp).clip(CircleShape))
                }
                AnimatedVisibility(connected, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                        shape = RoundedCornerShape(Defaults.CornerLarge),
                        color = scheme.surfaceContainerHighest.copy(alpha = 0.6f),
                    ) {
                        Column(Modifier.padding(horizontal = Defaults.SpaceLarge, vertical = 4.dp)) {
                            InfoRow(stringResource(R.string.hero_detail_screen), model.heroStats.text.toString())
                            InfoRow(stringResource(R.string.hero_detail_time), model.detailTime)
                            InfoRow(stringResource(R.string.hero_detail_audio), model.detailAudio)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall)) {
                    AnimatedVisibility(
                        connected,
                        modifier = Modifier.weight(1f),
                        enter = Animations.pillEnter,
                        exit = Animations.pillExit,
                    ) {
                        PillButton(
                            stringResource(R.string.hero_dim),
                            model.onDim,
                            tone = PillTone.Outlined,
                            icon = R.drawable.ic_moon,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Crossfade(model.ctaKind, modifier = Modifier.weight(1f), label = "hero_cta") { kind ->
                        PillButton(
                            text = model.ctaLabel.toString(),
                            onClick = model.onCta,
                            enabled = model.ctaEnabled,
                            modifier = Modifier.fillMaxWidth(),
                            tone =
                                when (kind) {
                                    CtaKind.START -> PillTone.Primary
                                    CtaKind.CANCEL -> PillTone.Tonal
                                    CtaKind.DISCONNECT -> PillTone.Destructive
                                },
                            icon =
                                when (kind) {
                                    CtaKind.START -> R.drawable.ic_play
                                    CtaKind.CANCEL -> R.drawable.ic_close
                                    CtaKind.DISCONNECT -> R.drawable.ic_power
                                },
                        )
                    }
                }
                // Protocol for the next connection: only while idle (a running connection keeps the one it started with)
                AnimatedVisibility(phase == HeroPhase.IDLE, enter = Animations.expandFadeEnter, exit = Animations.shrinkFadeExit) {
                    // The same connected segmented control as the settings pages (Morphe connected button group)
                    Column {
                        io.github.ezn24.droidcar.phone.ui.SegmentedChoice(
                            options = PROTOCOL_LABELS,
                            selected = model.connectProtocol,
                            onSelect = model.onConnectProtocol,
                            modifier = Modifier.padding(top = Defaults.SpaceMedium),
                        )
                        // The car takes the phone's own Android Auto first: point to the switch that has to be off
                        AnimatedVisibility(
                            model.connectProtocol == PROTOCOL_LABELS.lastIndex,
                            enter = Animations.expandFadeEnter,
                            exit = Animations.shrinkFadeExit,
                        ) {
                            Row(
                                Modifier
                                    .padding(top = Defaults.SpaceSmall)
                                    .fillMaxWidth()
                                    .pressClickable(RoundedCornerShape(12.dp)) { model.onAndroidAutoHelp() }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_info_circle),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    io.github.ezn24.droidcar.phone.ui
                                        .descriptionText(stringResource(R.string.aa_help_hint)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                                )
                                Icon(
                                    painterResource(R.drawable.ic_chevron_right),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.animateContentSizeSpring(): Modifier = this.animateContentSize(Animations.listSpring())

/** Segment labels in [io.github.ezn24.droidcar.launcher.settings.ConnectProtocol] order (product names, not translated). */
private val PROTOCOL_LABELS = listOf("CarPlay", "CarLife", "CarLink", "Auto")

/** Drifting background circles: x, y (fractions), radius (of width), speed, phase. */
private val BACKGROUND_BLOBS =
    listOf(
        floatArrayOf(0.95f, 0.08f, 0.55f, 0.11f, 0f),
        floatArrayOf(0.02f, 0.45f, 0.62f, 0.08f, 2.1f),
        floatArrayOf(0.90f, 0.86f, 0.45f, 0.13f, 4.2f),
    )

/** Expanding ring around the plate while connecting; read in the draw phase only, so it never recomposes per frame. */
@Composable
private fun PulseRing(color: Color) {
    val pulse = rememberInfiniteTransition(label = "plate_pulse")
    val ring = pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Restart), label = "plate_ring")
    Box(
        Modifier.size(128.dp).drawBehind {
            val t = ring.value
            val stroke = 2.dp.toPx()
            drawCircle(
                color = color.copy(alpha = 0.5f * (1f - t)),
                radius = (96.dp + 32.dp * t).toPx() / 2f - stroke / 2f,
                style =
                    androidx.compose.ui.graphics.drawscope
                        .Stroke(width = stroke),
            )
        },
    )
}

/** The plate: a circle that fills with the accent once connected, pulsing while connecting, with a check badge. */
@Composable
private fun HeroPlate(
    phase: HeroPhase,
    animate: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val connected = phase == HeroPhase.CONNECTED
    val fill by animateColorAsState(
        when (phase) {
            HeroPhase.IDLE -> scheme.surfaceContainerHighest
            HeroPhase.CONNECTING -> scheme.primaryContainer
            HeroPhase.CONNECTED -> scheme.primary
        },
        tween(420),
        label = "plate_fill",
    )
    val glyph by animateColorAsState(
        when (phase) {
            HeroPhase.IDLE -> scheme.onSurfaceVariant
            HeroPhase.CONNECTING -> scheme.onPrimaryContainer
            HeroPhase.CONNECTED -> scheme.onPrimary
        },
        tween(420),
        label = "plate_glyph",
    )
    Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
        // The infinite transition exists only while the ring is shown: created unconditionally it asked for a frame on
        // every vsync (120 Hz) while idle or connected, also under the dim cover
        if (phase == HeroPhase.CONNECTING && animate) PulseRing(scheme.primary)
        AnimatedVisibility(connected, enter = Animations.popEnter, exit = Animations.popExit) {
            Box(Modifier.size(118.dp).border(2.dp, scheme.primary.copy(alpha = 0.35f), CircleShape))
        }
        Box(
            Modifier
                .size(96.dp)
                .background(
                    if (connected) Brush.linearGradient(listOf(scheme.primary, scheme.tertiary)) else SolidColor(fill),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(connected, label = "plate_icon") { on ->
                Icon(
                    painterResource(if (on) R.drawable.ic_car_filled else R.drawable.ic_car),
                    contentDescription = null,
                    tint = glyph,
                    modifier = Modifier.size(52.dp),
                )
            }
        }
        AnimatedVisibility(
            connected,
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
            enter = Animations.popEnter,
            exit = Animations.popExit,
        ) {
            Box(Modifier.background(scheme.surface, CircleShape).padding(3.dp)) {
                StatusCircleIcon(R.drawable.ic_check_solid, container = scheme.primary, content = scheme.onPrimary, size = 26.dp)
            }
        }
    }
}

@Composable
private fun ReadyMark(
    ready: Boolean,
    pending: String,
) {
    val scheme = MaterialTheme.colorScheme
    Crossfade(ready, label = "ready_mark") { ok ->
        if (ok) {
            StatusCircleIcon(R.drawable.ic_check_solid, container = scheme.primary, content = scheme.onPrimary)
        } else {
            StateChip(pending)
        }
    }
}

@Composable
private fun ReadinessGroup(model: PhoneUiModel) {
    val scheme = MaterialTheme.colorScheme
    SettingsGroup(
        listOf(
            { s ->
                SettingsItem(
                    title = model.shellTitle,
                    subtitle = model.shizukuDesc.text.toString(),
                    icon = R.drawable.ic_shizuku_shield,
                    onClick = model.onShizukuRow,
                    shape = s,
                    status = { ReadyMark(model.shizukuReady, model.shizukuBadge.text.toString()) },
                )
            },
            { s ->
                SettingsItem(
                    title = stringResource(R.string.ui_016),
                    subtitle = model.btDesc.text.toString(),
                    icon = R.drawable.ic_bluetooth,
                    onClick = if (model.pickTarget.visible) ({ model.pickTarget.performClick() }) else null,
                    shape = s,
                    status = {
                        if (model.btBadge.visible) ReadyMark(model.btReady, model.btBadge.text.toString())
                    },
                )
            },
            { s ->
                SurfaceCard(shape = s) {
                    Row(Modifier.padding(Defaults.SpaceLarge), verticalAlignment = Alignment.CenterVertically) {
                        ThemedIcon(R.drawable.ic_wifi)
                        Spacer(Modifier.width(Defaults.SpaceLarge))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.ui_020),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurface,
                            )
                            // Read-only: the hotspot name comes from the car over Bluetooth (0x5703 / 0x4301); a typed one
                            // was never used to join, it only counted as "ready" and labelled the hero card
                            Text(
                                io.github.ezn24.droidcar.phone.ui.descriptionText(
                                    model.ssid.ifEmpty { stringResource(R.string.hotspot_auto_hint) },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(Defaults.SpaceSmall))
                        PillButton(stringResource(R.string.ui_022), model.onWifi, tone = PillTone.Tonal, height = Defaults.PillHeightLarge)
                    }
                }
            },
        ),
    )
}

// ---- Car ----

@Composable
private fun CarPage(
    model: PhoneUiModel,
    bottomHeight: Dp,
) {
    PageList(bottomHeight) {
        item { PageHeader(stringResource(R.string.page_car_title), stringResource(R.string.page_car_subtitle)) }
        item { SectionTitle(stringResource(R.string.car_sec_connection)) }
        item { ConnectionSettings(model) }
        item {
            Spacer(Modifier.height(Defaults.SpaceMedium))
            SettingsGroup(
                listOf(
                    navRow(R.drawable.ic_car, stringResource(R.string.known_cars_title), stringResource(R.string.known_cars_desc)) {
                        model.route = KNOWN_CARS_ROUTE
                    },
                    navRow(
                        R.drawable.ic_terminal,
                        stringResource(R.string.md_hooks),
                        stringResource(R.string.md_hooks_desc),
                        model.onAutomation,
                    ),
                    navRow(
                        R.drawable.ic_car,
                        stringResource(R.string.aa_cert_title),
                        stringResource(R.string.aa_cert_desc),
                        model.onAaCertificates,
                    ),
                ),
            )
        }
        item { SectionTitle(stringResource(R.string.car_sec_screen)) }
        item {
            SettingsGroup(
                listOf(
                    navRow(R.drawable.ic_menu_display, stringResource(R.string.sp_sec_video), stringResource(R.string.page_picture_desc)) {
                        model.route = PICTURE_ROUTE
                    },
                    navRow(
                        R.drawable.ic_dock_dashboard,
                        stringResource(R.string.sp_sec_dashboard),
                        stringResource(R.string.page_dashboard_desc),
                    ) {
                        model.route = DASHBOARD_ROUTE
                    },
                    menuRow(model, SettingsMenus.DEFAULT_MAP),
                    menuRow(model, SettingsMenus.DEFAULT_MUSIC),
                ),
            )
        }
        item { SectionTitle(stringResource(R.string.car_sec_desktop)) }
        item {
            SettingsGroup(
                listOf(
                    menuRow(model, SettingsMenus.DESKTOP),
                    menuRow(model, SettingsMenus.DOCK),
                    menuRow(model, SettingsMenus.WALLPAPER),
                    { s -> AssistiveDotSizeRow(s) },
                    { s -> NotificationAppsRow(model, s) },
                    { s -> AssistOverlayRow(s) },
                ),
            )
        }
        item { SectionTitle(stringResource(R.string.car_sec_apps)) }
        item {
            SettingsGroup(
                listOf(
                    navRow(
                        R.drawable.ic_menu_grid,
                        stringResource(R.string.page_app_layout),
                        stringResource(R.string.page_app_layout_desc),
                    ) {
                        model.route = APP_LAYOUT_ROUTE
                    },
                    menuRow(model, SettingsMenus.SUPERSAMPLE),
                    menuRow(model, SettingsMenus.ORIENTATION),
                ),
            )
        }
        item { SectionTitle(stringResource(R.string.car_sec_phone)) }
        item { PhoneOwnSettings(model) }
    }
}

private fun navRow(
    icon: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
): @Composable (Shape) -> Unit = { s -> SettingsItem(title = title, subtitle = subtitle, icon = icon, onClick = onClick, shape = s) }

/** A row that opens one of the car's own settings menus (same pages on the car and the phone). */
private fun menuRow(
    model: PhoneUiModel,
    id: Int,
): @Composable (Shape) -> Unit {
    val item = SettingsMenus.ALL.first { it.id == id }
    return navRow(item.iconRes, item.title, item.desc) { model.route = id }
}

@Composable
internal fun WallpaperStrip(
    label: String,
    options: List<WallpaperOption>,
    onPick: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Defaults.SpaceLarge, top = Defaults.SpaceLarge, bottom = Defaults.SpaceSmall),
    )
    LazyRow(contentPadding = PaddingValues(horizontal = Defaults.SpaceLarge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(options, key = { it.key }) { option ->
            val border by animateColorAsState(if (option.selected) scheme.primary else Color.Transparent, label = "wp_border")
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(104.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .border(3.dp, border, RoundedCornerShape(14.dp))
                        .padding(if (option.selected) 4.dp else 0.dp)
                        .pressClickable(RoundedCornerShape(11.dp)) { onPick(option.key) }
                        .background(scheme.surfaceContainerHighest, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    val thumb = option.thumb
                    if (option.icon != null) {
                        Icon(
                            painterResource(option.icon),
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    } else if (thumb != null) {
                        Image(
                            thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)),
                        )
                    }
                }
                Text(
                    option.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (option.selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (option.selected) scheme.primary else scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

// ---- Diagnostics ----

@Composable
private fun DiagPage(
    model: PhoneUiModel,
    bottomHeight: Dp,
) {
    PageList(bottomHeight) {
        item { PageHeader(stringResource(R.string.page_diag_title), stringResource(R.string.page_diag_subtitle)) }
        item {
            ExpandableCard(
                title = stringResource(R.string.ui_052),
                subtitle = stringResource(R.string.ui_053),
                icon = R.drawable.ic_doc,
                expanded = model.logExpanded,
                onToggle = { model.logExpanded = !model.logExpanded },
            ) { LogPanel(model) }
        }
        item {
            ExpandableCard(
                title = stringResource(R.string.btcap_title),
                subtitle = stringResource(R.string.btcap_subtitle),
                icon = R.drawable.ic_terminal,
                expanded = model.btCaptureExpanded,
                onToggle = { model.btCaptureExpanded = !model.btCaptureExpanded },
                modifier = Modifier.padding(top = Defaults.SpaceSmall),
            ) { BtCapturePanel(model) }
        }
        item { SectionTitle(stringResource(R.string.hero_diag_tools)) }
        item {
            val screenshot: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.md_car_screenshot),
                    model.onScreenshot,
                    icon = R.drawable.ic_camera,
                    subtitle = stringResource(R.string.md_car_screenshot_desc),
                    shape = s,
                )
            }
            val shell: @Composable (Shape) -> Unit = { s ->
                ExpandableCard(
                    title = stringResource(R.string.ui_044),
                    subtitle = stringResource(R.string.ui_045),
                    icon = R.drawable.ic_terminal,
                    expanded = model.shellExpanded,
                    onToggle = { model.shellExpanded = !model.shellExpanded },
                    shape = s,
                ) {
                    MonoWell(model.shellState.text.toString())
                    Row(
                        Modifier.fillMaxWidth().padding(top = Defaults.SpaceMedium),
                        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
                    ) {
                        PillButton(
                            stringResource(R.string.ui_048),
                            model.onShellRefresh,
                            tone = PillTone.Tonal,
                            icon = R.drawable.ic_refresh,
                            modifier = Modifier.weight(1f),
                            height = 44.dp,
                        )
                        PillButton(
                            stringResource(R.string.ui_050),
                            model.onShellReset,
                            tone = PillTone.Outlined,
                            icon = R.drawable.ic_restart,
                            modifier = Modifier.weight(1f),
                            height = 44.dp,
                        )
                    }
                }
            }
            val bridge: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.ui_061),
                    model.onBridge,
                    icon = R.drawable.ic_remote_debug,
                    subtitle = stringResource(R.string.ui_062),
                    shape = s,
                )
            }
            val disclaimer: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.ui_059),
                    model.onDisclaimer,
                    icon = R.drawable.ic_info_circle,
                    subtitle = stringResource(R.string.ui_060),
                    shape = s,
                )
            }
            val update: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.update_check_title),
                    model.onCheckUpdate,
                    icon = R.drawable.ic_refresh,
                    subtitle = model.appVersion.text.toString(),
                    shape = s,
                )
            }
            val autoUpdate: @Composable (Shape) -> Unit = { s ->
                val context = LocalContext.current
                var auto by remember { mutableStateOf(UpdateCheck.autoEnabled(context)) }
                SettingsSwitchItem(stringResource(R.string.update_auto_title), auto, {
                    auto = it
                    UpdateCheck.setAutoEnabled(context, it)
                }, shape = s, icon = R.drawable.ic_bell, subtitle = stringResource(R.string.update_auto_note))
            }
            val report: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.report_title),
                    model.onReport,
                    icon = R.drawable.ic_chat,
                    subtitle = stringResource(R.string.report_subtitle),
                    shape = s,
                )
            }
            val hidRaw: @Composable (Shape) -> Unit = { s -> HidRawLogRow(model, s) }
            val setup: @Composable (Shape) -> Unit = { s ->
                SettingsItem(
                    stringResource(R.string.setup_menu_title),
                    model.onSetupGuide,
                    icon = R.drawable.ic_info_circle,
                    subtitle = stringResource(R.string.setup_menu_desc),
                    shape = s,
                )
            }
            val rows =
                listOfNotNull(
                    screenshot,
                    shell,
                    hidRaw,
                    bridge.takeIf { model.bridgeVisible },
                    report,
                    update,
                    autoUpdate,
                    setup,
                    disclaimer,
                )
            SettingsGroup(rows)
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = Defaults.SpaceExtraLarge), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    io.github.ezn24.droidcar.phone.ui
                        .clauseLines(stringResource(R.string.ui_063)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    model.appVersion.text.toString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MonoWell(text: String) {
    Text(
        text,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(Defaults.CornerMedium))
                .padding(Defaults.SpaceMedium),
    )
}

@Composable
private fun LogPanel(model: PhoneUiModel) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.ui_054), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Spacer(Modifier.width(Defaults.SpaceSmall))
        io.github.ezn24.droidcar.phone.ui
            .ToggleSwitch(model.logEnabled.isChecked, { model.logEnabled.toggle(it) })
        Spacer(Modifier.weight(1f))
        RoundAction(R.drawable.ic_trash, stringResource(R.string.ui_055), model.onClearLog)
        Spacer(Modifier.width(6.dp))
        RoundAction(R.drawable.ic_copy, stringResource(R.string.ui_056), model.onCopyLog)
        Spacer(Modifier.width(6.dp))
        RoundAction(R.drawable.ic_export, stringResource(R.string.ui_057), model.onExportLog, primary = true)
    }
    val scroll = rememberScrollState()
    var atEnd by remember { mutableStateOf(true) }
    LaunchedEffect(scroll) { snapshotFlow { scroll.value >= scroll.maxValue - 40 }.collect { atEnd = it } }
    LaunchedEffect(model.logText) { if (atEnd) scroll.scrollTo(scroll.maxValue) }
    LaunchedEffect(model.logScrollToEnd) { scroll.animateScrollTo(scroll.maxValue) }
    // The activity only refreshes the text while this panel is on screen: catch up when it appears
    LaunchedEffect(Unit) { model.onLogShown() }
    Box(
        Modifier
            .padding(top = Defaults.SpaceMedium)
            .fillMaxWidth()
            .height(260.dp)
            .background(scheme.surfaceContainerHighest, RoundedCornerShape(Defaults.CornerMedium)),
    ) {
        Text(
            model.logText,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(Defaults.SpaceMedium),
        )
        AnimatedVisibility(
            !atEnd,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
            enter = Animations.popEnter,
            exit = Animations.popExit,
        ) {
            RoundAction(R.drawable.ic_chev_down, stringResource(R.string.ui_058), { model.logScrollToEnd++ })
        }
    }
}

@Composable
internal fun RoundAction(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    primary: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(40.dp)
            .pressClickable(CircleShape, onClick = onClick)
            .background(if (primary) scheme.primary else scheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = description,
            tint = if (primary) scheme.onPrimary else scheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ---- Snackbar ----

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.SnackbarHost(
    model: PhoneUiModel,
    bottom: Dp = 92.dp,
) {
    var visible by remember { mutableStateOf(false) }
    val message = model.snackMessage
    LaunchedEffect(model.snackSerial) {
        if (model.snackSerial == 0L) return@LaunchedEffect
        visible = true
        delay(model.snackDurationMs)
        visible = false
    }
    AnimatedVisibility(
        visible = visible && message != null,
        modifier =
            Modifier
                .align(
                    Alignment.BottomCenter,
                ).windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 20.dp, end = 20.dp, bottom = bottom),
        enter = Animations.springSlideUpEnter,
        exit = Animations.springSlideDownExit,
    ) {
        Surface(
            shape = RoundedCornerShape(Defaults.CornerLarge),
            color = MaterialTheme.colorScheme.inverseSurface,
            shadowElevation = 6.dp,
        ) {
            Text(
                io.github.ezn24.droidcar.phone.ui
                    .descriptionText(message.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            )
        }
    }
}

// ---- Background ----

/**
 * Soft accent shapes wandering slowly behind the pages (after Morphe's animated backgrounds), stepped at ~20 fps and
 * only while [active]: the home screen stays the foreground Activity during a session (AGENTS.md section 16).
 */
@Composable
private fun AnimatedBackground(active: Boolean) {
    val scheme = MaterialTheme.colorScheme
    var t by remember { mutableFloatStateOf(0f) }
    // 10 fps is plenty for a drift this slow (was 20 fps, a full-screen redraw each time)
    LaunchedEffect(active) {
        while (active) {
            delay(100)
            t += 0.1f
        }
    }
    val colors = remember(scheme.primary, scheme.tertiary, scheme.secondary) { listOf(scheme.primary, scheme.tertiary, scheme.secondary) }
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        BACKGROUND_BLOBS.forEachIndexed { i, b ->
            val x = w * b[0] + w * 0.08f * cos(t * b[3] + b[4])
            val y = h * b[1] + w * 0.10f * sin(t * b[3] * 0.8f + b[4])
            val r = w * b[2]
            drawCircle(
                brush = Brush.radialGradient(listOf(colors[i].copy(alpha = 0.10f), Color.Transparent), center = Offset(x, y), radius = r),
                radius = r,
                center = Offset(x, y),
            )
        }
    }
}

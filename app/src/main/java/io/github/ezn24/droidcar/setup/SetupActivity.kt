/*
 * Setup guide in Compose. Page flow, motion and components follow Morphe Manager (GPL-3.0,
 * https://github.com/MorpheApp/morphe-manager: onboarding pager, settings rows, dialogs); the steps and the
 * permission logic are DroidCar's own.
 */
package io.github.ezn24.droidcar.setup

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.bt.AutoConnectPrefs
import io.github.ezn24.droidcar.bt.TargetDevicePrefs
import io.github.ezn24.droidcar.launcher.AssistiveDot
import io.github.ezn24.droidcar.launcher.VirtualLauncher
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocol
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocolPrefs
import io.github.ezn24.droidcar.launcher.settings.DisplayPrefs
import io.github.ezn24.droidcar.launcher.settings.SettingsMenus
import io.github.ezn24.droidcar.legal.DisclaimerDialog
import io.github.ezn24.droidcar.legal.DisclaimerPrefs
import io.github.ezn24.droidcar.media.NotificationAccess
import io.github.ezn24.droidcar.nav.NavAccessibilityAccess
import io.github.ezn24.droidcar.phone.PhoneUiModel
import io.github.ezn24.droidcar.phone.SettingsSubpage
import io.github.ezn24.droidcar.phone.SnackbarHost
import io.github.ezn24.droidcar.phone.WallpaperOption
import io.github.ezn24.droidcar.phone.WallpaperStrip
import io.github.ezn24.droidcar.phone.ui.AppIcon
import io.github.ezn24.droidcar.phone.ui.CheckMark
import io.github.ezn24.droidcar.phone.ui.ConnectedShapes
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.phone.ui.PillButton
import io.github.ezn24.droidcar.phone.ui.PillTone
import io.github.ezn24.droidcar.phone.ui.RadioMark
import io.github.ezn24.droidcar.phone.ui.SectionTitle
import io.github.ezn24.droidcar.phone.ui.SegmentGap
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SettingsItem
import io.github.ezn24.droidcar.phone.ui.SettingsSwitchItem
import io.github.ezn24.droidcar.phone.ui.StateChip
import io.github.ezn24.droidcar.phone.ui.StatusCircleIcon
import io.github.ezn24.droidcar.phone.ui.SurfaceCard
import io.github.ezn24.droidcar.phone.ui.pageTitle
import io.github.ezn24.droidcar.phone.ui.pressClickable
import io.github.ezn24.droidcar.phone.ui.sharedAxisZEnter
import io.github.ezn24.droidcar.phone.ui.sharedAxisZExit
import io.github.ezn24.droidcar.shizuku.ShellMode
import io.github.ezn24.droidcar.shizuku.ShizukuGate
import io.github.ezn24.droidcar.ui.DarkMessageDialog
import io.github.ezn24.droidcar.ui.WallpaperPresets
import io.github.ezn24.droidcar.ui.WallpaperStore
import io.github.ezn24.droidcar.util.Bg

/** Whether the first-run setup guide has been completed (or dismissed with "Get started"). */
object SetupPrefs {
    private const val PREFS = "setup"
    private const val KEY_DONE = "done_version"

    /** Bump when the guide gains a page every user should see once. */
    private const val VERSION = 1

    fun done(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_DONE, 0) >= VERSION

    fun markDone(context: Context) {
        context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_DONE, VERSION)
            .apply()
    }
}

/**
 * First-run setup guide (user request 2026-11-26): many options were hidden in settings and users did not know they existed.
 * One page per topic, in this order: welcome, disclaimer (must be accepted), permissions with what each one is for, the car,
 * connection and lock mode, dashboard, wallpaper, car notifications, extras, done. Every page except the disclaimer can be
 * skipped; everything stays changeable in settings, and the guide can be run again from the Car tab.
 *
 * Compose since 2026-11-29 (phone redesign after Morphe): pages slide in from the side they come from, the progress
 * bar fills with a spring, and the settings links open the same phone subpages as the Car tab, inside the guide.
 */
class SetupActivity : AppCompatActivity() {
    private enum class Page {
        WELCOME,
        DISCLAIMER,
        PERMISSIONS,
        PROTOCOL,
        CAR,
        CONNECTION,
        DASHBOARD,
        WALLPAPER,
        NOTIFICATIONS,
        EXTRAS,
        DONE,
    }

    private val pages = Page.values()
    private var index by mutableIntStateOf(0)

    /** Bumped after a permission result or a return from system settings, so the pages re-read what they show. */
    private var tick by mutableIntStateOf(0)

    /** Settings subpage opened from the guide (SettingsMenus id), shown over it. */
    private var route by mutableStateOf<Int?>(null)

    private val model = PhoneUiModel()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }

    private val shizukuListener =
        rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { tick++ } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        index = savedInstanceState?.getInt(KEY_PAGE, 0) ?: 0
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuListener) }
        enableEdgeToEdge()
        setContent {
            PhoneTheme(
                pureBlack =
                    io.github.ezn24.droidcar.ui.PhoneTheme
                        .pureBlack(this),
            ) {
                BackHandler {
                    when {
                        route != null -> route = null
                        index > 0 -> go(index - 1)
                        // Leaving before the disclaimer was accepted leaves the app, the same as declining it
                        !DisclaimerPrefs.hasAcceptedCurrent(this@SetupActivity) -> finishAffinity()
                        else -> finish()
                    }
                }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    AnimatedContent(
                        targetState = route,
                        transitionSpec = {
                            val forward = targetState != null
                            sharedAxisZEnter(forward) togetherWith sharedAxisZExit(forward)
                        },
                        label = "setup_route",
                    ) { open ->
                        if (open == null) Guide() else SettingsSubpage(model, open) { route = null }
                    }
                    SnackbarHost(model, bottom = 24.dp)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        tick++
    }

    override fun onDestroy() {
        runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PAGE, index)
    }

    private var forward = true

    private fun go(target: Int) {
        if (target < 0 || target >= pages.size || target == index) return
        forward = target > index
        index = target
    }

    private fun onNext() {
        when (pages[index]) {
            Page.DISCLAIMER -> if (!DisclaimerPrefs.hasAcceptedCurrent(this)) return showDisclaimer()
            Page.PERMISSIONS ->
                if (ShizukuGate.state(this) != ShizukuGate.State.READY) {
                    DarkMessageDialog.show(
                        activity = this,
                        title = getString(R.string.setup_perm_shizuku),
                        message = getString(R.string.setup_shizuku_needed),
                        actions =
                            listOf(
                                DarkMessageDialog.Action(getString(R.string.setup_back)) {},
                                DarkMessageDialog.Action(getString(R.string.setup_continue_anyway), DarkMessageDialog.Emphasis.PRIMARY) {
                                    go(index + 1)
                                },
                            ),
                    )
                    return
                }
            Page.DONE -> {
                SetupPrefs.markDone(this)
                finish()
                return
            }
            else -> Unit
        }
        go(index + 1)
    }

    // ---- Frame ----

    @Composable
    private fun Guide() {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Progress()
            AnimatedContent(
                targetState = index,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    val dir = if (forward) 1 else -1
                    (slideInHorizontally { it / 5 * dir } + fadeIn()) togetherWith (slideOutHorizontally { -it / 5 * dir } + fadeOut())
                },
                label = "setup_page",
            ) { i -> PageBody(pages[i]) }
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (index > 0) {
                    PillButton(stringResource(R.string.setup_back), { go(index - 1) }, tone = PillTone.Outlined)
                }
                Spacer(Modifier.weight(1f))
                val accepted = remember(tick, index) { DisclaimerPrefs.hasAcceptedCurrent(this@SetupActivity) }
                PillButton(
                    stringResource(
                        when {
                            pages[index] == Page.DONE -> R.string.setup_finish
                            pages[index] == Page.DISCLAIMER && !accepted -> R.string.setup_disclaimer_read
                            else -> R.string.setup_next
                        },
                    ),
                    { onNext() },
                    icon = if (pages[index] == Page.DONE) R.drawable.ic_check_solid else R.drawable.ic_chev_right,
                )
            }
        }
    }

    @Composable
    private fun Progress() {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            pages.indices.forEach { i ->
                val fill by animateFloatAsState(
                    if (i <=
                        index
                    ) {
                        1f
                    } else {
                        0f
                    },
                    io.github.ezn24.droidcar.phone.ui.Animations
                        .listSpring(),
                    label = "setup_progress",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fill).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
            }
        }
    }

    @Composable
    private fun PageBody(page: Page) {
        val content: LazyListScope.() -> Unit =
            when (page) {
                Page.WELCOME -> welcome()
                Page.DISCLAIMER -> disclaimer()
                Page.PERMISSIONS -> permissions()
                Page.PROTOCOL -> protocol()
                Page.CAR -> car()
                Page.CONNECTION -> connection()
                Page.DASHBOARD -> dashboard()
                Page.WALLPAPER -> wallpaper()
                Page.NOTIFICATIONS -> notifications()
                Page.EXTRAS -> extras()
                Page.DONE -> done()
            }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Defaults.SpaceLarge, vertical = Defaults.SpaceSmall),
            content = content,
        )
    }

    private fun LazyListScope.header(
        title: Int,
        body: Int? = null,
        centered: Boolean = false,
    ) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 12.dp),
                horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
            ) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.pageTitle,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                )
                if (body != null) {
                    Text(
                        stringResource(body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }

    // ---- Pages ----

    @Composable
    private fun welcome(): LazyListScope.() -> Unit =
        {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(132.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(painterResource(R.drawable.ic_logo_mark), contentDescription = null, modifier = Modifier.size(84.dp))
                    }
                }
            }
            header(R.string.setup_welcome_title, R.string.setup_welcome_body, centered = true)
        }

    @Composable
    private fun disclaimer(): LazyListScope.() -> Unit {
        val accepted = remember(tick) { DisclaimerPrefs.hasAcceptedCurrent(this) }
        return {
            header(R.string.setup_disclaimer_title, R.string.setup_disclaimer_body)
            item {
                StatusRow(
                    stringResource(R.string.setup_disclaimer_title),
                    null,
                    R.drawable.ic_doc,
                    accepted,
                    stringResource(R.string.setup_disclaimer_read),
                    RoundedCornerShape(Defaults.CornerLargeIncreased),
                ) {
                    showDisclaimer()
                }
            }
        }
    }

    @Composable
    private fun permissions(): LazyListScope.() -> Unit {
        val t = tick
        // Our own shell process answers without an activity result: look again while this page is open
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(1_000)
                if (ShellMode.of(this@SetupActivity) == ShellMode.WIRELESS) tick++
            }
        }
        val state = remember(t) { ShizukuGate.state(this) }
        val own = remember(t) { ShellMode.of(this) == ShellMode.WIRELESS }
        val wifiPermissions =
            if (Build.VERSION.SDK_INT >= 33) {
                arrayOf("android.permission.NEARBY_WIFI_DEVICES")
            } else {
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        val grant = stringResource(R.string.setup_grant)
        val rows = mutableListOf<@Composable (Shape) -> Unit>()
        rows += { s ->
            StatusRow(
                stringResource(R.string.setup_perm_shizuku),
                stringResource(R.string.setup_perm_shizuku_desc),
                R.drawable.ic_shizuku_shield,
                !own && state == ShizukuGate.State.READY,
                if (own) {
                    stringResource(R.string.own_shell_use)
                } else {
                    when (state) {
                        ShizukuGate.State.NOT_INSTALLED -> stringResource(R.string.setup_perm_shizuku_install)
                        ShizukuGate.State.NOT_RUNNING -> stringResource(R.string.setup_perm_shizuku_start)
                        else -> grant
                    }
                },
                s,
            ) {
                if (own) return@StatusRow showShellChoice()
                when (state) {
                    ShizukuGate.State.NOT_INSTALLED -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_URL))) }
                    ShizukuGate.State.NOT_RUNNING ->
                        packageManager.getLaunchIntentForPackage(ShizukuGate.PACKAGE_NAME)?.let { runCatching { startActivity(it) } }
                    ShizukuGate.State.UNAUTHORIZED -> runCatching { ShizukuGate.requestPermission() }
                    ShizukuGate.State.READY -> Unit
                }
            }
        }
        rows += { s ->
            StatusRow(
                stringResource(R.string.own_shell_wireless),
                stringResource(R.string.own_shell_row),
                R.drawable.ic_terminal,
                own && state == ShizukuGate.State.READY,
                stringResource(if (own) R.string.own_shell_set_up else R.string.own_shell_use),
                s,
            ) {
                showShellChoice()
            }
        }
        rows += { s ->
            StatusRow(
                stringResource(R.string.setup_perm_bt),
                stringResource(R.string.setup_perm_bt_desc),
                R.drawable.ic_bluetooth,
                granted(Manifest.permission.BLUETOOTH_CONNECT),
                grant,
                s,
            ) {
                permissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
            }
        }
        rows += { s ->
            StatusRow(
                stringResource(R.string.setup_perm_wifi),
                stringResource(R.string.setup_perm_wifi_desc),
                R.drawable.ic_wifi,
                granted(wifiPermissions[0]),
                grant,
                s,
            ) {
                permissionLauncher.launch(wifiPermissions)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            rows += { s ->
                StatusRow(
                    stringResource(R.string.setup_perm_notify),
                    stringResource(R.string.setup_perm_notify_desc),
                    R.drawable.ic_bell,
                    granted("android.permission.POST_NOTIFICATIONS"),
                    grant,
                    s,
                ) {
                    permissionLauncher.launch(arrayOf("android.permission.POST_NOTIFICATIONS"))
                }
            }
        }
        rows += { s ->
            StatusRow(
                stringResource(R.string.setup_perm_overlay),
                stringResource(R.string.setup_perm_overlay_desc),
                R.drawable.ic_brightness,
                Settings.canDrawOverlays(this),
                grant,
                s,
            ) {
                runCatching { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
            }
        }
        rows += { s ->
            StatusRow(
                stringResource(R.string.setup_perm_listener),
                stringResource(R.string.setup_perm_listener_desc),
                R.drawable.ic_music,
                listenerGranted(),
                grant,
                s,
            ) {
                grantListener()
            }
        }
        return {
            header(R.string.setup_perm_title, R.string.setup_perm_body)
            item(key = "perm_$t") { SettingsGroup(rows) }
        }
    }

    /**
     * Which protocol "Start connection" uses (added 2026-12-07; the home page selector came 2026-12-01). Choosing
     * Android Auto shows the steps to turn off the phone's own wireless Android Auto, which the car otherwise prefers.
     */
    @Composable
    private fun protocol(): LazyListScope.() -> Unit {
        var chosen by remember { mutableStateOf(ConnectProtocolPrefs.get(this)) }
        val options =
            listOf(
                Triple(ConnectProtocol.CARPLAY, R.string.setup_proto_carplay, R.string.setup_proto_carplay_desc),
                Triple(ConnectProtocol.ANDROID_AUTO, R.string.setup_proto_aa, R.string.setup_proto_aa_desc),
                Triple(ConnectProtocol.CARLIFE, R.string.setup_proto_carlife, R.string.setup_proto_carlife_desc),
                Triple(ConnectProtocol.CARLINK, R.string.setup_proto_carlink, R.string.setup_proto_carlink_desc),
            )
        val aaSettings =
            remember {
                io.github.ezn24.droidcar.aa
                    .androidAutoSettingsIntent(this)
            }
        return {
            header(R.string.setup_proto_title, R.string.setup_proto_body)
            item {
                SettingsGroup(
                    options.map<Triple<ConnectProtocol, Int, Int>, @Composable (Shape) -> Unit> { (protocol, title, desc) ->
                        { s ->
                            RadioRow(stringResource(title), stringResource(desc), chosen == protocol, s) {
                                chosen = protocol
                                ConnectProtocolPrefs.set(this@SetupActivity, protocol)
                                if (protocol == ConnectProtocol.ANDROID_AUTO) {
                                    io.github.ezn24.droidcar.aa.cert.CertificateAutoUpdate
                                        .maybeRefresh(this@SetupActivity)
                                }
                            }
                        }
                    },
                )
            }
            if (chosen == ConnectProtocol.ANDROID_AUTO) {
                item { SectionTitle(stringResource(R.string.aa_help_title)) }
                item {
                    SurfaceCard(shape = RoundedCornerShape(Defaults.CornerLargeIncreased)) {
                        Column(Modifier.padding(16.dp)) {
                            Text(
                                stringResource(R.string.aa_help_body),
                                style =
                                    MaterialTheme.typography.bodyMedium
                                        .copy(lineBreak = io.github.ezn24.droidcar.phone.ui.LongTextBreak),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (aaSettings != null) {
                                Spacer(Modifier.height(12.dp))
                                PillButton(
                                    stringResource(R.string.aa_help_open),
                                    { runCatching { startActivity(aaSettings) } },
                                    tone = PillTone.Outlined,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun car(): LazyListScope.() -> Unit {
        val t = tick
        val btOk = remember(t) { granted(Manifest.permission.BLUETOOTH_CONNECT) }
        val bonded = remember(t) { if (btOk) bondedDevices() else emptyList() }
        var current by remember(t) { mutableStateOf(TargetDevicePrefs.get(this)?.address) }
        return {
            header(R.string.setup_car_title, R.string.setup_car_body)
            if (!btOk) {
                item {
                    StatusRow(
                        stringResource(R.string.setup_car_need_bt),
                        null,
                        R.drawable.ic_bluetooth,
                        false,
                        stringResource(R.string.setup_grant),
                        RoundedCornerShape(Defaults.CornerLargeIncreased),
                    ) {
                        permissionLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN))
                    }
                }
            } else {
                carChoices(bonded, current) { current = it }
            }
        }
    }

    private fun LazyListScope.carChoices(
        bonded: List<Pair<String, String>>,
        current: String?,
        setCurrent: (String?) -> Unit,
    ) {
        run {
            val count = bonded.size + 1 + if (bonded.isEmpty()) 1 else 0
            item(key = "auto") {
                RadioRow(stringResource(R.string.setup_car_auto), null, current == null, ConnectedShapes.Card.inColumn(0, count)) {
                    setCurrent(null)
                    TargetDevicePrefs.set(this@SetupActivity, null)
                }
            }
            itemsIndexed(bonded, key = { _, d -> d.second }) { i, (name, address) ->
                RadioRow(name, address, current.equals(address, ignoreCase = true), ConnectedShapes.Card.inColumn(i + 1, count)) {
                    setCurrent(address)
                    TargetDevicePrefs.set(this@SetupActivity, TargetDevicePrefs.Target(address = address, name = name))
                }
            }
            if (bonded.isEmpty()) {
                item(key = "none") {
                    StatusRow(
                        stringResource(R.string.setup_car_none),
                        null,
                        R.drawable.ic_bluetooth,
                        false,
                        stringResource(R.string.setup_car_bt_settings),
                        ConnectedShapes.Card.inColumn(1, count),
                    ) {
                        runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    }
                }
            }
        }
    }

    @Composable
    private fun connection(): LazyListScope.() -> Unit {
        var auto by remember { mutableStateOf(AutoConnectPrefs.enabled(this)) }
        var play by remember { mutableStateOf(DisplayPrefs.autoPlayOnConnect(this)) }
        var wait by remember { mutableStateOf(DisplayPrefs.waitForReconnect(this)) }
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        var fake by remember { mutableStateOf(prefs.getBoolean("alwaysOn", true)) }

        fun setLock(value: Boolean) {
            fake = value
            prefs.edit().putBoolean("alwaysOn", value).apply()
            io.github.ezn24.droidcar.ui.ScreenDimmer.enabled = value
        }
        return {
            header(R.string.setup_conn_title)
            item {
                SettingsGroup(
                    listOf(
                        { s ->
                            SettingsSwitchItem(stringResource(R.string.setup_auto_connect), auto, {
                                auto = it
                                AutoConnectPrefs.setEnabled(this@SetupActivity, it)
                            }, shape = s, icon = R.drawable.ic_bluetooth, subtitle = stringResource(R.string.setup_auto_connect_desc))
                        },
                        { s ->
                            SettingsSwitchItem(stringResource(R.string.md_auto_play), play, {
                                play = it
                                DisplayPrefs.setAutoPlayOnConnect(this@SetupActivity, it)
                            }, shape = s, icon = R.drawable.ic_play, subtitle = stringResource(R.string.md_auto_play_desc))
                        },
                        { s ->
                            SettingsSwitchItem(stringResource(R.string.md_wait_reconnect), wait, {
                                wait = it
                                DisplayPrefs.setWaitForReconnect(this@SetupActivity, it)
                            }, shape = s, icon = R.drawable.ic_restart, subtitle = stringResource(R.string.md_wait_reconnect_desc))
                        },
                    ),
                )
            }
            item { SectionTitle(stringResource(R.string.ui_029)) }
            item {
                SettingsGroup(
                    listOf(
                        { s ->
                            RadioRow(
                                stringResource(R.string.setup_lock_fake),
                                stringResource(R.string.setup_lock_fake_desc),
                                fake,
                                s,
                            ) { setLock(true) }
                        },
                        { s ->
                            RadioRow(
                                stringResource(R.string.setup_lock_real),
                                stringResource(R.string.setup_lock_real_desc),
                                !fake,
                                s,
                            ) { setLock(false) }
                        },
                    ),
                )
            }
        }
    }

    @Composable
    private fun dashboard(): LazyListScope.() -> Unit {
        var swapped by remember {
            mutableStateOf(
                getSharedPreferences("settings", MODE_PRIVATE).getBoolean("dashboardPanesSwapped", false),
            )
        }

        fun setSwapped(value: Boolean) {
            swapped = value
            VirtualLauncher.setDashboardPanesSwapped(this, value)
        }
        return {
            header(R.string.setup_dash_title, R.string.setup_dash_body)
            item {
                io.github.ezn24.droidcar.phone.CarPreview(
                    Modifier.padding(bottom = Defaults.SpaceMedium),
                    dockWidthPercent =
                        io.github.ezn24.droidcar.launcher.DockPrefs
                            .widthPercent(this@SetupActivity),
                    dockScrim =
                        io.github.ezn24.droidcar.launcher.DockPrefs
                            .scrimOpacity(this@SetupActivity),
                    dockBlur =
                        io.github.ezn24.droidcar.launcher.DockPrefs
                            .blur(this@SetupActivity),
                    swapped = swapped,
                )
            }
            item {
                SettingsGroup(
                    listOf(
                        { s -> RadioRow(stringResource(R.string.setup_map_left), null, !swapped, s) { setSwapped(false) } },
                        { s -> RadioRow(stringResource(R.string.setup_map_right), null, swapped, s) { setSwapped(true) } },
                    ),
                )
            }
            item { Spacer(Modifier.height(Defaults.SpaceMedium)) }
            item {
                SettingsGroup(
                    listOf(
                        { s ->
                            SettingsItem(stringResource(R.string.setup_default_map), {
                                route = SettingsMenus.DEFAULT_MAP
                            }, shape = s, icon = R.drawable.ic_menu_map, subtitle = stringResource(R.string.setup_default_map_desc))
                        },
                        { s ->
                            SettingsItem(stringResource(R.string.setup_desktop_apps), {
                                route = SettingsMenus.DESKTOP
                            }, shape = s, icon = R.drawable.ic_menu_grid, subtitle = stringResource(R.string.setup_desktop_apps_desc))
                        },
                    ),
                )
            }
        }
    }

    @Composable
    private fun wallpaper(): LazyListScope.() -> Unit {
        var version by remember { mutableIntStateOf(0) }
        val dark = remember(version) { wallpaperOptions(WallpaperStore.Slot.DARK) }
        val light = remember(version) { wallpaperOptions(WallpaperStore.Slot.LIGHT) }
        return {
            header(R.string.setup_wallpaper_title, R.string.setup_wallpaper_body)
            item {
                SurfaceCard(shape = RoundedCornerShape(Defaults.CornerLargeIncreased)) {
                    Column(Modifier.padding(bottom = Defaults.SpaceLarge)) {
                        WallpaperStrip(stringResource(R.string.setup_wallpaper_dark), dark) {
                            WallpaperStore.setSource(this@SetupActivity, WallpaperStore.Slot.DARK, it)
                            version++
                        }
                        WallpaperStrip(stringResource(R.string.setup_wallpaper_light), light) {
                            WallpaperStore.setSource(this@SetupActivity, WallpaperStore.Slot.LIGHT, it)
                            version++
                        }
                    }
                }
            }
        }
    }

    /** The choices of one wallpaper slot (no gallery pick here: that lives on the Car tab), thumbnails decoded in the background. */
    private fun wallpaperOptions(slot: WallpaperStore.Slot): List<WallpaperOption> {
        val current = WallpaperStore.source(this, slot)
        val options = ArrayList<WallpaperOption>()
        if (slot ==
            WallpaperStore.Slot.LIGHT
        ) {
            options +=
                WallpaperOption(
                    WallpaperStore.SRC_SAME,
                    getString(R.string.wp_same),
                    current == WallpaperStore.SRC_SAME,
                    R.drawable.ic_moon,
                )
        }
        options += WallpaperOption(WallpaperStore.SRC_DEFAULT, getString(R.string.wp_default), current == WallpaperStore.SRC_DEFAULT)
        WallpaperPresets.ALL
            .sortedBy { it.light != (slot == WallpaperStore.Slot.LIGHT) }
            .forEach {
                val key = WallpaperStore.SRC_PRESET_PREFIX + it.id
                options += WallpaperOption(key, getString(it.nameRes), current == key)
            }
        if (WallpaperStore.hasUserImage(this, slot)) {
            options +=
                WallpaperOption(WallpaperStore.SRC_USER, getString(R.string.wp_custom), current == WallpaperStore.SRC_USER)
        }
        val density = resources.displayMetrics.density
        val w = (104 * density).toInt()
        val h = (58 * density).toInt()
        options.filter { it.icon == null }.forEach { option ->
            Bg.run("setup-wallpaper-thumb") {
                val thumb =
                    runCatching {
                        WallpaperStore
                            .decodeSource(this, slot, option.key, maxOf(w, h) * 2)
                            ?.let { android.media.ThumbnailUtils.extractThumbnail(it, w, h) }
                    }.getOrNull()
                runOnUiThread { if (thumb != null) option.thumb = thumb.asImageBitmap() }
            }
        }
        return options
    }

    @Composable
    private fun notifications(): LazyListScope.() -> Unit {
        var on by remember { mutableStateOf(DisplayPrefs.showCarNotifications(this)) }
        val chosen =
            remember {
                mutableStateMapOf<String, Boolean>().apply {
                    DisplayPrefs
                        .notificationApps(
                            this@SetupActivity,
                        ).forEach { put(it, true) }
                }
            }
        var apps by remember { mutableStateOf<List<VirtualLauncher.AppEntry>?>(null) }
        LaunchedEffect(Unit) {
            val app = applicationContext
            apps =
                kotlinx.coroutines
                    .withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { VirtualLauncher.cachedApps(app) }.getOrNull().orEmpty().distinctBy { it.component.packageName }
                    }.let { list -> list.sortedBy { if (chosen[it.component.packageName] == true) 0 else 1 } }
        }
        return {
            header(R.string.setup_notif_title, R.string.setup_notif_body)
            item {
                SettingsSwitchItem(stringResource(R.string.show_car_notifications), on, {
                    on = it
                    DisplayPrefs.setShowCarNotifications(this@SetupActivity, it)
                    if (it && !listenerGranted()) grantListener()
                }, shape = RoundedCornerShape(Defaults.CornerLargeIncreased), icon = R.drawable.ic_bell)
            }
            if (on) {
                item { SectionTitle(stringResource(R.string.notif_apps)) }
                val list = apps
                if (list == null) {
                    item {
                        Text(
                            stringResource(R.string.setup_notif_apps_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    itemsIndexed(list, key = { _, e -> e.component.flattenToString() }) { i, entry ->
                        val pkg = entry.component.packageName
                        val checked = chosen[pkg] == true
                        Box(Modifier.padding(bottom = if (i < list.size - 1) SegmentGap else 0.dp)) {
                            SurfaceCard(shape = ConnectedShapes.Card.inColumn(i, list.size), onClick = {
                                chosen[pkg] = !checked
                                DisplayPrefs.setNotificationApps(this@SetupActivity, chosen.filterValues { it }.keys.toSet())
                            }) {
                                Row(
                                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AppIcon(entry, 36.dp)
                                    Spacer(Modifier.width(16.dp))
                                    Text(
                                        entry.label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                    )
                                    CheckMark(checked)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun extras(): LazyListScope.() -> Unit {
        var cluster by remember { mutableStateOf(NavAccessibilityAccess.enabledByUser(this)) }
        var dot by remember { mutableStateOf(AssistiveDot.enabled(this)) }
        return {
            header(R.string.setup_extras_title)
            item {
                SettingsGroup(
                    listOf(
                        { s ->
                            SettingsSwitchItem(stringResource(R.string.ui_nav_cluster_title), cluster, {
                                cluster = it
                                setClusterNavigation(it)
                            }, shape = s, icon = R.drawable.ic_menu_map, subtitle = stringResource(R.string.setup_extras_cluster_desc))
                        },
                        { s ->
                            SettingsSwitchItem(stringResource(R.string.assistive_dot), dot, {
                                dot = it
                                AssistiveDot.setEnabled(this@SetupActivity, it)
                            }, shape = s, icon = R.drawable.ic_dot, subtitle = stringResource(R.string.setup_extras_dot_desc))
                        },
                    ),
                )
            }
            item { SectionTitle(stringResource(R.string.setup_dot_size)) }
            item { DotSize() }
        }
    }

    /** Dot size with a preview: the car screen in miniature (8:3, the wallpaper this phone theme uses) and the dot drawn as on the car. */
    @Composable
    private fun DotSize() {
        val night = WallpaperStore.isNight(this)
        var percent by remember { mutableFloatStateOf(AssistiveDot.sizePercent(this).toFloat()) }
        var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
        val density = LocalDensity.current
        LaunchedEffect(Unit) {
            val slot = if (night) WallpaperStore.Slot.DARK else WallpaperStore.Slot.LIGHT
            val ctx = this@SetupActivity
            wallpaper =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        WallpaperStore.decodeSource(
                            ctx,
                            slot,
                            WallpaperStore.source(ctx, slot),
                            with(density) {
                                400.dp.roundToPx()
                            },
                        )
                    }.getOrNull()?.asImageBitmap()
                }
        }
        SurfaceCard(shape = RoundedCornerShape(Defaults.CornerLargeIncreased)) {
            Column(Modifier.padding(16.dp)) {
                androidx.compose.foundation.layout.BoxWithConstraints(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(
                            8f / 3f,
                        ).clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    wallpaper?.let {
                        Image(
                            it,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    val heightPx = with(density) { maxHeight.roundToPx() }
                    val dotBitmap =
                        remember(percent.toInt(), heightPx) {
                            AssistiveDot
                                .renderDot(
                                    night,
                                    (
                                        heightPx *
                                            AssistiveDot.dotFractionOfHeight(percent.toInt())
                                    ).toInt(),
                                ).asImageBitmap()
                        }
                    Image(dotBitmap, contentDescription = null, modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        value = percent,
                        onValueChange = {
                            percent = it
                            AssistiveDot.setSizePercent(this@SetupActivity, it.toInt())
                        },
                        valueRange = AssistiveDot.SIZE_MIN.toFloat()..AssistiveDot.SIZE_MAX.toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    StateChip(
                        "${percent.toInt()}%",
                        container = MaterialTheme.colorScheme.primaryContainer,
                        content = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }

    @Composable
    private fun done(): LazyListScope.() -> Unit =
        {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 56.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.animation.AnimatedVisibility(
                        remember {
                            androidx.compose.animation.core
                                .MutableTransitionState(false)
                                .apply { targetState = true }
                        },
                        enter = io.github.ezn24.droidcar.phone.ui.Animations.popEnter,
                    ) {
                        StatusCircleIcon(
                            R.drawable.ic_check_solid,
                            container = MaterialTheme.colorScheme.primary,
                            content = MaterialTheme.colorScheme.onPrimary,
                            size = 96.dp,
                        )
                    }
                }
            }
            header(R.string.setup_done_title, R.string.setup_done_body, centered = true)
        }

    // ---- Rows ----

    /** A row with a "done" mark once granted, else a tonal action button. */
    @Composable
    private fun StatusRow(
        title: String,
        desc: String?,
        icon: Int,
        ok: Boolean,
        actionLabel: String,
        shape: Shape,
        action: () -> Unit,
    ) {
        val scheme = MaterialTheme.colorScheme
        SettingsItem(
            title = title,
            onClick = if (ok) null else action,
            shape = shape,
            icon = icon,
            subtitle = desc,
            status = {
                androidx.compose.animation.Crossfade(ok, label = "setup_status") { granted ->
                    if (granted) {
                        StatusCircleIcon(R.drawable.ic_check_solid, container = scheme.primary, content = scheme.onPrimary)
                    } else {
                        Box(Modifier.pressClickable(CircleShape, onClick = action)) {
                            StateChip(actionLabel, container = scheme.secondaryContainer, content = scheme.onSecondaryContainer)
                        }
                    }
                }
            },
        )
    }

    @Composable
    private fun RadioRow(
        title: String,
        desc: String?,
        selected: Boolean,
        shape: Shape,
        onPick: () -> Unit,
    ) {
        val border by animateColorAsState(
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else Color.Transparent,
            label = "radio_row_border",
        )
        SurfaceCard(shape = shape, onClick = onPick, modifier = Modifier.border(1.5.dp, border, shape)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioMark(selected)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    if (desc !=
                        null
                    ) {
                        Text(desc, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    // ---- Actions ----

    private fun showDisclaimer() {
        DisclaimerDialog.show(
            activity = this,
            requireAcceptance = true,
            deadlineAt = SystemClock.elapsedRealtime() + DisclaimerDialog.COUNTDOWN_MS,
            onDecline = { finishAffinity() },
            onDismiss = {
                tick++
                if (DisclaimerPrefs.hasAcceptedCurrent(this) && pages[index] == Page.DISCLAIMER) go(index + 1)
            },
        )
    }

    private fun setClusterNavigation(enabled: Boolean) {
        val app = applicationContext
        NavAccessibilityAccess.setEnabledByUser(app, enabled)
        Bg.run("setup-nav-a11y") {
            val active = NavAccessibilityAccess.sync(app) {}
            if (enabled && NavAccessibilityAccess.sessionActive && !active) {
                runOnUiThread { runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
            }
        }
    }

    private fun showShellChoice() =
        io.github.ezn24.droidcar.phone.ShellSetupDialog.show(this) {
            tick++
            when (ShizukuGate.state(this)) {
                ShizukuGate.State.NOT_INSTALLED -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_URL))) }
                ShizukuGate.State.NOT_RUNNING ->
                    packageManager.getLaunchIntentForPackage(ShizukuGate.PACKAGE_NAME)?.let { runCatching { startActivity(it) } }
                ShizukuGate.State.UNAUTHORIZED -> ShizukuGate.requestPermission()
                ShizukuGate.State.READY -> Unit
            }
        }

    private fun listenerGranted(): Boolean = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)

    /** Notification access: silently through Shizuku when it is ready, else the system page. */
    private fun grantListener() {
        if (ShizukuGate.state(this) == ShizukuGate.State.READY) {
            val app = applicationContext
            Bg.run("setup-listener") {
                val ok = runCatching { NotificationAccess.ensureGranted(app) {} }.getOrDefault(false)
                runOnUiThread {
                    if (!ok) runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    tick++
                }
            }
        } else {
            runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
    }

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun bondedDevices(): List<Pair<String, String>> =
        runCatching {
            (getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager)
                .adapter
                ?.bondedDevices
                .orEmpty()
                .map { (it.name ?: it.address) to it.address }
                .sortedBy { it.first.lowercase() }
        }.getOrDefault(emptyList())

    private companion object {
        const val KEY_PAGE = "setup_page"
        const val SHIZUKU_URL = "https://shizuku.rikka.app/"
    }
}

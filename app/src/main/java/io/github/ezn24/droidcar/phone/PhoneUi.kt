package io.github.ezn24.droidcar.phone

import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Observable state of the phone home screen (Compose, 2026-11-29 redesign). MainActivity keeps all of its logic and
 * writes here; the composables in [PhoneScreens] read it. The small classes below keep the shape of the View API
 * the logic already used (`text`, `visibility`, `isChecked`, `setOnClickListener`), so the logic did not need a rewrite.
 */
class UiText(
    initial: CharSequence = "",
) {
    var text: CharSequence by mutableStateOf(initial)
    var visibility by mutableIntStateOf(View.VISIBLE)

    /** Colour override in ARGB (null = the theme's). */
    var color: Int? by mutableStateOf(null)

    val visible: Boolean get() = visibility == View.VISIBLE

    fun setTextColor(argb: Int) {
        color = argb
    }
}

class UiAction(
    initial: CharSequence = "",
) {
    var text: CharSequence by mutableStateOf(initial)
    var visibility by mutableIntStateOf(View.VISIBLE)
    var isEnabled by mutableStateOf(true)
    var color: Int? by mutableStateOf(null)
    private var onClick: (() -> Unit)? = null

    val visible: Boolean get() = visibility == View.VISIBLE

    fun setOnClickListener(listener: (View?) -> Unit) {
        onClick = { listener(null) }
    }

    fun setTextColor(argb: Int) {
        color = argb
    }

    fun performClick() {
        if (isEnabled) onClick?.invoke()
    }
}

class UiToggle {
    var isChecked by mutableStateOf(false)
    private var listener: ((Boolean) -> Unit)? = null

    fun setOnCheckedChangeListener(listener: (Any?, Boolean) -> Unit) {
        this.listener = { listener(null, it) }
    }

    /** A user flip from the UI: updates the value and notifies the logic. */
    fun toggle(value: Boolean) {
        if (isChecked == value) return
        isChecked = value
        listener?.invoke(value)
    }
}

enum class HeroPhase { IDLE, CONNECTING, CONNECTED }

enum class CtaKind { START, CANCEL, DISCONNECT }

/** One row of the Car tab's settings list. */
class MenuEntry(
    val icon: Int,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

/** One wallpaper option of a slot strip (thumbnail decoded in the background). */
class WallpaperOption(
    val key: String,
    val label: String,
    val selected: Boolean,
    /** Icon shown instead of a picture ("same as dark", "from gallery"). */
    val icon: Int? = null,
) {
    var thumb: ImageBitmap? by mutableStateOf(null)
}

class PhoneUiModel {
    // ---- Pages ----
    var tab by mutableIntStateOf(0)

    /** Animations run only while someone can see the page (foreground, not under the dim overlay). */
    var animationsActive by mutableStateOf(true)
    var pureBlack by mutableStateOf(false)

    // ---- Hero ----
    var heroPhase by mutableStateOf(HeroPhase.IDLE)
    val heroStateText = UiText()
    val heroSubline = UiText()
    val heroStats = UiText()
    val heroProgress = UiText()
    val residualCleanup = UiAction()
    var heroChip by mutableStateOf("")
    var detailTime by mutableStateOf("")
    var detailAudio by mutableStateOf("")

    /** Protocol for the next connection, an index into [io.github.ezn24.droidcar.launcher.settings.ConnectProtocol]. */
    var connectProtocol by mutableIntStateOf(0)
    var onConnectProtocol: (Int) -> Unit = {}

    /** Steps for turning off the phone's own wireless Android Auto (shown under the protocol choice when Auto is picked). */
    var onAndroidAutoHelp: () -> Unit = {}
    var ctaKind by mutableStateOf(CtaKind.START)
    var ctaLabel by mutableStateOf<CharSequence>("")
    var ctaEnabled by mutableStateOf(true)
    var onCta: () -> Unit = {}
    var onDim: () -> Unit = {}

    // ---- Readiness ----
    val readyCount = UiText()
    var shizukuReady by mutableStateOf(false)

    /** Name of the chosen way to shell access: Shizuku or wireless debugging. */
    var shellTitle by mutableStateOf("Shizuku")
    val shizukuDesc = UiText()
    val shizukuBadge = UiText()
    var onShizukuRow: () -> Unit = {}
    var btReady by mutableStateOf(false)
    val btDesc = UiText()
    val btBadge = UiText()
    val pickTarget = UiAction()
    var ssid by mutableStateOf("")
    var onWifi: () -> Unit = {}

    // ---- Quick settings ----
    val alwaysOn = UiToggle()
    val autoPlay = UiToggle()
    val waitReconnect = UiToggle()
    val assistiveDot = UiToggle()
    val clusterNavigation = UiToggle()
    val carNotifications = UiToggle()

    // ---- Car tab ----
    val carMenu = mutableStateListOf<MenuEntry>()

    /** Settings subpage open over the home pages ([io.github.ezn24.droidcar.launcher.settings.SettingsMenus] id), null = home. */
    var route by mutableStateOf<Int?>(null)
    val wallpaperDark = mutableStateListOf<WallpaperOption>()
    val wallpaperLight = mutableStateListOf<WallpaperOption>()
    var onWallpaper: (dark: Boolean, key: String) -> Unit = { _, _ -> }
    val pureBlackToggle = UiToggle()
    var onAutomation: () -> Unit = {}
    var onAaCertificates: () -> Unit = {}
    var onSetupGuide: () -> Unit = {}

    // ---- Diagnostics ----
    var logText by mutableStateOf("")
    var onLogShown: () -> Unit = {}

    /** Bumped to ask the log view to jump to its end. */
    var logScrollToEnd by mutableLongStateOf(0L)
    val logEnabled = UiToggle()
    var logExpanded by mutableStateOf(false)
    var onClearLog: () -> Unit = {}
    var onCopyLog: () -> Unit = {}
    var onExportLog: () -> Unit = {}
    var onExportAllLogs: () -> Unit = {}
    val shellState = UiText()
    var shellExpanded by mutableStateOf(false)
    var onShellRefresh: () -> Unit = {}
    var onShellReset: () -> Unit = {}
    var onScreenshot: () -> Unit = {}
    var bridgeVisible by mutableStateOf(false)
    var onBridge: () -> Unit = {}
    var onDisclaimer: () -> Unit = {}
    var onCheckUpdate: () -> Unit = {}
    var onReport: () -> Unit = {}
    var onBtCaptureFile: () -> Unit = {}
    var onSnack: (String) -> Unit = {}
    var btCaptureExpanded by mutableStateOf(false)
    val appVersion = UiText()

    // ---- Snackbar ----
    var snackMessage by mutableStateOf<String?>(null)
    var snackSerial by mutableLongStateOf(0L)
    var snackDurationMs = 2_400L

    fun snack(
        message: String,
        durationMs: Long = 2_400L,
    ) {
        snackDurationMs = durationMs
        snackMessage = message
        snackSerial++
    }
}

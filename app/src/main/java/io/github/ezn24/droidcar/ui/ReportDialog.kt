package io.github.ezn24.droidcar.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.bt.TargetDevicePrefs
import io.github.ezn24.droidcar.cars.KnownCars
import io.github.ezn24.droidcar.launcher.settings.ConnectProtocolPrefs
import io.github.ezn24.droidcar.util.Bg
import io.github.ezn24.droidcar.util.IssueReport
import io.github.ezn24.droidcar.util.LogExporter
import io.github.ezn24.droidcar.util.LogRedactor
import io.github.ezn24.droidcar.util.PhoneClipboard

/**
 * One-tap report (user request 2026-12-07): opens a new GitHub issue with the repository's form filled in (protocol,
 * car, phone, DroidCar version) and the log ready to paste. The reporter chooses whether Bluetooth addresses and
 * Wi-Fi / Bluetooth names are hidden ([LogRedactor]); hiding is preselected. No GitHub account or token in the app:
 * the browser does the rest.
 */
object ReportDialog {
    /** GitHub comments and issue bodies hold 65,536 characters; the form's other fields need some of it. */
    private const val LOG_PASTE_MAX = 60_000

    fun show(
        activity: Activity,
        snack: (String) -> Unit,
    ) {
        // Drawn with the phone UI's own rows and switch (the first version used a platform CheckBox and four
        // stacked buttons, which looked out of place, user 2026-12-07)
        ComposeDialogs.show(activity) { dismiss ->
            io.github.ezn24.droidcar.phone.ui.PhoneTheme(pureBlack = PhoneTheme.pureBlack(activity)) {
                ReportSheet(
                    onPick = { kind, hide ->
                        dismiss()
                        start(activity, kind, hide, snack)
                    },
                    onCancel = dismiss,
                )
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun ReportSheet(
        onPick: (IssueReport.Kind, Boolean) -> Unit,
        onCancel: () -> Unit,
    ) {
        var hide by androidx.compose.runtime.saveable
            .rememberSaveable { androidx.compose.runtime.mutableStateOf(true) }
        val res =
            androidx.compose.ui.res
                .stringResource(R.string.report_title)
        io.github.ezn24.droidcar.phone.ui.DialogSheet(
            title = res,
            message =
                androidx.compose.ui.res
                    .stringResource(R.string.report_message),
            actions = {
                io.github.ezn24.droidcar.phone.ui.DialogButton(
                    androidx.compose.ui.res
                        .stringResource(android.R.string.cancel),
                    onCancel,
                )
            },
        ) {
            val pad =
                androidx.compose.ui.Modifier
                    .padding(horizontal = 16.dp)

            fun kindRow(
                kind: IssueReport.Kind,
                title: Int,
                subtitle: Int,
                icon: Int,
            ): @androidx.compose.runtime.Composable (androidx.compose.ui.graphics.Shape) -> Unit =
                { shape ->
                    io.github.ezn24.droidcar.phone.ui.SettingsItem(
                        androidx.compose.ui.res
                            .stringResource(title),
                        { onPick(kind, hide) },
                        icon = icon,
                        subtitle =
                            androidx.compose.ui.res
                                .stringResource(subtitle),
                        shape = shape,
                    )
                }
            io.github.ezn24.droidcar.phone.ui.SettingsGroup(
                listOf(
                    kindRow(
                        IssueReport.Kind.CONNECTION,
                        R.string.report_connection,
                        R.string.report_connection_sub,
                        R.drawable.ic_bluetooth,
                    ),
                    kindRow(IssueReport.Kind.BUG, R.string.report_bug, R.string.report_bug_sub, R.drawable.ic_pulse),
                    kindRow(IssueReport.Kind.FEATURE, R.string.report_feature, R.string.report_feature_sub, R.drawable.ic_sparkle),
                ),
                modifier = pad,
            )
            androidx.compose.foundation.layout.Spacer(
                androidx.compose.ui.Modifier
                    .height(12.dp),
            )
            io.github.ezn24.droidcar.phone.ui.SettingsItem(
                androidx.compose.ui.res
                    .stringResource(R.string.report_hide_private),
                { hide = !hide },
                modifier = pad,
                icon = R.drawable.ic_shizuku_shield,
                subtitle =
                    androidx.compose.ui.res
                        .stringResource(R.string.report_hide_private_sub),
                trailing = {
                    io.github.ezn24.droidcar.phone.ui
                        .ToggleSwitch(hide, { hide = it })
                },
            )
        }
    }

    private fun start(
        activity: Activity,
        kind: IssueReport.Kind,
        hide: Boolean,
        snack: (String) -> Unit,
    ) {
        val app = activity.applicationContext
        val buffer = SessionController.logText()
        Bg.run("report") {
            val protocol = ConnectProtocolPrefs.get(app)
            val car = carText(activity, hide, protocol)
            var note = ""
            var copied = false
            if (kind != IssueReport.Kind.FEATURE) {
                val raw = LogExporter.text(app, buffer)
                val log = if (hide) LogRedactor.redact(raw, wifiNames(activity), deviceNames(activity)) else raw
                if (log.length <= LOG_PASTE_MAX) {
                    note = activity.getString(R.string.report_log_note_paste)
                    copied = true
                    activity.runOnUiThread { PhoneClipboard.copy(activity, "DroidCar log", log) }
                } else {
                    val file = LogExporter.exportText(app, log, if (hide) "-report" else "-report-raw")
                    note = activity.getString(R.string.report_log_note_file, file?.displayPath ?: "Download/DroidCar/")
                }
                SessionController.appendLog(
                    "REPORT: ${kind.name.lowercase()} report, log ${log.length} chars ${if (copied) "copied" else "exported"}, " +
                        if (hide) "private details hidden" else "not hidden",
                )
            }
            val fields =
                IssueReport.Fields(
                    protocol = IssueReport.protocolLabel(protocol.name),
                    car = car,
                    phone = phoneText(),
                    version = versionName(activity),
                    logNote = note,
                    logIsFile = note.isNotBlank() && !copied,
                )
            val url = IssueReport.url(kind, fields)
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (copied) snack(activity.getString(R.string.report_log_copied))
                runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { snack(activity.getString(R.string.report_no_browser)) }
            }
        }
    }

    /**
     * The car the report is most likely about, and what the car itself said it is:
     * 1. The car picked as connection target (its address), else the car whose settings are in effect, else the most
     *    recent car of the protocol being reported, else the most recent car at all ([KnownCars] lists only cars that
     *    projected at least once).
     * 2. Detail = what the head unit reported: Android Auto's make / model / head-unit maker, CarPlay's iAP2
     *    identification maker + model ([io.github.ezn24.droidcar.iap2.HeadUnitIdentity]; this run's value covers a
     *    connection that failed before it was ever recorded).
     * 3. The Bluetooth name (often carries a plate or vehicle number) only when private details are not hidden.
     */
    private fun carText(
        activity: Activity,
        hide: Boolean,
        protocol: io.github.ezn24.droidcar.launcher.settings.ConnectProtocol,
    ): String {
        val cars = KnownCars.list(activity)
        val target = TargetDevicePrefs.get(activity)
        val car =
            target?.let { t ->
                cars.filter { it.key.equals(t.address, ignoreCase = true) }.let { m ->
                    m.firstOrNull {
                        it.protocol ==
                            protocol
                    }
                        ?: m.firstOrNull()
                }
            }
                ?: KnownCars.selectedCar(activity)
                ?: cars.firstOrNull { it.protocol == protocol }
                ?: cars.firstOrNull()
        val detail =
            car?.detail?.takeIf { it.isNotBlank() }
                ?: io.github.ezn24.droidcar.iap2.HeadUnitIdentity.last
                    .takeIf { protocol == io.github.ezn24.droidcar.launcher.settings.ConnectProtocol.CARPLAY }
                    .orEmpty()
        if (hide) return detail
        val name = car?.name?.takeIf { it.isNotBlank() && !it.startsWith("wifi:") } ?: target?.name.orEmpty()
        return when {
            detail.isEmpty() -> name
            name.isEmpty() || detail.contains(name) -> detail
            else -> "$detail ($name)"
        }
    }

    private fun wifiNames(activity: Activity): List<String> =
        listOfNotNull(SessionController.lastCarWifiSsid) +
            KnownCars.list(activity).mapNotNull { car -> car.key.removePrefix("wifi:").takeIf { car.key.startsWith("wifi:") } }

    @android.annotation.SuppressLint("MissingPermission") // bonded names need BLUETOOTH_CONNECT; without it they are skipped
    private fun deviceNames(activity: Activity): List<String> {
        val names = ArrayList<String>()
        KnownCars.list(activity).forEach { names += it.name }
        TargetDevicePrefs.get(activity)?.name?.let { names += it }
        runCatching {
            activity
                .getSystemService(android.bluetooth.BluetoothManager::class.java)
                ?.adapter
                ?.bondedDevices
                ?.forEach { device -> device.name?.let { names += it } }
        }
        return names
    }

    private fun phoneText(): String {
        val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else "$maker ${Build.MODEL}"
        return "$model, Android ${Build.VERSION.RELEASE}"
    }

    @Suppress("DEPRECATION")
    private fun versionName(activity: Activity): String =
        runCatching {
            activity.packageManager
                .getPackageInfo(activity.packageName, 0)
                .versionName
                .orEmpty()
        }.getOrDefault("")
}

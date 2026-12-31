package io.github.ezn24.droidcar.phone

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.phone.ui.PillButton
import io.github.ezn24.droidcar.phone.ui.SettingsGroup
import io.github.ezn24.droidcar.phone.ui.SettingsItem
import io.github.ezn24.droidcar.shizuku.OwnShell
import kotlinx.coroutines.delay

/** The page before the settings: says what will happen while [PairingService] already waits for the pairing window. */
class PairingGuideActivity : AppCompatActivity() {
    private var canNotify by mutableStateOf(false)

    private val askPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Refused before: Android shows no question any more, only its settings page can change it
            if (!granted) openNotificationSettings()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PhoneTheme(
                pureBlack =
                    io.github.ezn24.droidcar.ui.PhoneTheme
                        .pureBlack(this),
            ) {
                var running by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    // A server that already ran when the page opened is not the result of this pairing, but is enough
                    while (true) {
                        running = OwnShell.running
                        delay(700)
                    }
                }
                SubpageScaffold(stringResource(R.string.own_shell_wireless), { finish() }) { if (running) done() else steps() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        canNotify = PairingService.canNotify(this)
        if (canNotify && !OwnShell.running) PairingService.start(this)
    }

    override fun onDestroy() {
        // Left with Back; a turned screen or the settings on top keep the search going
        if (isFinishing && !OwnShell.running) PairingService.stop(this)
        super.onDestroy()
    }

    private fun LazyListScope.done() {
        item {
            Group(
                listOf(
                    Step(
                        R.drawable.ic_check_solid,
                        stringResource(R.string.own_shell_running),
                        stringResource(R.string.own_shell_running_body),
                    ),
                ),
            )
        }
        item { Action(stringResource(R.string.own_shell_done)) { finish() } }
    }

    private fun LazyListScope.steps() {
        if (!canNotify) {
            item {
                Group(
                    listOf(
                        Step(
                            R.drawable.ic_bell,
                            stringResource(R.string.own_shell_notify_off),
                            stringResource(R.string.own_shell_notify_off_body),
                        ),
                    ),
                )
            }
            item {
                Action(stringResource(R.string.own_shell_notify_allow)) {
                    if (Build.VERSION.SDK_INT >=
                        33
                    ) {
                        askPermission.launch("android.permission.POST_NOTIFICATIONS")
                    } else {
                        openNotificationSettings()
                    }
                }
            }
            return
        }
        item {
            Group(
                listOf(
                    Step(R.drawable.ic_bell, stringResource(R.string.own_shell_guide), null),
                    Step(
                        R.drawable.ic_wifi,
                        stringResource(R.string.own_shell_step_wifi),
                        stringResource(R.string.own_shell_step_wifi_body),
                    ),
                    Step(
                        R.drawable.ic_terminal,
                        stringResource(R.string.own_shell_step_open),
                        stringResource(R.string.own_shell_step_open_body),
                    ),
                    Step(
                        R.drawable.ic_touch,
                        stringResource(R.string.own_shell_step_code),
                        stringResource(R.string.own_shell_step_code_body),
                    ),
                ),
            )
        }
        if (Build.MANUFACTURER.equals("xiaomi", ignoreCase = true)) {
            // From Shizuku's guide: HyperOS / MIUI style notifications have no reply field
            item { PageNote(stringResource(R.string.own_shell_xiaomi)) }
        }
        item { Action(stringResource(R.string.own_shell_open_settings)) { openDeveloperOptions() } }
    }

    private class Step(
        val icon: Int,
        val title: String,
        val body: String?,
    )

    @Composable
    private fun Group(steps: List<Step>) {
        SettingsGroup(
            steps.map { step ->
                { shape -> SettingsItem(step.title, null, shape = shape, icon = step.icon, subtitle = step.body) }
            },
        )
        Spacer(Modifier.height(16.dp))
    }

    @Composable
    private fun Action(
        label: String,
        onClick: () -> Unit,
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Spacer(Modifier.weight(1f))
            PillButton(label, onClick, icon = R.drawable.ic_chev_right)
        }
    }

    private fun openDeveloperOptions() {
        // The extra makes the settings scroll to the entry; where a ROM ignores it the developer options open at the top
        val intent =
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
        runCatching { startActivity(intent) }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    private fun openNotificationSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }
}

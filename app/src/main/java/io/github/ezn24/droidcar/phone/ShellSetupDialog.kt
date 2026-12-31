package io.github.ezn24.droidcar.phone

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.aa.AndroidAutoController
import io.github.ezn24.droidcar.carlife.CarLifeController
import io.github.ezn24.droidcar.iccoa.IccoaController
import io.github.ezn24.droidcar.phone.ui.DialogButton
import io.github.ezn24.droidcar.phone.ui.DialogSheet
import io.github.ezn24.droidcar.phone.ui.PhoneTheme
import io.github.ezn24.droidcar.phone.ui.SegmentedChoice
import io.github.ezn24.droidcar.shizuku.OwnShell
import io.github.ezn24.droidcar.shizuku.ShellMode
import io.github.ezn24.droidcar.ui.ComposeDialogs
import io.github.ezn24.droidcar.util.Bg
import kotlinx.coroutines.delay

/** Choice between Shizuku and the phone's own wireless debugging, with the pairing for the second (owner, 2026-12-31). */
internal object ShellSetupDialog {
    /** [onShizuku] = what the Shizuku button does in the caller's screen (its guidance for the current state). */
    fun show(
        activity: Activity,
        onShizuku: () -> Unit,
    ) {
        ComposeDialogs.show(activity) { dismiss ->
            PhoneTheme(
                pureBlack =
                    io.github.ezn24.droidcar.ui.PhoneTheme
                        .pureBlack(activity),
            ) {
                Sheet(activity, dismiss) {
                    dismiss()
                    onShizuku()
                }
            }
        }
    }
}

@Composable
private fun Sheet(
    activity: Activity,
    dismiss: () -> Unit,
    onShizuku: () -> Unit,
) {
    var mode by remember { mutableStateOf(ShellMode.of(activity)) }
    var status by remember { mutableStateOf(OwnShell.status(activity)) }
    var problem by remember { mutableStateOf(OwnShell.problem) }
    var usb by remember { mutableStateOf(OwnShell.usbDebugging(activity)) }
    // Switching takes the touch service and the displays away from a running connection
    val busy =
        remember {
            SessionController.isSessionRunning() ||
                CarLifeController.streaming ||
                IccoaController.streaming ||
                AndroidAutoController.streaming
        }
    LaunchedEffect(Unit) {
        while (true) {
            status = OwnShell.status(activity)
            problem = OwnShell.problem
            usb = OwnShell.usbDebugging(activity)
            delay(700)
        }
    }
    val wireless = mode == ShellMode.WIRELESS
    DialogSheet(
        title = stringResource(R.string.own_shell_title),
        message = null,
        actions = {
            val pair = {
                dismiss()
                activity.startActivity(Intent(activity, PairingGuideActivity::class.java))
            }
            DialogButton(stringResource(R.string.own_shell_close), dismiss)
            when {
                !wireless -> DialogButton(stringResource(R.string.own_shell_open_shizuku), onShizuku, filled = true)
                status == OwnShell.Status.NOT_PAIRED -> DialogButton(stringResource(R.string.own_shell_pair), pair, filled = true)
                status == OwnShell.Status.STOPPED -> {
                    DialogButton(stringResource(R.string.own_shell_pair), pair)
                    DialogButton(stringResource(R.string.own_shell_start), {
                        status = OwnShell.Status.STARTING
                        Bg.run("shell-start") { OwnShell.start(activity) }
                    }, filled = true)
                }
            }
        },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SegmentedChoice(
                listOf("Shizuku", stringResource(R.string.own_shell_wireless)),
                if (wireless) 1 else 0,
                { index ->
                    mode = if (index == 1) ShellMode.WIRELESS else ShellMode.SHIZUKU
                    ShellMode.set(activity, mode)
                },
                enabled = !busy,
            )
            if (busy) Note(stringResource(R.string.own_shell_busy))
            if (wireless) {
                Note(stringResource(if (status == OwnShell.Status.NOT_PAIRED) R.string.own_shell_row else R.string.own_shell_body))
                if (!usb) Note(stringResource(R.string.own_shell_usb), MaterialTheme.colorScheme.error)
                Text(
                    stringResource(
                        when (status) {
                            OwnShell.Status.NOT_PAIRED -> R.string.own_shell_state_new
                            OwnShell.Status.STOPPED -> R.string.own_shell_not_running
                            OwnShell.Status.STARTING -> R.string.own_shell_starting
                            OwnShell.Status.RUNNING -> R.string.own_shell_running
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (status == OwnShell.Status.STOPPED || status == OwnShell.Status.NOT_PAIRED) {
                    PairingService.problemText(problem)?.let { Note(it, MaterialTheme.colorScheme.error) }
                }
            } else {
                Note(stringResource(R.string.own_shell_shizuku_body))
            }
        }
    }
}

@Composable
private fun Note(
    text: String,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurfaceVariant,
) = Text(text, style = MaterialTheme.typography.bodyMedium, color = color)

package io.github.ezn24.droidcar.phone

import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ezn24.droidcar.BuildConfig
import io.github.ezn24.droidcar.R
import io.github.ezn24.droidcar.bt.capture.BluetoothCapture
import io.github.ezn24.droidcar.phone.ui.Defaults
import io.github.ezn24.droidcar.phone.ui.PillButton
import io.github.ezn24.droidcar.phone.ui.PillTone
import io.github.ezn24.droidcar.phone.ui.ToggleSwitch
import io.github.ezn24.droidcar.shizuku.ShizukuGate
import io.github.ezn24.droidcar.util.LogCounters
import io.github.ezn24.droidcar.util.LogExporter
import io.github.ezn24.droidcar.util.PhoneClipboard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Diagnostics > Bluetooth capture: a switch and a log of its own, like the session log (user request 2026-12-09). */
@Composable
internal fun BtCapturePanel(model: PhoneUiModel) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(BluetoothCapture.isOn(context)) }
    var busy by remember { mutableStateOf(BluetoothCapture.isBusy) }
    var result by remember { mutableStateOf(BluetoothCapture.lastResult) }
    var text by remember { mutableStateOf("") }
    // A failed connection adds to it by itself
    LaunchedEffect(Unit) {
        while (isActive) {
            busy = BluetoothCapture.isBusy
            result = BluetoothCapture.lastResult
            text = withContext(Dispatchers.IO) { BluetoothCapture.text(context) }
            delay(1_000)
        }
    }
    val running = stringResource(R.string.btcap_running)
    val noShizuku = stringResource(R.string.btcap_message_no_shizuku)

    fun ready(): Boolean = (ShizukuGate.state(context) == ShizukuGate.State.READY).also { if (!it) model.onSnack(noShizuku) }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.btcap_switch), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Spacer(Modifier.width(Defaults.SpaceSmall))
        ToggleSwitch(on, {
            on = it
            BluetoothCapture.setOn(context, it)
        })
        Spacer(Modifier.weight(1f))
        RoundAction(R.drawable.ic_trash, stringResource(R.string.ui_055), {
            BluetoothCapture.clear(context)
            text = ""
        })
        Spacer(Modifier.width(6.dp))
        val copied = stringResource(R.string.btcap_copied)
        RoundAction(R.drawable.ic_copy, stringResource(R.string.ui_056), {
            if (text.isNotEmpty()) {
                scope.launch {
                    val hidden = withContext(Dispatchers.IO) { LogExporter.hidden(context.applicationContext, withHeader(text)) }
                    if (PhoneClipboard.copy(context, "DroidCar", hidden)) model.onSnack(copied)
                }
            }
        })
        Spacer(Modifier.width(6.dp))
        RoundAction(R.drawable.ic_export, stringResource(R.string.ui_057), {
            if (text.isNotEmpty()) scope.launch { model.onSnack(export(context, text)) }
        }, primary = true)
    }
    Text(
        when {
            busy -> running
            else -> stringResource(result?.let(::resultText) ?: R.string.btcap_message)
        },
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Defaults.SpaceSmall),
    )
    val scroll = rememberScrollState()
    LaunchedEffect(text) { scroll.scrollTo(scroll.maxValue) }
    Text(
        text.ifEmpty { stringResource(R.string.btcap_empty) },
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        color = scheme.onSurfaceVariant,
        modifier =
            Modifier
                .padding(top = Defaults.SpaceMedium)
                .fillMaxWidth()
                .height(if (text.isEmpty()) 64.dp else 220.dp)
                .background(scheme.surfaceContainerHighest, RoundedCornerShape(Defaults.CornerMedium))
                .verticalScroll(scroll)
                .padding(Defaults.SpaceMedium),
    )
    Row(
        Modifier.fillMaxWidth().padding(top = Defaults.SpaceMedium),
        horizontalArrangement = Arrangement.spacedBy(Defaults.SpaceSmall),
    ) {
        PillButton(
            stringResource(R.string.btcap_analyse),
            {
                val app = context.applicationContext
                if (ready()) {
                    BluetoothCapture.start(app) { BluetoothCapture.analyse(app) }
                    model.onSnack(running)
                }
            },
            tone = PillTone.Tonal,
            icon = R.drawable.ic_refresh,
            modifier = Modifier.weight(1f),
            height = 44.dp,
        )
        PillButton(
            stringResource(R.string.btcap_file),
            model.onBtCaptureFile,
            tone = PillTone.Outlined,
            icon = R.drawable.ic_doc,
            modifier = Modifier.weight(1f),
            height = 44.dp,
        )
    }
}

private fun resultText(result: BluetoothCapture.Result): Int =
    when (result) {
        BluetoothCapture.Result.OK -> R.string.btcap_done
        BluetoothCapture.Result.NO_SHIZUKU -> R.string.btcap_message_no_shizuku
        BluetoothCapture.Result.NO_REPORT -> R.string.btcap_no_report
        BluetoothCapture.Result.NO_CAPTURE -> R.string.btcap_no_capture
        BluetoothCapture.Result.NOTHING_SEEN -> R.string.btcap_nothing
    }

private fun withHeader(text: String): String =
    "DroidCar Bluetooth capture\nApp version: ${BuildConfig.VERSION_NAME}\n" +
        "Device: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n\n" +
        LogCounters.format(text)

private suspend fun export(
    context: Context,
    text: String,
): String {
    val app = context.applicationContext
    val file = withContext(Dispatchers.IO) { LogExporter.exportText(app, LogExporter.hidden(app, withHeader(text)), "-bluetooth") }
    return if (file == null) context.getString(R.string.screen_078) else context.getString(R.string.btcap_exported, file.displayPath)
}

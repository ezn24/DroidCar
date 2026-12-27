package io.github.ezn24.droidcar.audio

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import io.github.ezn24.droidcar.SessionController
import io.github.ezn24.droidcar.util.Bg

/**
 * The phone's media volume for the output the car records (REMOTE_SUBMIX) goes to full, so that the car's own volume
 * decides, as with an iPhone and as over Bluetooth. Android keeps one volume per output: the owner's S24 had Bluetooth at
 * 15/15 and this output at 9/15, so every connection was about 20 dB quieter than Bluetooth and had to be turned up in
 * the car again (BMW, 2026-12-28; peaks of about 3000 of 32767).
 *
 * One step at a time, since a car turned up to make up for it would otherwise blare. Not put back: the speaker,
 * headphones and Bluetooth have volumes of their own. All four protocols ([AudioCaptureRecovery] is their one capture).
 */
internal object CarOutputVolume {
    private const val STEP_MS = 700L

    /** The capture has to be up before the phone plays into this output. */
    private const val SETTLE_MS = 1_500L
    private const val ROUTE_WAIT_MS = 60_000L

    fun raise(
        log: (String) -> Unit,
        active: () -> Boolean,
    ) {
        // Which output a stream plays to can be asked from Android 13 on; without that the speaker might be turned up
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val manager = SessionController.appContext?.getSystemService(AudioManager::class.java) ?: return
        Bg.run("car-output-volume") {
            runCatching {
                Thread.sleep(SETTLE_MS)
                val giveUpAt = android.os.SystemClock.elapsedRealtime() + ROUTE_WAIT_MS
                while (active() && !playsToCar(manager)) {
                    if (android.os.SystemClock.elapsedRealtime() > giveUpAt) return@run
                    Thread.sleep(STEP_MS)
                }
                val stream = AudioManager.STREAM_MUSIC
                val max = manager.getStreamMaxVolume(stream)
                val from = manager.getStreamVolume(stream)
                var expected = from
                while (active() && playsToCar(manager)) {
                    val next = nextStep(expected, manager.getStreamVolume(stream), max) ?: break
                    manager.setStreamVolume(stream, next, 0)
                    expected = next
                    Thread.sleep(STEP_MS)
                }
                if (expected != from) log("AUDIO: phone volume for the car's output $from -> $expected of $max")
            }.onFailure { log("AUDIO: phone volume for the car's output not raised - ${it.message}") }
        }
    }

    /** The next volume, or null when done: at the top, or somebody else (the volume keys) changed it meanwhile. */
    internal fun nextStep(
        expected: Int,
        current: Int,
        max: Int,
    ): Int? = if (current != expected || current >= max) null else current + 1

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun playsToCar(manager: AudioManager): Boolean {
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        return manager.getAudioDevicesForAttributes(media).any { it.type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX }
    }
}

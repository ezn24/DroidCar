package io.github.ezn24.droidcar.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import io.github.ezn24.droidcar.shizuku.CarInputClient

/**
 * Copies to the phone's own clipboard. While a session runs the car displays may belong to a virtual device
 * (lock-screen streaming, `shizuku/VirtualDeviceSession`), and Android 14+ gives every virtual device its own clipboard.
 * ClipboardService picks it by the caller's uid: an app with activities on a virtual device's displays (our dock and
 * desktop) writes into that device's clipboard whatever context it passes, so a default-device context alone did not
 * help (1.45.260, user report 2026-12-07: "Copy log" still pasted nothing on the phone while connected). So the Shizuku
 * service (shell, no activities on the car) also writes it, in the background (binder call, never on the main thread).
 */
object PhoneClipboard {
    fun copy(
        context: Context,
        label: CharSequence,
        text: CharSequence,
    ): Boolean {
        val ctx =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { context.applicationContext.createDeviceContext(Context.DEVICE_ID_DEFAULT) }.getOrDefault(context)
            } else {
                context
            }
        val local =
            ctx.getSystemService(ClipboardManager::class.java)?.let { cm ->
                runCatching { cm.setPrimaryClip(ClipData.newPlainText(label, text)) }.isSuccess
            } ?: false
        val service = CarInputClient.service ?: return local
        val l = label.toString()
        val t = text.toString()
        Bg.run("phone-clipboard") { runCatching { service.setPhoneClipboard(l, t) } }
        return true
    }
}

package io.github.ezn24.droidcar.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build

/**
 * Copies to the phone's own clipboard. While a session runs the car displays may belong to a virtual device
 * (lock-screen streaming, `shizuku/VirtualDeviceSession`), and Android 14+ gives every virtual device its own clipboard:
 * a context that follows that device wrote "Copy log" into the car's clipboard, so nothing could be pasted on the
 * phone while connected (user report 2026-12-07). A context pinned to the default device always reaches the phone's.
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
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return false
        return runCatching { cm.setPrimaryClip(ClipData.newPlainText(label, text)) }.isSuccess
    }
}

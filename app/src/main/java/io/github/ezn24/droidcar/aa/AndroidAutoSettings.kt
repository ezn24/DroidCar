package io.github.ezn24.droidcar.aa

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Where the phone's own Android Auto keeps its settings (its wireless switch is under developer settings there): the
 * app's preferences screen, else its app info page; null when Android Auto is not installed. Shared by the home page
 * help and the setup guide.
 */

/**
 * Whether the phone's own Android Auto is installed and not disabled. A car that decides at pairing between CarPlay and
 * Android Auto (Toyota RAV4, no menu for it) may see its Bluetooth service and take the phone for an Android Auto phone,
 * so it never calls DroidCar's CarPlay service (inferred, 2026-12-11; slipstream: a car decides from the phone's services
 * right after bonding).
 */
fun androidAutoEnabled(context: Context): Boolean {
    val info = runCatching { context.packageManager.getApplicationInfo("com.google.android.projection.gearhead", 0) }.getOrNull()
    return info?.enabled == true
}

fun androidAutoSettingsIntent(context: Context): Intent? {
    val pkg = "com.google.android.projection.gearhead"
    val pm = context.packageManager
    if (runCatching { pm.getPackageInfo(pkg, 0) }.isFailure) return null
    return listOf(
        Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(pkg),
        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")),
    ).firstOrNull { it.resolveActivity(pm) != null }
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

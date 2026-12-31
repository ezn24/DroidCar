package io.github.ezn24.droidcar.shizuku

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * Where our own shell processes hand over their binders. The manifest asks callers for INTERACT_ACROSS_USERS_FULL, which
 * no normal app holds, and the uid is checked again: whoever could post a binder here would get our shell commands.
 */
class OwnShellProvider : ContentProvider() {
    override fun call(
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? {
        if (Binder.getCallingUid() != SHELL_UID) throw SecurityException("shell only")
        val binder = extras?.getBinder(KEY_BINDER) ?: return null
        val app = context?.applicationContext ?: return null
        when (method) {
            METHOD_SERVER -> OwnShell.onServer(app, binder, extras.getInt(KEY_PORT))
            METHOD_CAR_INPUT -> OwnShell.onCarInput(app, binder)
        }
        return Bundle.EMPTY
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ) = null

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY_SUFFIX = ".ownshell"
        const val METHOD_SERVER = "server"
        const val METHOD_CAR_INPUT = "car_input"
        const val KEY_BINDER = "binder"
        const val KEY_PORT = "port"
        private const val SHELL_UID = 2000
    }
}

package org.aptura.player.core.platform

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.aptura.player.core.diagnostics.ApturaDiagnostics
import org.aptura.player.core.diagnostics.EventCode

/** Keeps the access to a folder the person picked after a restart: reading and writing, or reading when that is all there is. */
fun Context.keepTreeAccess(tree: Uri): Boolean = changeTreeAccess("takePersistableUriPermission_tree") { flags ->
    contentResolver.takePersistableUriPermission(tree, flags)
}

/** Gives back what [keepTreeAccess] kept. */
fun Context.releaseTreeAccess(tree: Uri): Boolean = changeTreeAccess("releasePersistableUriPermission") { flags ->
    contentResolver.releasePersistableUriPermission(tree, flags)
}

private inline fun changeTreeAccess(action: String, change: (flags: Int) -> Unit): Boolean {
    try {
        change(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return true
    } catch (_: SecurityException) {
        // The folder was given for reading only.
    }
    return try {
        change(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        true
    } catch (e: SecurityException) {
        ApturaDiagnostics.logEvent(
            code = EventCode.EV_006,
            payload = mapOf("action" to action, "error" to e.javaClass.simpleName)
        )
        false
    }
}

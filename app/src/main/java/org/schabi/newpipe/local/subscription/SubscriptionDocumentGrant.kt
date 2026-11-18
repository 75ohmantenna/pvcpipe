package org.schabi.newpipe.local.subscription

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.schabi.newpipe.R

internal fun persistSubscriptionGrant(context: Context, uri: Uri, grantedFlags: Int?, requiredFlag: Int): Boolean {
    try {
        val resolver = context.contentResolver
        val alreadyHeld = resolver.persistedUriPermissions.any { permission ->
            permission.uri == uri && when (requiredFlag) {
                Intent.FLAG_GRANT_READ_URI_PERMISSION -> permission.isReadPermission
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION -> permission.isWritePermission
                else -> false
            }
        }
        if (alreadyHeld) return true
        // Bundles saved by older versions did not retain the picker flags. Android can still
        // validate an outstanding persistable grant when the user confirms that restored dialog.
        if (grantedFlags == null || grantedFlags and requiredFlag == requiredFlag) {
            resolver.takePersistableUriPermission(uri, requiredFlag)
            return true
        }
    } catch (_: SecurityException) {
        // The provider or system declined durable access to the selected document.
    }
    Toast.makeText(context, R.string.subscription_document_reselect, Toast.LENGTH_LONG).show()
    return false
}

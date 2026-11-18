package org.schabi.newpipe.local.subscription

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.fragment.app.Fragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.schabi.newpipe.local.subscription.SubscriptionFragment.Companion.JSON_MIME_TYPE
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.local.subscription.workers.SubscriptionTransfer
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard
import org.schabi.newpipe.streams.io.StoredFileHelper

/**
 * This class has to be created in onAttach() or onCreate().
 *
 * It contains registerForActivityResult calls and those
 * calls are only allowed before a fragment/activity is created.
 */
class SubscriptionsImportExportHelper(
    val fragment: Fragment
) {
    val context: Context = fragment.requireContext()

    companion object {
        val TAG: String =
            SubscriptionsImportExportHelper::class.java.simpleName + "@" + Integer.toHexString(
                hashCode()
            )
    }

    private val requestExportLauncher =
        fragment.registerForActivityResult(StartActivityForResult(), this::requestExportResult)
    private val requestImportLauncher =
        fragment.registerForActivityResult(StartActivityForResult(), this::requestImportResult)

    private fun requestExportResult(result: ActivityResult) {
        val document = result.data ?: return
        val uri = document.data ?: return
        if (result.resultCode == Activity.RESULT_OK &&
            persistSubscriptionGrant(context, uri, document.flags, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        ) {
            SubscriptionTransfer.enqueueExport(context.applicationContext, uri)
        }
    }

    private fun requestImportResult(result: ActivityResult) {
        val document = result.data ?: return
        val data = document.dataString
        if (data != null && result.resultCode == Activity.RESULT_OK) {
            ImportConfirmationDialog.show(
                fragment,
                SubscriptionImportInput.PreviousExportMode(data),
                document.flags
            )
        }
    }

    fun onExportSelected() {
        val date = SimpleDateFormat("yyyyMMddHHmm", Locale.ENGLISH).format(Date())
        val exportName = "pvcpipe_subscriptions_$date.json"

        NoFileManagerSafeGuard.launchSafe(
            requestExportLauncher,
            StoredFileHelper.getNewPicker(
                context,
                exportName,
                JSON_MIME_TYPE,
                null
            ),
            TAG,
            context
        )
    }

    fun onImportPreviousSelected() {
        NoFileManagerSafeGuard.launchSafe(
            requestImportLauncher,
            StoredFileHelper.getPicker(context, JSON_MIME_TYPE),
            TAG,
            context
        )
    }
}

package org.schabi.newpipe.local.subscription

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import androidx.core.os.bundleOf
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.local.subscription.workers.SubscriptionTransfer
import org.schabi.newpipe.util.PvcAppTheme

class ImportConfirmationDialog : DialogFragment() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, 0)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            PvcAppTheme {
                SubscriptionImportConfirmation(onCancel = ::dismiss, onConfirm = ::confirm)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun confirm() {
        val input = BundleCompat.getParcelable(requireArguments(), INPUT, SubscriptionImportInput::class.java)
            ?: return
        val context = requireContext()
        val uri = when (input) {
            is SubscriptionImportInput.ChannelUrlMode -> null
            is SubscriptionImportInput.InputStreamMode -> input.url.toUri()
            is SubscriptionImportInput.PreviousExportMode -> input.url.toUri()
        }
        if (uri == null || persistSubscriptionGrant(
                context,
                uri,
                requireArguments().takeIf { it.containsKey(FLAGS) }?.getInt(FLAGS),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        ) {
            SubscriptionTransfer.enqueueImport(context.applicationContext, input)
        }
        dismiss()
    }

    companion object {
        private const val INPUT = "input"
        private const val FLAGS = "flags"
        private const val TAG = "subscription_import_confirmation"

        fun show(fragment: Fragment, input: SubscriptionImportInput, documentFlags: Int = 0) {
            val manager = fragment.parentFragmentManager
            if (manager.findFragmentByTag(TAG) != null) return
            ImportConfirmationDialog().apply {
                arguments = bundleOf(INPUT to input, FLAGS to documentFlags)
            }.show(manager, TAG)
        }
    }
}

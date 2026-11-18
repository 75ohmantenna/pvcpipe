package org.schabi.newpipe.local.subscription

import android.app.Activity
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.os.bundleOf
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor.ContentSource
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard
import org.schabi.newpipe.streams.io.StoredFileHelper
import org.schabi.newpipe.util.NO_SERVICE_ID
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper

class SubscriptionsImportFragment : BaseFragment() {
    private var serviceId = NO_SERVICE_ID
    internal val legacyServiceId get() = serviceId
    private var source: ContentSource? = null
    private var relatedUrl: String? = null

    private val filePicker = registerForActivityResult(StartActivityForResult()) { result ->
        val document = result.data ?: return@registerForActivityResult
        val uri = document.data
        if (source == ContentSource.INPUT_STREAM && result.resultCode == Activity.RESULT_OK && uri != null) {
            ImportConfirmationDialog.show(
                this,
                SubscriptionImportInput.InputStreamMode(serviceId, uri.toString()),
                document.flags
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        serviceId = arguments?.getInt(SERVICE_ID, NO_SERVICE_ID)
            ?: savedInstanceState?.getInt(LEGACY_SERVICE_ID, NO_SERVICE_ID)
            ?: NO_SERVICE_ID
        if (serviceId == NO_SERVICE_ID) return
        try {
            val extractor = NewPipe.getService(serviceId).subscriptionExtractor ?: return
            val sources = extractor.supportedSources
            source = ContentSource.CHANNEL_URL.takeIf { it in sources } ?: sources.firstOrNull()
            relatedUrl = extractor.relatedUrl
        } catch (_: ExtractionException) {
            // A previously saved route can contain a service that is no longer available.
        }
    }

    override fun onResume() {
        super.onResume()
        setTitle(getString(R.string.import_title))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val instructionsId = if (source != null) ServiceHelper.getImportInstructions(serviceId) else 0
        val instructions = when {
            instructionsId <= 0 -> ""
            relatedUrl.isNullOrEmpty() -> getString(instructionsId)
            else -> getString(instructionsId, relatedUrl)
        }
        val urlHint = if (source == ContentSource.CHANNEL_URL) {
            val hintId = ServiceHelper.getImportInstructionsHint(serviceId)
            if (hintId > 0) getString(hintId) else ""
        } else {
            null
        }
        return ComposeView(requireContext()).apply {
            id = R.id.subscription_import_content
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    if (source == null) {
                        SubscriptionImportUnavailable {
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        }
                    } else {
                        SubscriptionImportScreen(instructions, urlHint, ::onImportUrl, ::onImportFile)
                    }
                }
            }
        }
    }

    private fun onImportUrl(value: String) {
        ImportConfirmationDialog.show(this, SubscriptionImportInput.ChannelUrlMode(serviceId, value))
    }

    private fun onImportFile() {
        val context = requireContext()
        NoFileManagerSafeGuard.launchSafe(filePicker, StoredFileHelper.getPicker(context, "*/*"), TAG, context)
    }

    companion object {
        private const val SERVICE_ID = "serviceId"
        private const val LEGACY_SERVICE_ID =
            "currentServiceIdorg.schabi.newpipe.local.subscription.SubscriptionsImportFragment\$\$StateSaver"

        @JvmStatic
        fun getInstance(serviceId: Int) = SubscriptionsImportFragment().apply {
            arguments = bundleOf(SERVICE_ID to serviceId)
        }
    }
}

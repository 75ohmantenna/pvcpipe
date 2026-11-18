package org.schabi.newpipe.navigation

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcSpacing
import org.schabi.newpipe.util.PvcAppTheme

/** Renders a preserved route whose service is unavailable in this build. */
class UnavailableServiceFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ) = ComposeView(inflater.context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        val serviceId = requireArguments().getInt(SERVICE_ID)
        setContent {
            PvcAppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.padding(PvcSpacing.large),
                        verticalArrangement = Arrangement.spacedBy(PvcSpacing.small, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.content_not_available),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = stringResource(R.string.subscription_unavailable_service, serviceId),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val SERVICE_ID = "service_id"

        @JvmStatic
        fun forService(serviceId: Int) = UnavailableServiceFragment().apply {
            arguments = bundleOf(SERVICE_ID to serviceId)
        }
    }
}

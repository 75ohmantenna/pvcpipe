package org.schabi.newpipe.about

import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.AppCompatImageView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcSpacing

@Composable
internal fun AboutScreen(
    version: String,
    applicationId: String,
    buildType: String,
    openProject: () -> Unit
) {
    Surface(Modifier.fillMaxSize()) {
        Box(
            Modifier.nestedScroll(rememberNestedScrollInteropConnection())
                .verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier.widthIn(max = PvcSpacing.readableWidth)
                    .fillMaxWidth().padding(PvcSpacing.large),
                verticalArrangement = Arrangement.spacedBy(PvcSpacing.large)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)
                ) {
                    AndroidView(
                        factory = { context ->
                            AppCompatImageView(context).apply {
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                setImageDrawable(AppCompatResources.getDrawable(context, R.mipmap.ic_launcher))
                            }
                        },
                        modifier = Modifier.size(80.dp)
                    )
                    Text(
                        stringResource(R.string.app_name),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(version, style = MaterialTheme.typography.titleMedium)
                    Text(
                        applicationId,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(buildType, style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.app_description), style = MaterialTheme.typography.bodyLarge)
                Column(verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                    Text(
                        stringResource(R.string.pvc_about_title),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(stringResource(R.string.pvc_about_fork))
                    Text(stringResource(R.string.pvc_supported_platforms))
                    OutlinedButton(onClick = openProject) {
                        Text(stringResource(R.string.view_on_github))
                    }
                }
            }
        }
    }
}

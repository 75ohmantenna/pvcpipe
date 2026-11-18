package org.schabi.newpipe.local.subscription

import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.text.util.LinkifyCompat
import org.schabi.newpipe.R

@Composable
internal fun SubscriptionImportScreen(
    instructions: String,
    urlHint: String?,
    onImportUrl: (String) -> Unit,
    onImportFile: () -> Unit
) {
    var url by rememberSaveable { mutableStateOf("") }
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (instructions.isNotEmpty()) {
                    val color = MaterialTheme.colorScheme.primary
                    val text = remember(instructions, color) {
                        val linked = SpannableString(instructions)
                        LinkifyCompat.addLinks(linked, Linkify.WEB_URLS)
                        buildAnnotatedString {
                            append(instructions)
                            linked.getSpans(0, linked.length, URLSpan::class.java).forEach { span ->
                                addLink(
                                    LinkAnnotation.Url(
                                        span.url,
                                        TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))
                                    ),
                                    linked.getSpanStart(span),
                                    linked.getSpanEnd(span)
                                )
                            }
                        }
                    }
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                }
                if (urlHint != null) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text(urlHint) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            if (url.isNotEmpty()) onImportUrl(url)
                        })
                    )
                    Button(enabled = url.isNotEmpty(), onClick = { onImportUrl(url) }) {
                        Text(stringResource(R.string.import_title))
                    }
                } else {
                    Button(onClick = onImportFile) {
                        Text(stringResource(R.string.import_file_title))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SubscriptionImportUnavailable(onBack: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    stringResource(R.string.subscription_import_unavailable),
                    style = MaterialTheme.typography.bodyLarge
                )
                Button(onClick = onBack) { Text(stringResource(R.string.subscription_import_back)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubscriptionImportConfirmation(onCancel: () -> Unit, onConfirm: () -> Unit) {
    Surface(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                stringResource(R.string.import_network_expensive_warning),
                style = MaterialTheme.typography.bodyLarge
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = onConfirm) { Text(stringResource(R.string.ok)) }
            }
        }
    }
}

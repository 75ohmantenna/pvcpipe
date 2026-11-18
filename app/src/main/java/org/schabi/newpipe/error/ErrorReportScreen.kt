package org.schabi.newpipe.error

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import org.schabi.newpipe.R
import org.schabi.newpipe.design.PvcSpacing
import org.schabi.newpipe.util.text.setTextWithLinks
import org.schabi.newpipe.views.NewPipeTextView

internal data class ErrorReportDetails(
    val message: CharSequence,
    val values: List<String>,
    val stackTrace: String
)

internal data class ErrorReportActions(
    val back: () -> Unit,
    val copy: () -> Unit,
    val share: () -> Unit,
    val inspect: () -> Unit,
    val inspectLog: () -> Unit,
    val notice: () -> Unit
)

@Composable
internal fun ErrorReportScreen(
    details: ErrorReportDetails,
    comment: String,
    onCommentChanged: (String) -> Unit,
    logAvailable: Boolean,
    includeLog: Boolean,
    onIncludeLogChanged: (Boolean) -> Unit,
    actions: ErrorReportActions
) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = PvcSpacing.medium)
                    .defaultMinSize(minHeight = PvcSpacing.minimumTouchTarget),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = actions.back) {
                    Icon(painterResource(R.drawable.ic_arrow_back), stringResource(androidx.appcompat.R.string.abc_action_bar_up_description))
                }
                Text(
                    stringResource(R.string.error_report_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge
                )
            }
            HorizontalDivider()
            Box(Modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                Column(
                    modifier = Modifier.widthIn(max = PvcSpacing.readableWidth)
                        .fillMaxWidth().padding(PvcSpacing.large),
                    verticalArrangement = Arrangement.spacedBy(PvcSpacing.medium)
                ) {
                    Text(
                        stringResource(R.string.sorry_string),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(stringResource(R.string.guru_meditation), style = MaterialTheme.typography.bodySmall)
                    ReportHeading(stringResource(R.string.what_happened_headline))
                    val messageColor = MaterialTheme.colorScheme.onSurface.toArgb()
                    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
                    AndroidView(
                        factory = { context ->
                            NewPipeTextView(context).apply {
                                id = R.id.errorMessageView
                                textSize = 16f
                            }
                        },
                        update = { view ->
                            view.setTextColor(messageColor)
                            view.setLinkTextColor(linkColor)
                            view.setTextWithLinks(details.message)
                        }
                    )
                    OutlinedTextField(
                        value = comment,
                        onValueChange = onCommentChanged,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.your_comment)) }
                    )
                    Text(stringResource(R.string.reporting_disclosure))
                    OutlinedButton(actions.inspect, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reporting_inspect_report))
                    }
                    OutlinedButton(actions.inspectLog, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reporting_inspect_log))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .defaultMinSize(minHeight = PvcSpacing.minimumTouchTarget)
                            .toggleable(
                                value = includeLog,
                                enabled = logAvailable,
                                role = Role.Checkbox,
                                onValueChange = onIncludeLogChanged
                            ),
                        horizontalArrangement = Arrangement.spacedBy(PvcSpacing.medium),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = includeLog, onCheckedChange = null, enabled = logAvailable)
                        Text(
                            stringResource(R.string.reporting_include_log),
                            color = if (logAvailable) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Button(actions.copy, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reporting_copy))
                    }
                    OutlinedButton(actions.share, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reporting_share))
                    }
                    TextButton(actions.notice, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.reporting_notice))
                    }
                    ReportHeading(stringResource(R.string.what_device_headline))
                    val labels = stringResource(R.string.info_labels).lines()
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(PvcSpacing.small)) {
                            details.values.forEachIndexed { index, value ->
                                Column {
                                    Text(labels.getOrElse(index) { "" }, style = MaterialTheme.typography.labelLarge)
                                    Text(value)
                                }
                            }
                        }
                    }
                    ReportHeading(stringResource(R.string.error_details_headline))
                    SelectionContainer {
                        Text(details.stackTrace, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

package org.schabi.newpipe.fragments.list.search

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import org.schabi.newpipe.R

@Composable
internal fun SearchMetadata(html: String, onOpenLink: (String) -> Unit, onCopyLink: (String) -> Unit) {
    val parsed = remember(html) { AnnotatedString.fromHtml(html) }
    val links = remember(parsed) {
        parsed.getLinkAnnotations(0, parsed.length).mapNotNull { range ->
            val link = range.item as? LinkAnnotation.Url ?: return@mapNotNull null
            MetadataLink(range.start, range.end, link.url, parsed.text.substring(range.start, range.end))
        }
    }
    val colors = MaterialTheme.colorScheme
    val linkStyle = SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline)
    val text = remember(parsed, links, linkStyle) {
        // Render the rich text separately. The control over each link owns touch and keyboard
        // input, so there is no second click handler after a long press.
        AnnotatedString.Builder(parsed.text).apply {
            parsed.spanStyles.forEach { addStyle(it.item, it.start, it.end) }
            parsed.paragraphStyles.forEach { addStyle(it.item, it.start, it.end) }
            links.forEach { addStyle(linkStyle, it.start, it.end) }
        }.toAnnotatedString()
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val actions = links.flatMap { link ->
        listOf(
            CustomAccessibilityAction(stringResource(R.string.search_open_link, link.label)) {
                onOpenLink(link.url)
                true
            },
            CustomAccessibilityAction(stringResource(R.string.search_copy_link, link.label)) {
                onCopyLink(link.url)
                true
            }
        )
    }

    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = AbsoluteAlignment.TopLeft) {
        Text(
            text,
            Modifier.fillMaxWidth().semantics { customActions = actions },
            onTextLayout = { layout = it },
            style = MaterialTheme.typography.bodyMedium
        )
        layout?.let { textLayout ->
            links.forEach { link ->
                key(link) {
                    MetadataLinkControl(
                        link,
                        textLayout,
                        open = { onOpenLink(link.url) },
                        copy = { onCopyLink(link.url) }
                    )
                }
            }
        }
    }
}

@Composable
private fun MetadataLinkControl(link: MetadataLink, layout: TextLayoutResult, open: () -> Unit, copy: () -> Unit) {
    val path = remember(link, layout) { layout.getPathForRange(link.start, link.end) }
    val bounds = path.getBounds().roundToIntRect()
    if (bounds.width <= 0 || bounds.height <= 0) return

    val shape = remember(path, bounds) {
        // Match the actual text range, including wrapped and bidirectional links.
        GenericShape { _, _ ->
            addPath(path, Offset(-bounds.left.toFloat(), -bounds.top.toFloat()))
        }
    }
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val highlight = MaterialTheme.colorScheme.primary.copy(alpha = if (focused) 0.20f else 0f)
    val density = LocalDensity.current
    val copyLabel = stringResource(R.string.search_copy_link, link.label)

    Box(
        Modifier.absoluteOffset { IntOffset(bounds.left, bounds.top) }
            .size(with(density) { bounds.width.toDp() }, with(density) { bounds.height.toDp() })
            .clip(shape)
            .background(highlight)
            .semantics { contentDescription = link.label }
            .combinedClickable(
                interactionSource = interactions,
                indication = null,
                onClick = open,
                onLongClick = copy,
                onLongClickLabel = copyLabel
            )
    )
}

private data class MetadataLink(val start: Int, val end: Int, val url: String, val label: String)

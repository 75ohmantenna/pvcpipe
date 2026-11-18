package org.schabi.newpipe.fragments.list.search

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.unit.dp
import org.schabi.newpipe.R

@Composable
internal fun SearchMetadata(html: String, onOpenLink: (String) -> Unit, onCopyLink: (String) -> Unit) {
    val open by rememberUpdatedState(onOpenLink)
    val copy by rememberUpdatedState(onCopyLink)
    val text = remember(html) {
        AnnotatedString.fromHtml(html, linkInteractionListener = { link ->
            (link as? LinkAnnotation.Url)?.let { open(it.url) }
        })
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val copyActions = text.getLinkAnnotations(0, text.length).mapNotNull { range ->
        val link = range.item as? LinkAnnotation.Url ?: return@mapNotNull null
        CustomAccessibilityAction(
            stringResource(R.string.search_copy_link, text.substring(range.start, range.end))
        ) {
            copy(link.url)
            true
        }
    }

    Text(
        text,
        Modifier.fillMaxWidth().padding(12.dp)
            .semantics { customActions = copyActions }
            .pointerInput(text) {
                // Observe presses without consuming ordinary taps handled by the text link.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val textLayout = layout ?: return@awaitEachGesture
                    val link = textLayout.linkAt(text, down.position) ?: return@awaitEachGesture
                    val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                    if (textLayout.linkAt(text, press.position) != link) return@awaitEachGesture

                    copy(link.url)
                    // Suppress the click when the long press is released.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
        onTextLayout = { layout = it },
        style = MaterialTheme.typography.bodyMedium
    )
}

private fun TextLayoutResult.linkAt(text: AnnotatedString, position: Offset): LinkAnnotation.Url? {
    val index = getOffsetForPosition(position)
    if (index !in 0 until text.length || !getBoundingBox(index).contains(position)) return null
    return text.getLinkAnnotations(index, index + 1).firstOrNull()?.item as? LinkAnnotation.Url
}

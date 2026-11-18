package org.schabi.newpipe.fragments.list.playlist

import android.content.Context
import android.util.TypedValue
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.function.BiConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.fragments.list.BrowseArtwork
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.text.TextEllipsizer
import org.schabi.newpipe.views.NewPipeTextView

internal class PlaylistPresentation(
    context: Context,
    descriptionExpanded: Boolean,
    onOpenUploader: Runnable,
    onPlayback: BiConsumer<PlayerType, Boolean>
) {
    var info by mutableStateOf<PlaylistInfo?>(null)
    var details by mutableStateOf("")
    var descriptionExpanded by mutableStateOf(descriptionExpanded)

    val view: View = ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            PvcAppTheme {
                info?.let {
                    PlaylistHeader(
                        it,
                        details,
                        this@PlaylistPresentation.descriptionExpanded,
                        { expanded -> this@PlaylistPresentation.descriptionExpanded = expanded },
                        onOpenUploader::run,
                        onPlayback::accept
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlaylistHeader(
    info: PlaylistInfo,
    details: String,
    descriptionExpanded: Boolean,
    onExpandDescription: (Boolean) -> Unit,
    onOpenUploader: () -> Unit,
    onPlayback: (PlayerType, Boolean) -> Unit
) {
    Surface {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(info.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Row(
                Modifier
                    .clickable(
                        enabled = !info.uploaderName.isNullOrBlank() && !info.uploaderUrl.isNullOrBlank(),
                        role = Role.Button,
                        onClick = onOpenUploader
                    )
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val mix = info.serviceId == ServiceList.YouTube.serviceId &&
                    (YoutubeParsingHelper.isYoutubeMixId(info.id) || YoutubeParsingHelper.isYoutubeMusicMixId(info.id))
                if (mix) {
                    Icon(painterResource(R.drawable.ic_radio), null, Modifier.size(32.dp))
                } else {
                    BrowseArtwork(info.uploaderAvatars, Modifier.size(32.dp).clip(CircleShape))
                }
                Text(info.uploaderName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.playlist_no_uploader))
            }
            Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!info.description?.content.isNullOrBlank()) {
                PlaylistDescription(info, descriptionExpanded, onExpandDescription)
            }
            PlaylistActions(onPlayback)
        }
    }
}

@Composable
private fun PlaylistDescription(info: PlaylistInfo, expanded: Boolean, onExpand: (Boolean) -> Unit) {
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    var canExpand by remember(info) { mutableStateOf(false) }
    var ellipsizer by remember(info) { mutableStateOf<TextEllipsizer?>(null) }
    val toggle = {
        if (expanded) ellipsizer?.ellipsize() else ellipsizer?.expand()
        onExpand(!expanded)
    }
    key(info) {
        AndroidView(
            modifier = Modifier.fillMaxWidth(),
            factory = { context ->
                NewPipeTextView(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(textColor)
                    setLinkTextColor(linkColor)
                    val helper = TextEllipsizer(this, 5, ServiceHelper.getServiceById(info.serviceId))
                    helper.setOnContentChanged { canBeEllipsized ->
                        canExpand = canBeEllipsized
                        if (canBeEllipsized && !expanded) helper.ellipsize()
                    }
                    setOnClickListener { if (canExpand) toggle() }
                    helper.setContent(info.description)
                    ellipsizer = helper
                }
            },
            update = { view ->
                view.setTextColor(textColor)
                view.setLinkTextColor(linkColor)
                view.setOnClickListener { if (canExpand) toggle() }
            }
        )
    }
    if (canExpand) {
        TextButton(onClick = toggle, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
        }
    }
}

@Composable
internal fun PlaylistActions(onPlayback: (PlayerType, Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlaylistAction(R.string.controls_background_title, R.drawable.ic_headset, PlayerType.AUDIO, onPlayback)
        PlaylistAction(R.string.play_all, R.drawable.ic_playlist_play, PlayerType.MAIN, onPlayback)
        PlaylistAction(R.string.controls_popup_title, R.drawable.ic_picture_in_picture, PlayerType.POPUP, onPlayback)
    }
}

@Composable
private fun PlaylistAction(
    @StringRes label: Int,
    icon: Int,
    type: PlayerType,
    onPlayback: (PlayerType, Boolean) -> Unit
) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier.clip(MaterialTheme.shapes.large)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = stringResource(R.string.enqueue),
                onLongClick = { onPlayback(type, true) },
                onClick = { onPlayback(type, false) }
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = color)
        Text(stringResource(label), color = color, style = MaterialTheme.typography.labelLarge)
    }
}

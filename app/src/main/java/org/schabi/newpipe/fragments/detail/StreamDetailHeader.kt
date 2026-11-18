package org.schabi.newpipe.fragments.detail

import android.text.Html
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.util.CoilUtils
import io.reactivex.rxjava3.disposables.CompositeDisposable
import java.util.function.Consumer
import kotlinx.coroutines.flow.collect
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MetaInfo
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.ExtractorHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.image.CoilHelper
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.text.TextLinkifier
import org.schabi.newpipe.views.NewPipeTextView

internal enum class DetailAction(
    val label: Int,
    val icon: Int,
    val description: Int = label,
    val longPress: Boolean = false,
    val secondary: Boolean = false
) {
    PLAYLIST(R.string.controls_add_to_playlist_title, R.drawable.ic_playlist_add, R.string.add_to_playlist),
    AUDIO(R.string.controls_background_title, R.drawable.ic_headset, R.string.play_audio, true),
    POPUP(R.string.controls_popup_title, R.drawable.ic_picture_in_picture, R.string.open_in_popup_mode, true),
    DOWNLOAD(R.string.download, R.drawable.ic_file_download, R.string.controls_download_desc, true),
    SHARE(R.string.share, R.drawable.ic_share, secondary = true),
    BROWSER(R.string.open_in_browser, R.drawable.ic_language, secondary = true),
    KODI(R.string.play_with_kodi_title, R.drawable.ic_cast, secondary = true),
    CRASH(R.string.crash_the_player, R.drawable.ic_bug_report, secondary = true),
    OPEN_CHANNEL(R.string.detail_sub_channel_thumbnail_view_description, R.drawable.ic_expand_more),
    OPEN_PARENT_CHANNEL(R.string.detail_uploader_thumbnail_view_description, R.drawable.ic_expand_more),
    COPY_TITLE(R.string.detail_thumbnail_view_description, R.drawable.ic_expand_more),
    TOGGLE_DETAILS(R.string.description_tab_description, R.drawable.ic_expand_more),
    TOGGLE_TITLE(R.string.description_tab_description, R.drawable.ic_expand_more)
}

internal data class StreamDetailMetadata(
    val channel: String,
    val channelDetail: String,
    val avatar: List<Image>,
    val uploaderAvatar: List<Image>,
    val viewCount: String,
    val likes: String,
    val dislikes: String,
    val votesDisabled: Boolean,
    val actions: List<DetailAction>
)

internal class StreamDetailHeader(
    view: ComposeView,
    action: Consumer<DetailAction>,
    longAction: Consumer<DetailAction>,
    showAppendTip: Runnable
) {
    private val metadataWork = CompositeDisposable()
    private val metadataText = NewPipeTextView(view.context).apply {
        gravity = Gravity.CENTER
        setPadding(0, 8, 0, 8)
    }

    var scrollOnlyBelowPlayer by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var title by mutableStateOf("")
    var details by mutableStateOf<StreamDetailMetadata?>(null)
    private var expanded by mutableStateOf(false)
    private var hidden by mutableStateOf(false)

    init {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            PvcAppTheme {
                StreamDetailHeaderContent(
                    title,
                    details,
                    expanded,
                    hidden,
                    action::accept,
                    longAction::accept,
                    showAppendTip::run,
                    loading = loading,
                    scrollOnlyBelowPlayer = scrollOnlyBelowPlayer
                ) {
                    if (details != null) {
                        val color = MaterialTheme.colorScheme.onSurface.toArgb()
                        val linkColor = MaterialTheme.colorScheme.primary.toArgb()
                        val bodySize = MaterialTheme.typography.bodyMedium.fontSize.value
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            factory = { metadataText },
                            update = {
                                it.setTextColor(color)
                                it.setLinkTextColor(linkColor)
                                it.textSize = bodySize
                            }
                        )
                    }
                }
            }
        }
    }

    fun showMetaInfo(metaInfos: List<MetaInfo>?) {
        metadataWork.clear()
        val context = metadataText.context
        val settingKey = context.getString(R.string.show_meta_info_key)
        if (metaInfos.isNullOrEmpty() ||
            !SettingsPreferences.get(context).getBoolean(settingKey, true)
        ) {
            metadataText.visibility = View.GONE
        } else {
            TextLinkifier.fromHtml(
                metadataText,
                ExtractorHelper.getMetaInfoHtml(metaInfos),
                Html.FROM_HTML_SEPARATOR_LINE_BREAK_HEADING,
                null,
                null,
                metadataWork,
                TextLinkifier.SET_LINK_MOVEMENT_METHOD
            )
        }
    }

    fun dispose() = metadataWork.dispose()

    fun updateDislikes(count: String) {
        details = details?.copy(dislikes = count)
    }

    fun toggleTitle() {
        if (!hidden) expanded = !expanded
    }

    fun toggleDetails() {
        hidden = !hidden
    }

    fun reset(title: String) {
        this.title = title
        details = null
        loading = true
        hidden = false
        expanded = false
        metadataWork.clear()
        metadataText.text = ""
        metadataText.visibility = View.GONE
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StreamDetailHeaderContent(
    title: String,
    details: StreamDetailMetadata?,
    expanded: Boolean,
    hidden: Boolean,
    onAction: (DetailAction) -> Unit,
    onLongAction: (DetailAction) -> Unit,
    onShowAppendTip: () -> Unit,
    loading: Boolean = false,
    scrollOnlyBelowPlayer: Boolean = false,
    metaInfo: @Composable () -> Unit = {}
) {
    Surface {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    modifier = Modifier.weight(1f)
                        .combinedClickable(
                            enabled = details != null,
                            onClick = { onAction(DetailAction.TOGGLE_TITLE) },
                            onLongClick = { onAction(DetailAction.COPY_TITLE) }
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    maxLines = if (expanded && !hidden) 10 else 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge
                )
                if (details != null) {
                    val showActions = if (scrollOnlyBelowPlayer) hidden else !expanded
                    IconButton(onClick = { onAction(DetailAction.TOGGLE_DETAILS) }) {
                        Icon(
                            painterResource(R.drawable.ic_expand_more),
                            stringResource(
                                if (hidden || !expanded) {
                                    R.string.stream_detail_show_actions
                                } else {
                                    R.string.stream_detail_hide_actions
                                }
                            ),
                            Modifier.graphicsLayer { rotationZ = if (showActions) 0f else 180f }
                        )
                    }
                }
            }
            if (loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (details != null && !hidden) {
                Row(
                    Modifier.fillMaxWidth().combinedClickable(
                        role = Role.Button,
                        onClick = { onAction(DetailAction.OPEN_CHANNEL) },
                        onLongClick = { onAction(DetailAction.OPEN_PARENT_CHANNEL) }
                    ).padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (details.uploaderAvatar.isNotEmpty()) DetailAvatar(details.uploaderAvatar)
                    DetailAvatar(details.avatar)
                    Column {
                        Text(details.channel, style = MaterialTheme.typography.titleSmall)
                        if (details.channelDetail.isNotEmpty()) {
                            Text(details.channelDetail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (details.viewCount.isNotEmpty()) {
                        Text(details.viewCount, style = MaterialTheme.typography.bodySmall)
                    }
                    if (details.likes.isNotEmpty() || details.votesDisabled) {
                        VoteCount(R.drawable.ic_thumb_up, R.string.detail_likes_img_view_description, details.likes)
                    }
                    if (details.dislikes.isNotEmpty() || details.votesDisabled) {
                        VoteCount(R.drawable.ic_thumb_down, R.string.detail_dislikes_img_view_description, details.dislikes)
                    }
                    if (details.votesDisabled) {
                        Text(stringResource(R.string.disabled), style = MaterialTheme.typography.bodySmall)
                    }
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (action in details.actions) {
                        if (action.secondary && !expanded) continue
                        val description = stringResource(action.description)
                        val interaction = remember(action) { MutableInteractionSource() }
                        if (action == DetailAction.AUDIO || action == DetailAction.POPUP) {
                            val appendTip by rememberUpdatedState(onShowAppendTip)
                            LaunchedEffect(interaction) {
                                interaction.interactions.collect { change ->
                                    if (change is PressInteraction.Press) appendTip()
                                }
                            }
                        }
                        Column(
                            Modifier.heightIn(min = 48.dp)
                                .semantics { contentDescription = description }
                                .combinedClickable(
                                    role = Role.Button,
                                    interactionSource = interaction,
                                    indication = LocalIndication.current,
                                    onClick = { onAction(action) },
                                    onLongClick = if (action.longPress) ({ onLongAction(action) }) else null
                                ).padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(painterResource(action.icon), contentDescription = null, Modifier.size(20.dp))
                            Text(stringResource(action.label), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                metaInfo()
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun DetailAvatar(images: List<Image>) {
    if (!ImageStrategy.shouldLoadImages()) return
    AndroidView(
        modifier = Modifier.size(36.dp).clip(CircleShape),
        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        onReset = null,
        onRelease = CoilUtils::dispose,
        update = { view ->
            if (view.tag != images) {
                view.tag = images
                CoilHelper.loadAvatar(view, images)
            }
        }
    )
}

@Composable
private fun VoteCount(icon: Int, label: Int, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(14.dp))
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

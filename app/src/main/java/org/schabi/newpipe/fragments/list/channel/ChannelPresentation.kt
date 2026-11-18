package org.schabi.newpipe.fragments.list.channel

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.function.IntConsumer
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.fragments.list.BrowseArtwork
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.image.ImageStrategy

internal class ChannelPresentation(
    metadata: ComposeView,
    tabs: ComposeView,
    initialTitle: String,
    onSubscribe: Runnable,
    onOpenParent: Runnable,
    onSelectTab: IntConsumer
) {
    var info by mutableStateOf<ChannelInfo?>(null)
    var subscribed by mutableStateOf<Boolean?>(null)
    private var titles by mutableStateOf<List<String>>(emptyList())
    var selected by mutableStateOf(0)

    init {
        metadata.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        metadata.setContent {
            PvcAppTheme {
                ChannelHeader(initialTitle, info, subscribed, onSubscribe::run, onOpenParent::run)
            }
        }
        tabs.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        tabs.setContent {
            PvcAppTheme {
                ChannelTabs(titles, selected, onSelectTab::accept)
            }
        }
    }

    fun setTabs(view: View, titles: List<String>) {
        this.titles = titles
        view.visibility = if (titles.isEmpty()) View.GONE else View.VISIBLE
    }
}

@Composable
internal fun ChannelHeader(
    title: String,
    info: ChannelInfo?,
    subscribed: Boolean?,
    onSubscribe: () -> Unit,
    onOpenParent: () -> Unit
) {
    val context = LocalContext.current
    Surface {
        Column(Modifier.fillMaxWidth()) {
            if (info != null && ImageStrategy.shouldLoadImages() && info.banners.isNotEmpty()) {
                BrowseArtwork(info.banners, Modifier.fillMaxWidth().height(72.dp), banner = true)
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BrowseArtwork(info?.avatars.orEmpty(), Modifier.size(56.dp).clip(CircleShape))
                    Column(Modifier.weight(1f)) {
                        Text(
                            info?.name ?: title,
                            Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge
                        )
                        if (info != null) {
                            Text(
                                if (info.subscriberCount >= 0) {
                                    Localization.shortSubscriberCount(context, info.subscriberCount)
                                } else {
                                    stringResource(R.string.subscribers_count_not_available)
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                if (info != null && !info.parentChannelName.isNullOrEmpty()) {
                    Row(
                        Modifier
                            .clickable(
                                enabled = !info.parentChannelUrl.isNullOrEmpty(),
                                role = Role.Button,
                                onClick = onOpenParent
                            )
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BrowseArtwork(info.parentChannelAvatars, Modifier.size(24.dp).clip(CircleShape))
                        Text(
                            stringResource(R.string.channel_created_by, info.parentChannelName),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                when (subscribed) {
                    true -> OutlinedButton(onClick = onSubscribe, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.subscribed_button_title))
                    }

                    false -> Button(onClick = onSubscribe, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.subscribe_button_title))
                    }

                    null -> Unit
                }
            }
        }
    }
}

@Composable
internal fun ChannelTabs(titles: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    if (titles.isEmpty()) return
    val index = selected.coerceIn(titles.indices)
    ScrollableTabRow(selectedTabIndex = index, edgePadding = 12.dp) {
        titles.forEachIndexed { position, title ->
            Tab(
                selected = index == position,
                onClick = { onSelect(position) },
                text = { Text(title) }
            )
        }
    }
}

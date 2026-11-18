package org.schabi.newpipe.fragments.detail

import android.os.Bundle
import android.text.Html
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.reactivex.rxjava3.disposables.CompositeDisposable
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamExtractor.NO_AGE_LIMIT
import org.schabi.newpipe.extractor.stream.StreamExtractor.Privacy
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.external_communication.ShareUtils
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.text.TextLinkifier
import org.schabi.newpipe.views.NewPipeTextView

class DescriptionFragment() : BaseFragment() {
    private var streamInfo: StreamInfo? = null
    private var nestedScrolling by mutableStateOf(true)

    constructor(streamInfo: StreamInfo) : this() {
        this.streamInfo = streamInfo
    }

    override fun saveFragmentState(state: Bundle) {
        super.saveFragmentState(state)
        state.putSerializable(INFO_KEY, streamInfo)
    }

    @Suppress("DEPRECATION")
    override fun restoreFragmentState(state: Bundle) {
        super.restoreFragmentState(state)
        streamInfo = state.getSerializable(INFO_KEY) as? StreamInfo
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = ComposeView(inflater.context).apply {
        id = R.id.scroll_view
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            PvcAppTheme {
                val info = streamInfo ?: return@PvcAppTheme
                val connection = rememberNestedScrollInteropConnection()
                StreamDescription(
                    info,
                    modifier = if (nestedScrolling) Modifier.nestedScroll(connection) else Modifier,
                    onTagClick = { tag ->
                        parentFragment?.parentFragmentManager?.let { manager ->
                            NavigationHelper.openSearchFragment(manager, info.serviceId, tag)
                        }
                    }
                )
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val sizer = PagerContentSizer()
        val pager = DetailPagerViewModel.of(this)
        pager.pagerContentHeight.observe(viewLifecycleOwner) { height ->
            if (PagerScrollPolicy.scrollsBelowPlayer(
                    DeviceUtils.isLandscape(requireContext()),
                    pager.scrollOnlyBelowPlayer.value == true
                )
            ) {
                sizer.onContentHeight(view, height.coerceAtLeast(1))
            }
        }
        pager.scrollOnlyBelowPlayer.observe(viewLifecycleOwner) { scrollOnly ->
            val landscape = DeviceUtils.isLandscape(requireContext())
            nestedScrolling = !PagerScrollPolicy.scrollsBelowPlayer(landscape, scrollOnly)
            sizer.onScrollMode(view, landscape, scrollOnly)
        }
    }

    private companion object {
        const val INFO_KEY = "streamInfoorg.schabi.newpipe.fragments.detail.DescriptionFragment\$\$StateSaver"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StreamDescription(
    info: StreamInfo,
    modifier: Modifier = Modifier,
    onTagClick: (String) -> Unit
) {
    val context = LocalContext.current
    var selectable by rememberSaveable { mutableStateOf(false) }
    val description = info.description
    val hasDescription = description != null && description.content.isNotEmpty() &&
        description != Description.EMPTY_DESCRIPTION
    Surface {
        Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val uploadDate = info.uploadDate
                if (uploadDate != null) {
                    Text(
                        Localization.localizeUploadDate(context, uploadDate.offsetDateTime()),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                if (hasDescription) {
                    IconButton(onClick = { selectable = !selectable }) {
                        Icon(
                            painterResource(if (selectable) R.drawable.ic_close else R.drawable.ic_select_all),
                            stringResource(
                                if (selectable) R.string.description_select_disable else R.string.description_select_enable
                            )
                        )
                    }
                }
            }
            if (hasDescription && description != null) {
                if (selectable) Text(stringResource(R.string.description_select_note))
                DescriptionRichText(description, info, selectable)
            }

            Metadata(R.string.metadata_category, info.category)
            Metadata(R.string.metadata_licence, info.licence)
            val privacy = when (info.privacy) {
                Privacy.PUBLIC -> R.string.metadata_privacy_public
                Privacy.UNLISTED -> R.string.metadata_privacy_unlisted
                Privacy.PRIVATE -> R.string.metadata_privacy_private
                Privacy.INTERNAL -> R.string.metadata_privacy_internal
                else -> null
            }
            if (privacy != null) Metadata(R.string.metadata_privacy, stringResource(privacy))
            if (info.ageLimit != NO_AGE_LIMIT) Metadata(R.string.metadata_age_limit, info.ageLimit.toString())
            Metadata(R.string.metadata_language, info.languageInfo?.getDisplayLanguage(Localization.getAppLocale()))
            Metadata(R.string.metadata_support, info.supportInfo, link = true)
            Metadata(R.string.metadata_host, info.host, link = true)
            ImageMetadata(R.string.metadata_thumbnails, info.thumbnails)
            ImageMetadata(R.string.metadata_uploader_avatars, info.uploaderAvatars)
            ImageMetadata(R.string.metadata_subchannel_avatars, info.subChannelAvatars)

            if (info.tags.isNotEmpty()) {
                Text(stringResource(R.string.metadata_tags), style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (tag in info.tags.sortedWith(String.CASE_INSENSITIVE_ORDER)) {
                        Surface(shape = AssistChipDefaults.shape, color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(
                                tag,
                                Modifier.combinedClickable(
                                    role = Role.Button,
                                    onClick = { onTagClick(tag) },
                                    onLongClick = { ShareUtils.copyToClipboard(context, tag) }
                                ).padding(horizontal = 12.dp, vertical = 14.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Metadata(label: Int, value: String?, link: Boolean = false) {
    if (value.isNullOrBlank()) return
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(label),
            Modifier.combinedClickable(
                onClick = {},
                onLongClick = { ShareUtils.copyToClipboard(context, value) }
            ),
            style = MaterialTheme.typography.titleSmall
        )
        if (link) {
            DescriptionRichText(remember(value) { Description(value, Description.PLAIN_TEXT) }, null)
        } else {
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DescriptionRichText(description: Description, info: StreamInfo?, selectable: Boolean = false) {
    val color = MaterialTheme.colorScheme.onSurface.toArgb()
    val linkColor = MaterialTheme.colorScheme.primary.toArgb()
    val bodySize = MaterialTheme.typography.bodyMedium.fontSize.value
    val disposables = remember { CompositeDisposable() }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { NewPipeTextView(it) },
        onReset = null,
        onRelease = { disposables.clear() },
        update = { text ->
            text.setTextColor(color)
            text.setLinkTextColor(linkColor)
            text.textSize = bodySize
            val binding = description to selectable
            if (text.tag != binding) {
                text.tag = binding
                disposables.clear()
                text.setTextIsSelectable(selectable)
                TextLinkifier.fromDescription(
                    text,
                    description,
                    Html.FROM_HTML_MODE_LEGACY,
                    info?.service,
                    info?.url,
                    disposables,
                    if (selectable) null else TextLinkifier.SET_LINK_MOVEMENT_METHOD
                )
            }
        }
    )
}

@Composable
private fun ImageMetadata(label: Int, images: List<Image>) {
    val preferred = ImageStrategy.choosePreferredImage(images) ?: return
    val context = LocalContext.current
    val color = MaterialTheme.colorScheme.primary
    val unknown = stringResource(R.string.question_mark)
    val low = stringResource(R.string.image_quality_low)
    val medium = stringResource(R.string.image_quality_medium)
    val high = stringResource(R.string.image_quality_high)
    val links = buildAnnotatedString {
        images.forEachIndexed { index, image ->
            if (index > 0) append(", ")
            val resolution = if (image.width >= 0 || image.height >= 0) {
                "${image.width.takeIf { it >= 0 } ?: unknown}x${image.height.takeIf { it >= 0 } ?: unknown}"
            } else {
                when (image.estimatedResolutionLevel) {
                    Image.ResolutionLevel.LOW -> low
                    Image.ResolutionLevel.MEDIUM -> medium
                    Image.ResolutionLevel.HIGH -> high
                    else -> "${unknown}x$unknown"
                }
            }
            withLink(
                LinkAnnotation.Clickable(
                    tag = image.url,
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = color,
                            fontWeight = if (image.url == preferred) FontWeight.Bold else FontWeight.Normal,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                ) { ShareUtils.openUrlInBrowser(context, image.url) }
            ) { append(resolution) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
        Text(links, style = MaterialTheme.typography.bodyMedium)
    }
}

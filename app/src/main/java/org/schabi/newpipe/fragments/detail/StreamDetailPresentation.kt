package org.schabi.newpipe.fragments.detail

import android.content.Context
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.external_communication.KoreUtils

internal fun streamDetailMetadata(
    context: Context,
    info: StreamInfo,
    canPlayAudio: Boolean,
    canPlayVideo: Boolean,
    debug: Boolean
): StreamDetailMetadata {
    val hasSubChannel = !info.subChannelName.isNullOrEmpty()
    val byline = buildList {
        if (hasSubChannel && !info.uploaderName.isNullOrEmpty()) {
            add(context.getString(R.string.video_detail_by, info.uploaderName))
        }
        if (info.uploaderSubscriberCount >= 0) {
            add(Localization.shortSubscriberCount(context, info.uploaderSubscriberCount))
        }
    }.joinToString(Localization.DOT_SEPARATOR)
    val views = if (info.viewCount < 0) {
        ""
    } else {
        when (info.streamType) {
            StreamType.AUDIO_LIVE_STREAM -> Localization.listeningCount(context, info.viewCount)
            StreamType.LIVE_STREAM -> Localization.localizeWatchingCount(context, info.viewCount)
            else -> Localization.localizeViewCount(context, info.viewCount)
        }
    }
    val actions = buildList {
        add(DetailAction.PLAYLIST)
        if (canPlayAudio) add(DetailAction.AUDIO)
        if (canPlayVideo) add(DetailAction.POPUP)
        if (!StreamTypeUtil.isLiveStream(info.streamType)) add(DetailAction.DOWNLOAD)
        add(DetailAction.SHARE)
        add(DetailAction.BROWSER)
        if (KoreUtils.shouldShowPlayWithKodi(context, info.serviceId)) add(DetailAction.KODI)
        if (debug && SettingsPreferences.get(context).getBoolean(context.getString(R.string.show_crash_the_player_key), false)) {
            add(DetailAction.CRASH)
        }
    }
    return StreamDetailMetadata(
        channel = (if (hasSubChannel) info.subChannelName else info.uploaderName).orEmpty(),
        channelDetail = byline,
        avatar = if (hasSubChannel) info.subChannelAvatars else info.uploaderAvatars,
        uploaderAvatar = if (hasSubChannel) info.uploaderAvatars else emptyList(),
        viewCount = views,
        likes = if (info.likeCount >= 0) Localization.shortCount(context, info.likeCount) else "",
        dislikes = if (info.dislikeCount >= 0) Localization.shortCount(context, info.dislikeCount) else "",
        votesDisabled = info.likeCount == -1L && info.dislikeCount == -1L,
        actions = actions
    )
}

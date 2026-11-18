package org.schabi.newpipe.navigation

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.StreamingService.LinkType
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.util.KEY_LINK_TYPE
import org.schabi.newpipe.util.KEY_OPEN_SEARCH
import org.schabi.newpipe.util.KEY_SEARCH_STRING
import org.schabi.newpipe.util.KEY_SERVICE_ID
import org.schabi.newpipe.util.KEY_TITLE
import org.schabi.newpipe.util.KEY_URL
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.urlfinder.UrlFinder

/** Reads existing intent keys and keeps writing them for notification and player compatibility. */
object BrowseIntents {
    private const val OPEN_SEARCH = "org.schabi.newpipe.action.OPEN_SEARCH"
    private const val OPEN_FEED = "org.schabi.newpipe.action.OPEN_FEED"
    private const val OPEN_DOWNLOADS = "org.schabi.newpipe.action.OPEN_DOWNLOADS"

    @JvmStatic
    @Throws(ExtractionException::class)
    fun resolveLink(url: String): BrowseDestination.Link = resolveLink(NewPipe.getServiceByUrl(url), url)

    @JvmStatic
    @Throws(ExtractionException::class)
    fun resolveLink(service: StreamingService, url: String): BrowseDestination.Link =
        link(service.getLinkTypeByUrl(url), service.serviceId, url, "")
            ?: throw ExtractionException("Url not known to service. service=$service url=$url")

    @JvmStatic
    fun incomingUrl(intent: Intent): String? =
        intent.dataString ?: incomingText(intent)?.let(UrlFinder::firstUrlFromInput)

    @JvmStatic
    fun incomingText(intent: Intent): String? =
        intent.getStringExtra(Intent.EXTRA_TEXT) ?: if (intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            intent.getStringExtra(SearchManager.QUERY)
        } else {
            null
        }

    @JvmStatic
    fun decode(context: Context, intent: Intent): BrowseDestination {
        val serviceId = intent.getIntExtra(KEY_SERVICE_ID, 0)
        if (intent.hasExtra(KEY_LINK_TYPE)) {
            val type = intent.getSerializableExtra(KEY_LINK_TYPE, LinkType::class.java)
            val url = intent.getStringExtra(KEY_URL)
            val title = intent.getStringExtra(KEY_TITLE).orEmpty()
            return if (type != null && !url.isNullOrBlank()) {
                link(type, serviceId, url, title) ?: BrowseDestination.Home
            } else {
                BrowseDestination.Home
            }
        }
        if (intent.hasExtra(KEY_OPEN_SEARCH)) {
            return BrowseDestination.Search(
                ServiceHelper.existingOrSelected(context, serviceId),
                intent.getStringExtra(KEY_SEARCH_STRING).orEmpty(),
            )
        }
        return when (intent.action) {
            OPEN_SEARCH -> BrowseDestination.Search(ServiceHelper.getSelectedServiceId(context), "")
            OPEN_FEED -> BrowseDestination.Feed(FeedGroupEntity.GROUP_ALL_ID, null)
            OPEN_DOWNLOADS -> BrowseDestination.Downloads
            else -> BrowseDestination.Home
        }
    }

    @JvmStatic
    fun searchIntent(context: Context, serviceId: Int, query: String?): Intent =
        Intent(context, MainActivity::class.java)
            .putExtra(KEY_SERVICE_ID, serviceId)
            .putExtra(KEY_SEARCH_STRING, query)
            .putExtra(KEY_OPEN_SEARCH, true)

    @JvmStatic
    fun isRootShortcut(intent: Intent): Boolean =
        intent.action == OPEN_SEARCH || intent.action == OPEN_FEED

    @JvmStatic
    fun shortcutSearchIntent(context: Context): Intent =
        Intent(OPEN_SEARCH, null, context, MainActivity::class.java)

    @JvmStatic
    fun feedIntent(context: Context): Intent = Intent(OPEN_FEED, null, context, MainActivity::class.java)

    @JvmStatic
    fun downloadsIntent(context: Context): Intent =
        Intent(OPEN_DOWNLOADS, null, context, MainActivity::class.java)

    @JvmStatic
    fun linkIntent(context: Context, destination: BrowseDestination.Link): Intent {
        return Intent(context, MainActivity::class.java)
            .putExtra(KEY_SERVICE_ID, destination.serviceId)
            .putExtra(KEY_URL, destination.url)
            .putExtra(KEY_TITLE, destination.title)
            .putExtra(KEY_LINK_TYPE, linkType(destination))
    }

    @JvmStatic
    fun linkType(destination: BrowseDestination.Link): LinkType = when (destination) {
        is BrowseDestination.Channel -> LinkType.CHANNEL
        is BrowseDestination.RemotePlaylist -> LinkType.PLAYLIST
        is BrowseDestination.Stream -> LinkType.STREAM
    }

    private fun link(type: LinkType, serviceId: Int, url: String, title: String): BrowseDestination.Link? =
        when (type) {
            LinkType.CHANNEL -> BrowseDestination.Channel(serviceId, url, title)
            LinkType.PLAYLIST -> BrowseDestination.RemotePlaylist(serviceId, url, title)
            LinkType.STREAM -> BrowseDestination.Stream(serviceId, url, title)
            LinkType.NONE -> null
        }
}

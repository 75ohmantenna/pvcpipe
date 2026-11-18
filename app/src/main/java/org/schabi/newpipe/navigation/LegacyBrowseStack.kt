/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.navigation

import android.os.Bundle
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.fragments.MainFragment
import org.schabi.newpipe.fragments.list.channel.ChannelFragment
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment
import org.schabi.newpipe.fragments.list.kiosk.KioskFragment
import org.schabi.newpipe.fragments.list.playlist.PlaylistFragment
import org.schabi.newpipe.fragments.list.search.SearchFragment
import org.schabi.newpipe.local.bookmark.BookmarkFragment
import org.schabi.newpipe.local.feed.FeedFragment
import org.schabi.newpipe.local.history.StatisticsPlaylistFragment
import org.schabi.newpipe.local.playlist.LocalPlaylistFragment
import org.schabi.newpipe.local.subscription.SubscriptionFragment
import org.schabi.newpipe.local.subscription.SubscriptionsImportFragment
import org.schabi.newpipe.util.StateSaver

internal data class LegacyBrowseEntry(
    val route: BrowseDestination?,
    val fragment: Fragment
)

/** Reads the old replace transactions in reverse and transfers each supported fragment snapshot. */
internal fun adoptLegacyBrowseStack(
    manager: FragmentManager,
    classLoader: ClassLoader,
    adopt: (List<LegacyBrowseEntry>) -> Unit
) {
    val entries = mutableListOf<LegacyBrowseEntry>()
    val visited = mutableSetOf<Fragment>()
    StateSaver.transferFragmentState {
        while (manager.backStackEntryCount > 0) {
            val source = manager.findFragmentById(R.id.fragment_holder)
            if (source != null && !source.isDetached && visited.add(source)) {
                val route = source.legacyBrowseRoute()
                val serviceId = when (route) {
                    is BrowseDestination.Link -> route.serviceId
                    is BrowseDestination.Kiosk -> route.serviceId
                    is BrowseDestination.Search -> route.serviceId
                    is BrowseDestination.ImportSubscriptions -> route.serviceId
                    else -> null
                }
                val target = when {
                    serviceId != null && NewPipe.getServices().none { it.serviceId == serviceId } ->
                        UnavailableServiceFragment.forService(serviceId)

                    route != null || source is CommentRepliesFragment -> {
                        val savedState = manager.saveFragmentInstanceState(source)
                        manager.fragmentFactory.instantiate(classLoader, source.javaClass.name).apply {
                            arguments = source.arguments
                            setInitialSavedState(savedState)
                        }
                    }

                    else -> null
                }
                if (target != null) {
                    entries.add(LegacyBrowseEntry(route, target))
                }
            }
            if (!manager.popBackStackImmediate()) {
                break
            }
        }
        adopt(entries.asReversed())
    }
}

private fun Fragment.legacyBrowseRoute(): BrowseDestination? {
    val fields = (this as? BaseFragment)?.legacyBrowseArguments ?: Bundle.EMPTY
    return when (this) {
        is MainFragment -> BrowseDestination.Home

        is SearchFragment -> BrowseDestination.Search(
            fields.getInt("serviceId$SEARCH_STATE"),
            fields.getString("searchString$SEARCH_STATE").orEmpty()
        )

        is FeedFragment -> BrowseDestination.Feed(
            arguments?.getLong(FeedFragment.KEY_GROUP_ID, FeedGroupEntity.GROUP_ALL_ID)
                ?: FeedGroupEntity.GROUP_ALL_ID,
            arguments?.getString(FeedFragment.KEY_GROUP_NAME)
        )

        is BookmarkFragment -> BrowseDestination.Library

        is StatisticsPlaylistFragment -> BrowseDestination.History

        is SubscriptionFragment -> BrowseDestination.Subscriptions

        is SubscriptionsImportFragment -> BrowseDestination.ImportSubscriptions(legacyServiceId)

        is LocalPlaylistFragment -> fields.takeIf { it.containsKey("playlistId$LOCAL_PLAYLIST_STATE") }
            ?.let {
                BrowseDestination.LocalPlaylist(
                    it.getLong("playlistId$LOCAL_PLAYLIST_STATE"),
                    it.getString("name$LOCAL_PLAYLIST_STATE")
                )
            }

        is KioskFragment -> fields.getString("kioskId$KIOSK_STATE")?.let {
            BrowseDestination.Kiosk(fields.getInt("serviceId$LIST_INFO_STATE"), it)
        }

        is ChannelFragment -> fields.getString("url$CHANNEL_STATE")?.let {
            BrowseDestination.Channel(
                fields.getInt("serviceId$CHANNEL_STATE"),
                it,
                fields.getString("name$CHANNEL_STATE").orEmpty()
            )
        }

        is PlaylistFragment -> fields.getString("url$LIST_INFO_STATE")?.let {
            BrowseDestination.RemotePlaylist(
                fields.getInt("serviceId$LIST_INFO_STATE"),
                it,
                fields.getString("name$LIST_INFO_STATE").orEmpty()
            )
        }

        else -> null
    }
}

private const val SEARCH_STATE =
    "org.schabi.newpipe.fragments.list.search.SearchFragment\$\$StateSaver"
private const val LOCAL_PLAYLIST_STATE =
    "org.schabi.newpipe.local.playlist.LocalPlaylistFragment\$\$StateSaver"
private const val LIST_INFO_STATE =
    "org.schabi.newpipe.fragments.list.BaseListInfoFragment\$\$StateSaver"
private const val KIOSK_STATE =
    "org.schabi.newpipe.fragments.list.kiosk.KioskFragment\$\$StateSaver"
private const val CHANNEL_STATE =
    "org.schabi.newpipe.fragments.list.channel.ChannelFragment\$\$StateSaver"

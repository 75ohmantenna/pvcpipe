package org.schabi.newpipe.navigation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Stable arguments shared by intent decoding and the activity navigation graph. */
sealed interface BrowseDestination {
    @Serializable
    @SerialName("browse.home")
    data object Home : BrowseDestination

    @Serializable
    @SerialName("browse.library")
    data object Library : BrowseDestination

    @Serializable
    @SerialName("browse.subscriptions")
    data object Subscriptions : BrowseDestination

    @Serializable
    @SerialName("browse.bookmarks")
    data object Bookmarks : BrowseDestination

    @Serializable
    @SerialName("browse.history")
    data object History : BrowseDestination

    @Serializable
    @SerialName("browse.downloads")
    data object Downloads : BrowseDestination

    @Serializable
    @SerialName("browse.search")
    data class Search(val serviceId: Int, val query: String) : BrowseDestination

    @Serializable
    @SerialName("browse.feed")
    data class Feed(val groupId: Long, val name: String?) : BrowseDestination

    @Serializable
    @SerialName("browse.kiosk")
    data class Kiosk(val serviceId: Int, val kioskId: String) : BrowseDestination

    @Serializable
    @SerialName("browse.localPlaylist")
    data class LocalPlaylist(val playlistId: Long, val name: String?) : BrowseDestination

    @Serializable
    @SerialName("browse.importSubscriptions")
    data class ImportSubscriptions(val serviceId: Int) : BrowseDestination

    sealed interface Link : BrowseDestination {
        val serviceId: Int
        val url: String
        val title: String
    }

    @Serializable
    @SerialName("browse.channel")
    data class Channel(
        override val serviceId: Int,
        override val url: String,
        override val title: String
    ) : Link

    @Serializable
    @SerialName("browse.remotePlaylist")
    data class RemotePlaylist(
        override val serviceId: Int,
        override val url: String,
        override val title: String
    ) : Link

    @Serializable
    @SerialName("browse.stream")
    data class Stream(
        override val serviceId: Int,
        override val url: String,
        override val title: String
    ) : Link
}

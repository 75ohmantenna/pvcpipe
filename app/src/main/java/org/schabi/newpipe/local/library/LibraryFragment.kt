/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.library

import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Completable
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.MainActivity
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.playlist.PlaylistLocalItem
import org.schabi.newpipe.database.playlist.PlaylistMetadataEntry
import org.schabi.newpipe.database.playlist.PlaylistStreamEntry
import org.schabi.newpipe.database.playlist.model.PlaylistRemoteEntity
import org.schabi.newpipe.database.stream.StreamStatisticsEntry
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.fragments.BackPressable
import org.schabi.newpipe.info_list.dialog.InfoItemDialog
import org.schabi.newpipe.info_list.dialog.StreamDialogDefaultEntry
import org.schabi.newpipe.local.bookmark.BookmarkSaveManager
import org.schabi.newpipe.local.bookmark.MergedPlaylistManager
import org.schabi.newpipe.local.history.HistoryRecordManager
import org.schabi.newpipe.local.playlist.LocalPlaylistManager
import org.schabi.newpipe.local.playlist.PlayListShareMode
import org.schabi.newpipe.local.playlist.export
import org.schabi.newpipe.player.PlayerType
import org.schabi.newpipe.player.playqueue.SinglePlayQueue
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.DependentPreferenceHelper
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.ThemeHelper
import org.schabi.newpipe.util.external_communication.ShareUtils

class LibraryFragment : BaseFragment(), BackPressable {
    private val database by lazy { NewPipeDatabase.getInstance(requireContext()) }
    private val playlistManager by lazy { LocalPlaylistManager(database) }
    private val bookmarkManager by lazy { BookmarkSaveManager(database) }
    private val historyManager by lazy { HistoryRecordManager(requireContext().applicationContext) }
    private val playlistId get() = arguments?.takeIf { it.containsKey(PLAYLIST_ID) }?.getLong(PLAYLIST_ID)
    private val initialTitle get() = arguments?.getString(PLAYLIST_TITLE).orEmpty()
    private val isHistory get() = arguments?.getBoolean(HISTORY) == true

    private var selectedPlaylistId by mutableStateOf<Long?>(null)
    private var currentPlaylistTitle: String? = null
    private val serviceAccents = mutableMapOf<Int, Color>()
    private var busy by mutableStateOf(false)
    private var writeFailed by mutableStateOf(false)

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View = ComposeView(requireContext()).apply {
        id = R.id.library_compose
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            PvcAppTheme {
                val id = playlistId
                when {
                    id != null -> Editor(id, initialTitle)
                    isHistory -> History()
                    else -> Playlists()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        serviceAccents.clear()
        setTitle(
            when {
                playlistId != null -> currentPlaylistTitle ?: initialTitle
                isHistory -> getString(R.string.enable_watch_history_title)
                else -> getString(R.string.browse_library)
            }
        )
    }

    override fun saveFragmentState(state: Bundle) {
        super.saveFragmentState(state)
        selectedPlaylistId?.let { state.putLong(SELECTED_PLAYLIST, it) }
    }

    override fun restoreFragmentState(state: Bundle) {
        super.restoreFragmentState(state)
        selectedPlaylistId = state.takeIf { it.containsKey(SELECTED_PLAYLIST) }?.getLong(SELECTED_PLAYLIST)
    }

    override fun onBackPressed(): Boolean {
        if (selectedPlaylistId == null) return false
        selectedPlaylistId = null
        return true
    }

    @Composable
    private fun Playlists() {
        var retry by remember { mutableStateOf(0) }
        val data by read(retry) {
            combine(
                database.playlistStreamDAO().observePlaylistMetadata(),
                database.playlistRemoteDAO().observePlaylists(),
                MergedPlaylistManager::merge
            )
        }
        val choices = (data as? LibraryData.Ready)?.value.orEmpty()
        val playlist = choices.filterIsInstance<PlaylistMetadataEntry>().firstOrNull { it.uid == selectedPlaylistId }
        val hinge = (activity as? MainActivity)?.libraryHinge?.collectAsState()?.value
        LibraryLayout(
            showDetail = playlist != null,
            windowHinge = hinge,
            primary = { expanded ->
                LibraryList(
                    title = stringResource(R.string.tab_bookmarks),
                    data = data.transform { rows ->
                        rows.mapIndexed { position, item ->
                            val remote = item as? PlaylistRemoteEntity
                            val local = item as? PlaylistMetadataEntry
                            val title = displayName(item.orderingName)
                            val open: () -> Unit = {
                                when (item) {
                                    is PlaylistMetadataEntry -> if (expanded && !useAsFrontPage) {
                                        selectedPlaylistId = item.uid
                                    } else {
                                        NavigationHelper.openLocalPlaylistFragment(fm, item.uid, title)
                                    }

                                    is PlaylistRemoteEntity -> item.url?.let {
                                        NavigationHelper.openPlaylistFragment(fm, item.serviceId, it, title)
                                    }

                                    else -> Unit
                                }
                            }
                            LibraryRow(
                                key = "${item.localItemType}-${item.uid}",
                                title = title,
                                detail = (local?.streamCount ?: remote?.streamCount)?.let {
                                    Localization.localizeStreamCount(requireContext(), it)
                                }.orEmpty(),
                                source = remote?.let { serviceName(it.serviceId) }
                                    ?: getString(R.string.library_local_playlist),
                                thumbnailUrl = item.thumbnailUrl,
                                playlist = true,
                                selected = local?.takeIf { expanded && !useAsFrontPage }?.let { it.uid == selectedPlaylistId },
                                open = open.takeIf {
                                    remote == null ||
                                        (!remote.url.isNullOrBlank() && ServiceHelper.hasService(remote.serviceId))
                                },
                                actions = bookmarkActions(rows, position, item),
                                sourceAccent = remote?.let { serviceAccent(it.serviceId) }
                            )
                        }
                    },
                    empty = R.string.no_playlist_bookmarked_yet,
                    retry = { retry++ },
                    filter = true,
                    primaryActions = listOf(
                        LibraryAction(R.string.enable_watch_history_title) { NavigationHelper.openStatisticFragment(fm) },
                        LibraryAction(R.string.downloads) { NavigationHelper.openDownloads(requireActivity()) }
                    ),
                    busy = busy,
                    writeFailed = writeFailed,
                    paneTag = "library_bookmarks"
                )
            }
        ) {
            if (playlist != null) {
                key(playlist.uid) {
                    Editor(playlist.uid, displayName(playlist.orderingName), closeDetail = { selectedPlaylistId = null })
                }
            }
        }
    }

    private fun bookmarkActions(rows: List<PlaylistLocalItem>, position: Int, item: PlaylistLocalItem) = buildList {
        if (item is PlaylistMetadataEntry) {
            add(LibraryAction(R.string.rename_playlist) { rename(item.uid, displayName(item.orderingName)) })
            if (item.isThumbnailPermanent == true) {
                add(
                    LibraryAction(R.string.unset_playlist_thumbnail) {
                        write(playlistManager.useAutomaticThumbnail(item.uid))
                    }
                )
            }
        }
        val remote = item is PlaylistRemoteEntity
        val deleteLabel = if (remote) R.string.unbookmark_playlist else R.string.delete
        val deletePrompt = if (remote) R.string.library_unbookmark_prompt else R.string.delete_playlist_prompt
        add(
            LibraryAction(deleteLabel) {
                confirm(deleteLabel, deletePrompt) {
                    write(bookmarkManager.save(emptyList(), listOf(android.util.Pair(item.uid, item.localItemType))))
                }
            }
        )
        if (position > 0) {
            add(
                LibraryAction(R.string.library_move_up) {
                    write(bookmarkManager.move(item, rows[position - 1]))
                }
            )
        }
        if (position < rows.lastIndex) {
            add(
                LibraryAction(R.string.library_move_down) {
                    write(bookmarkManager.move(item, rows[position + 1]))
                }
            )
        }
    }

    @Composable
    private fun Editor(id: Long, fallbackTitle: String, closeDetail: (() -> Unit)? = null) {
        var retry by remember { mutableStateOf(0) }
        val data by read(retry) {
            combine(
                database.playlistStreamDAO().observePlaylistMetadata(),
                database.playlistStreamDAO().observeOrderedStreams(id)
            ) { metadata, streams ->
                metadata.firstOrNull { it.uid == id } to streams
            }
        }
        val ready = (data as? LibraryData.Ready)?.value
        val metadata = ready?.first
        val title = metadata?.orderingName?.let(::displayName) ?: fallbackTitle
        if (closeDetail == null) {
            LaunchedEffect(title) {
                currentPlaylistTitle = title
                setTitle(title)
            }
        }
        val streams = ready?.second.orEmpty()
        val headerActions = if (metadata == null) {
            emptyList()
        } else {
            buildList {
                add(LibraryAction(R.string.rename_playlist) { rename(id, title) })
                add(
                    LibraryAction(R.string.delete) {
                        confirm(R.string.delete, R.string.delete_playlist_prompt) {
                            write(bookmarkManager.save(emptyList(), listOf(android.util.Pair(id, metadata.localItemType))))
                        }
                    }
                )
                if (metadata.isThumbnailPermanent == true) {
                    add(LibraryAction(R.string.unset_playlist_thumbnail) { write(playlistManager.useAutomaticThumbnail(id)) })
                }
                if (streams.isNotEmpty()) {
                    addAll(playActions { streams.map(PlaylistStreamEntry::toStreamInfoItem) })
                    add(LibraryAction(R.string.share_playlist) { share(title, streams) })
                    add(
                        LibraryAction(R.string.remove_duplicates) {
                            confirm(R.string.remove_duplicates_title, R.string.remove_duplicates_message) {
                                write(playlistManager.removeStreams(id, LocalPlaylistManager.Removal.DUPLICATES).ignoreElement())
                            }
                        }
                    )
                    add(LibraryAction(R.string.remove_watched) { removeWatched(id) })
                }
            }
        }
        LibraryList(
            title = title,
            summary = if (metadata != null) {
                Localization.concatenateStrings(
                    Localization.localizeStreamCount(requireContext(), streams.size.toLong()),
                    Localization.getDurationString(streams.sumOf { it.streamEntity.duration.coerceAtLeast(0) }, true, true)
                )
            } else {
                null
            },
            data = data.transform { (playlist, items) ->
                if (playlist == null) {
                    emptyList()
                } else {
                    items.mapIndexed { position, entry ->
                        streamRow(entry.joinIndex.toString(), entry.streamEntity, entry.progressMillis).copy(
                            actions = buildList {
                                add(
                                    LibraryAction(R.string.library_stream_actions) {
                                        showStreamMenu(entry.toStreamInfoItem()) {
                                            addAllEntries(StreamDialogDefaultEntry.SET_AS_PLAYLIST_THUMBNAIL, StreamDialogDefaultEntry.DELETE)
                                            setAction(StreamDialogDefaultEntry.SET_AS_PLAYLIST_THUMBNAIL) { _, _ ->
                                                write(playlistManager.changePlaylistThumbnail(id, entry.streamId, true).ignoreElement())
                                            }
                                            setAction(StreamDialogDefaultEntry.DELETE) { _, _ ->
                                                write(playlistManager.editOccurrence(id, items, position, null))
                                            }
                                            setAction(StreamDialogDefaultEntry.START_HERE_ON_BACKGROUND) { _, _ ->
                                                playBackground(items.map(PlaylistStreamEntry::toStreamInfoItem), position)
                                            }
                                        }
                                    }
                                )
                                if (position > 0) {
                                    add(
                                        LibraryAction(R.string.library_move_up) {
                                            write(playlistManager.editOccurrence(id, items, position, position - 1))
                                        }
                                    )
                                }
                                if (position < items.lastIndex) {
                                    add(
                                        LibraryAction(R.string.library_move_down) {
                                            write(playlistManager.editOccurrence(id, items, position, position + 1))
                                        }
                                    )
                                }
                            }
                        )
                    }
                }
            },
            empty = if (metadata == null) R.string.library_playlist_unavailable else R.string.library_empty_playlist,
            retry = { retry++ },
            filter = streams.isNotEmpty(),
            headerActions = headerActions,
            primaryActions = if (streams.isEmpty()) {
                emptyList()
            } else {
                listOf(LibraryAction(R.string.play_all) { playVideo(streams.map(PlaylistStreamEntry::toStreamInfoItem)) })
            },
            busy = busy,
            writeFailed = writeFailed,
            closeDetail = closeDetail,
            paneTag = "library_playlist_editor"
        )
    }

    @Composable
    private fun History() {
        val preferences = remember { SettingsPreferences.get(requireContext()) }
        val sortKey = stringResource(R.string.library_history_sort_key)
        var mostPlayed by remember { mutableStateOf(preferences.getBoolean(sortKey, false)) }
        var retry by remember { mutableStateOf(0) }
        val data by read(retry) { database.streamHistoryDAO().observeStatistics() }
        val ordered = data.transform { rows ->
            if (mostPlayed) {
                rows.sortedWith(
                    compareByDescending<StreamStatisticsEntry> { it.watchCount }.thenByDescending { it.latestAccessDate }
                )
            } else {
                rows.sortedByDescending { it.latestAccessDate }
            }
        }
        val entries = (ordered as? LibraryData.Ready)?.value.orEmpty()
        val dateFormat = remember {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                .withLocale(Localization.getPreferredLocale(requireContext()))
        }
        LibraryList(
            title = stringResource(R.string.enable_watch_history_title),
            summary = stringResource(if (mostPlayed) R.string.title_most_played else R.string.title_last_played),
            data = ordered.transform { rows ->
                rows.map { item ->
                    streamRow(item.streamId.toString(), item.streamEntity, item.progressMillis).let { row ->
                        row.copy(
                            detail = Localization.concatenateStrings(
                                row.detail,
                                dateFormat.format(item.latestAccessDate),
                                resources.getQuantityString(
                                    R.plurals.library_watch_count,
                                    item.watchCount.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                                    item.watchCount
                                )
                            ),
                            showOptions = {
                                showStreamMenu(item.toStreamInfoItem()) {
                                    addEntry(StreamDialogDefaultEntry.DELETE)
                                    setAction(StreamDialogDefaultEntry.DELETE) { _, _ ->
                                        write(historyManager.deleteStreamHistoryAndState(item.streamId))
                                    }
                                }
                            }
                        )
                    }
                }
            },
            empty = R.string.library_empty_history,
            retry = { retry++ },
            filter = entries.isNotEmpty(),
            headerActions = buildList {
                add(
                    LibraryAction(if (mostPlayed) R.string.title_last_played else R.string.title_most_played) {
                        mostPlayed = !mostPlayed
                        preferences.edit().putBoolean(sortKey, mostPlayed).apply()
                    }
                )
                if (entries.isNotEmpty()) {
                    addAll(playActions { entries.map(StreamStatisticsEntry::toStreamInfoItem) })
                    add(
                        LibraryAction(R.string.library_clear_history) {
                            confirm(R.string.library_clear_history, R.string.delete_view_history_alert) {
                                write(historyManager.clearWatchHistory())
                            }
                        }
                    )
                }
            },
            primaryActions = if (entries.isEmpty()) {
                emptyList()
            } else {
                listOf(LibraryAction(R.string.play_all) { playVideo(entries.map(StreamStatisticsEntry::toStreamInfoItem)) })
            },
            busy = busy,
            writeFailed = writeFailed,
            paneTag = "library_watch_history"
        )
    }

    private fun streamRow(key: String, item: StreamEntity, progress: Long) = LibraryRow(
        key = key,
        title = displayName(item.title),
        detail = if (item.duration > 0) {
            Localization.concatenateStrings(item.uploader, Localization.getDurationString(item.duration))
        } else {
            item.uploader
        },
        source = serviceName(item.serviceId),
        sourceAccent = serviceAccent(item.serviceId),
        thumbnailUrl = item.thumbnailUrl,
        progress = if (item.duration > 0 && DependentPreferenceHelper.getPositionsInListsEnabled(requireContext())) {
            (progress / 1000.0 / item.duration).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        },
        open = if (ServiceHelper.hasService(item.serviceId)) {
            { NavigationHelper.openVideoDetailFragment(requireContext(), fm, item.serviceId, item.url, item.title, null, false) }
        } else {
            null
        }
    )

    private fun showStreamMenu(item: StreamInfoItem, entries: InfoItemDialog.Builder.() -> Unit) {
        try {
            InfoItemDialog.Builder(requireActivity(), requireContext(), this, item)
                .apply(entries).create().show()
        } catch (error: IllegalArgumentException) {
            InfoItemDialog.Builder.reportErrorDuringInitialization(error, item)
        }
    }

    private fun playActions(streams: () -> List<StreamInfoItem>) = listOf(
        LibraryAction(R.string.background_player) { playBackground(streams(), 0, resume = false) },
        LibraryAction(R.string.popup_player) {
            NavigationHelper.playOnPopupPlayer(requireContext(), SinglePlayQueue(streams(), 0), false)
        },
        enqueueAction(R.string.library_enqueue_video, PlayerType.MAIN, streams),
        enqueueAction(R.string.library_enqueue_audio, PlayerType.AUDIO, streams),
        enqueueAction(R.string.library_enqueue_popup, PlayerType.POPUP, streams)
    )

    private fun enqueueAction(
        @StringRes label: Int,
        player: PlayerType,
        streams: () -> List<StreamInfoItem>
    ) = LibraryAction(label) {
        NavigationHelper.enqueueOnPlayer(requireContext(), SinglePlayQueue(streams(), 0), player)
    }

    private fun playVideo(streams: List<StreamInfoItem>) {
        NavigationHelper.playOnMainPlayer(activity, SinglePlayQueue(streams, 0))
    }

    private fun playBackground(streams: List<StreamInfoItem>, position: Int, resume: Boolean = true) {
        NavigationHelper.playOnBackgroundPlayer(requireContext(), SinglePlayQueue(streams, position), resume)
    }

    private fun write(command: Completable) {
        if (busy) return
        val appContext = requireContext().applicationContext
        busy = true
        writeFailed = false
        command.observeOn(AndroidSchedulers.mainThread()).subscribe(
            { busy = false },
            { error ->
                busy = false
                writeFailed = true
                ErrorUtil.reportDetached(
                    appContext,
                    error,
                    if (isHistory) UserAction.DELETE_FROM_HISTORY else UserAction.REQUESTED_BOOKMARK,
                    "Editing library"
                )
            }
        )
    }

    private fun rename(id: Long, currentName: String) {
        val input = EditText(requireContext()).apply {
            setText(currentName)
            setHint(R.string.name)
            setSingleLine()
            selectAll()
        }
        AlertDialog.Builder(requireContext()).setTitle(R.string.rename_playlist)
            .setView(input)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.rename) { _, _ ->
                write(playlistManager.renamePlaylist(id, input.text.toString()).ignoreElement())
            }.show()
    }

    private fun confirm(@StringRes title: Int, @StringRes message: Int, run: () -> Unit) {
        AlertDialog.Builder(requireContext()).setTitle(title).setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ -> run() }
            .show()
    }

    private fun removeWatched(id: Long) {
        val includePartial = CheckBox(requireContext()).apply {
            setText(R.string.remove_watched_popup_partially_watched_streams)
        }
        AlertDialog.Builder(requireContext()).setTitle(R.string.remove_watched_popup_title)
            .setMessage(R.string.remove_watched_popup_warning)
            .setView(includePartial)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.ok) { _, _ ->
                val removal = if (includePartial.isChecked) {
                    LocalPlaylistManager.Removal.WATCHED_AND_PARTIALLY_WATCHED
                } else {
                    LocalPlaylistManager.Removal.WATCHED
                }
                write(playlistManager.removeStreams(id, removal).ignoreElement())
            }.show()
    }

    private fun share(title: String, streams: List<PlaylistStreamEntry>) {
        val context = requireContext()
        val labels = intArrayOf(
            R.string.share_playlist_with_titles,
            R.string.share_playlist_with_list,
            R.string.share_playlist_as_youtube_temporary_playlist
        ).map { context.getString(it) }.toTypedArray()
        val modes = listOf(PlayListShareMode.WITH_TITLES, PlayListShareMode.JUST_URLS, PlayListShareMode.YOUTUBE_TEMP_PLAYLIST)
        AlertDialog.Builder(context).setTitle(R.string.share_playlist)
            .setItems(labels) { _, index ->
                val mode = modes[index]
                val exported = export(mode, streams, context)
                val content = if (mode == PlayListShareMode.WITH_TITLES) {
                    getString(R.string.share_playlist_content_details, title, exported)
                } else {
                    exported
                }
                ShareUtils.shareText(context, title, content)
            }.show()
    }

    private fun displayName(name: String?): String = name?.takeIf(String::isNotBlank) ?: getString(R.string.unknown_content)

    private fun serviceName(id: Int): String = if (ServiceHelper.hasService(id)) {
        ServiceHelper.getNameOfServiceById(id)
    } else {
        getString(R.string.unknown_service)
    }

    private fun serviceAccent(serviceId: Int): Color? {
        if (!ServiceHelper.hasService(serviceId)) return null
        return serviceAccents.getOrPut(serviceId) {
            val context = requireContext()
            val theme = ContextThemeWrapper(context, ThemeHelper.getThemeForService(context, serviceId))
            Color(ThemeHelper.resolveColorFromAttr(theme, androidx.appcompat.R.attr.colorPrimaryDark))
        }
    }

    @Composable
    private fun <T> read(retry: Int, source: () -> Flow<T>): State<LibraryData<T>> {
        val flow = remember(retry) {
            source().map<T, LibraryData<T>> { LibraryData.Ready(it) }.catch { emit(LibraryData.Failed) }
        }
        return flow.collectAsState(initial = LibraryData.Loading)
    }

    private val fm get() = requireNotNull(getFM())

    companion object {
        private const val PLAYLIST_ID = "library.playlistId"
        private const val PLAYLIST_TITLE = "library.playlistTitle"
        private const val HISTORY = "library.history"
        private const val SELECTED_PLAYLIST = "library.selectedPlaylist"

        @JvmStatic
        fun forPlaylist(id: Long, name: String?) = LibraryFragment().apply {
            arguments = bundleOf(PLAYLIST_ID to id, PLAYLIST_TITLE to name)
        }

        @JvmStatic
        fun forHistory() = LibraryFragment().apply { arguments = bundleOf(HISTORY to true) }
    }
}

private inline fun <T, R> LibraryData<T>.transform(convert: (T) -> R): LibraryData<R> = when (this) {
    LibraryData.Loading -> LibraryData.Loading
    LibraryData.Failed -> LibraryData.Failed
    is LibraryData.Ready -> LibraryData.Ready(convert(value))
}

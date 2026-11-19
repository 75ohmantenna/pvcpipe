/*
 * Copyright 2019 Mauricio Colli <mauriciocolli@outlook.com>
 * FeedFragment.kt is part of NewPipe
 *
 * License: GPL-3.0+
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe.local.feed

import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.time.OffsetDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.reactive.asFlow
import org.schabi.newpipe.BaseFragment
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.error.ErrorInfo
import org.schabi.newpipe.error.ErrorUtil
import org.schabi.newpipe.error.UserAction
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty
import org.schabi.newpipe.info_list.dialog.InfoItemDialog
import org.schabi.newpipe.local.feed.service.FeedErrorContext
import org.schabi.newpipe.local.feed.service.FeedEventManager
import org.schabi.newpipe.local.feed.service.FeedEventManager.Event
import org.schabi.newpipe.local.feed.service.FeedLoadState
import org.schabi.newpipe.local.feed.service.FeedRefresh
import org.schabi.newpipe.local.feed.service.FeedRefreshWorker
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.ui.feed.FeedActions
import org.schabi.newpipe.ui.feed.FeedGroupChoice
import org.schabi.newpipe.ui.feed.FeedLayout
import org.schabi.newpipe.ui.feed.FeedProgress
import org.schabi.newpipe.ui.feed.FeedRow
import org.schabi.newpipe.ui.feed.FeedScreen
import org.schabi.newpipe.ui.feed.FeedScreenLabels
import org.schabi.newpipe.ui.feed.FeedScreenState
import org.schabi.newpipe.ui.feed.FeedVisibilityDialog
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.PvcAppTheme
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StreamTypeUtil

class FeedFragment : BaseFragment() {
    private val viewDisposables = CompositeDisposable()
    private lateinit var viewModel: FeedViewModel
    private val groupId get() = arguments?.getLong(KEY_GROUP_ID, FeedGroupEntity.GROUP_ALL_ID)
        ?: FeedGroupEntity.GROUP_ALL_ID
    private val groupName get() = arguments?.getString(KEY_GROUP_NAME).orEmpty()

    private var content by mutableStateOf(FeedViewModel.Content())
    private var load by mutableStateOf<FeedLoadState?>(null)
    private var showFilters by mutableStateOf(false)
    private var refreshError by mutableStateOf(false)
    private var layout by mutableStateOf(FeedLayout.Auto)
    private var highlightAfter by mutableStateOf<OffsetDateTime?>(null)
    private var resumeGeneration by mutableLongStateOf(0L)
    private var refreshStart: OffsetDateTime? = null
    private var refreshRun: Long? = null

    init {
        setHasOptionsMenu(true)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return ComposeView(requireContext()).apply {
            id = R.id.compose_feed_screen
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PvcAppTheme {
                    val rows = remember(content.rows, highlightAfter, resumeGeneration) {
                        val accents = content.rows.map { it.stream.serviceId }.distinct()
                            .associateWith { feedServiceAccent(requireContext(), it) }
                        content.rows.map { displayRow(it, accents[it.stream.serviceId]) }
                    }
                    val activeRefresh = load
                    FeedScreen(
                        state = FeedScreenState(
                            rows = rows,
                            updated = getString(
                                R.string.feed_oldest_subscription_update,
                                content.oldest?.let(Localization::relativeTime) ?: "—"
                            ),
                            notLoaded = content.notLoaded.takeIf { it > 0 }?.let {
                                getString(R.string.feed_subscription_not_loaded_count, it)
                            },
                            refresh = activeRefresh?.let(::displayProgress),
                            loading = content.loading,
                            error = if (refreshError || content.error != null) getString(R.string.feed_load_error) else null,
                            groups = listOf(FeedGroupChoice(FeedGroupEntity.GROUP_ALL_ID, getString(R.string.all))) +
                                content.groups.map { FeedGroupChoice(it.uid, it.name) },
                            groupId = groupId
                        ),
                        labels = FeedScreenLabels(
                            refresh = getString(R.string.feed_refresh_action),
                            cancelRefresh = getString(R.string.feed_cancel_refresh_action),
                            filters = getString(R.string.feed_show_hide_streams),
                            subscriptions = getString(R.string.tab_subscriptions),
                            newItems = getString(R.string.feed_new_items),
                            empty = getString(R.string.feed_empty_visible),
                            details = getString(R.string.feed_stream_actions),
                            group = getString(R.string.feed_group_selector)
                        ),
                        actions = FeedActions(
                            refresh = ::reloadContent,
                            cancel = { activeRefresh?.workId?.let { FeedRefreshWorker.cancel(requireContext(), it) } },
                            filters = { showFilters = true },
                            subscriptions = { NavigationHelper.openSubscriptionFragment(fm) },
                            openStream = ::openStream,
                            streamDetails = ::showStreamActions,
                            clearHighlights = { highlightAfter = null },
                            openGroup = { id ->
                                NavigationHelper.openFeedFragment(fm, id, content.groups.firstOrNull { it.uid == id }?.name)
                            }
                        ),
                        layout = layout,
                        thumbnail = { url, modifier -> FeedArtwork(url, modifier) }
                    )
                    if (showFilters) VisibilityOptions()
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        showFilters = savedInstanceState?.getBoolean(KEY_SHOW_FILTERS) ?: showFilters
        viewModel = ViewModelProvider(this, FeedViewModel.factory(groupId))[FeedViewModel::class.java]
        val prefs = SettingsPreferences.get(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                resumeGeneration++
                viewModel.advanceTimeFilter()
                launch {
                    viewModel.content.collect {
                        content = it
                        it.error?.let { error ->
                            ErrorUtil.showSnackbar(this@FeedFragment, ErrorInfo(error, UserAction.REQUESTED_FEED, "Reading feed"))
                        }
                    }
                }
                launch { FeedRefreshWorker.active(requireContext(), groupId).collect { load = it } }
                launch { FeedEventManager.events(groupId).asFlow().collect(::onRefreshEvent) }
                launch { prefs.observeDisplay { feedLayoutPreference(requireContext()) }.collect { layout = it } }
            }
        }
    }

    private fun displayProgress(load: FeedLoadState): FeedProgress {
        val determinate = load.currentProgress >= 0 && load.maxProgress > 0
        return FeedProgress(
            if (determinate) {
                getString(
                    R.string.subscription_import_progress,
                    Localization.localizeNumber(load.currentProgress.toLong()),
                    Localization.localizeNumber(load.maxProgress.toLong())
                )
            } else {
                load.updateDescription.ifBlank { getString(R.string.feed_notification_loading) }
            },
            if (determinate) (load.currentProgress.toFloat() / load.maxProgress).coerceIn(0f, 1f) else null
        )
    }

    private fun displayRow(row: StreamWithState, accent: Color?): FeedRow {
        val stream = row.stream
        val date = stream.uploadDate?.let(Localization::relativeTime) ?: stream.textualUploadDate
        val views = stream.viewCount?.takeIf { it >= 0 }?.let { count ->
            when (stream.streamType) {
                StreamType.AUDIO_LIVE_STREAM -> Localization.listeningCount(requireContext(), count)
                StreamType.LIVE_STREAM -> Localization.shortWatchingCount(requireContext(), count)
                else -> Localization.shortViewCount(requireContext(), count)
            }
        }
        val duration = when {
            stream.duration > 0 -> Localization.getDurationString(stream.duration)
            StreamTypeUtil.isLiveStream(stream.streamType) -> getString(R.string.duration_live)
            else -> null
        }
        return FeedRow(
            stream.uid,
            stream.title,
            ServiceHelper.getNameOfServiceById(stream.serviceId),
            listOfNotNull(stream.uploader.takeIf(String::isNotBlank), views, date, duration).joinToString(" · "),
            stream.thumbnailUrl,
            row.stateProgressMillis?.takeIf { stream.duration > 0 }?.let {
                (it / (stream.duration * 1000f)).coerceIn(0f, 1f)
            },
            highlightAfter?.let { isNewFeedStream(stream.uploadDate, it) } == true,
            accent,
            actionsAvailable = stream.streamType != StreamType.NONE
        )
    }

    private fun onRefreshEvent(envelope: FeedEventManager.Envelope) {
        if (!FeedEventManager.isCurrent(envelope)) return
        when (val event = envelope.event) {
            is Event.ProgressEvent -> {
                if (refreshRun != envelope.runId) {
                    refreshStart = content.oldest
                    refreshRun = envelope.runId
                    highlightAfter = null
                    refreshError = false
                }
            }

            is Event.SuccessResultEvent -> {
                viewModel.advanceTimeFilter()
                if (refreshRun == envelope.runId) highlightAfter = refreshStart
                if (event.itemsErrors.isNotEmpty()) handleItemsErrors(event.itemsErrors)
                FeedEventManager.acknowledge(envelope)
            }

            is Event.ErrorResultEvent -> {
                refreshError = true
                ErrorUtil.showSnackbar(this, ErrorInfo(event.error, UserAction.REQUESTED_FEED, "Loading feed"))
                FeedEventManager.acknowledge(envelope)
            }

            Event.IdleEvent -> Unit
        }
    }

    fun reloadContent() {
        highlightAfter = null
        refreshError = false
        FeedRefreshWorker.enqueue(requireContext(), groupId)
    }

    override fun onCreateOptionsMenu(menu: Menu, inflater: MenuInflater) {
        super.onCreateOptionsMenu(menu, inflater)
        activity.supportActionBar?.setDisplayShowTitleEnabled(true)
        activity.supportActionBar?.setTitle(R.string.fragment_feed_title)
        activity.supportActionBar?.subtitle = groupName
        inflater.inflate(R.menu.menu_feed_fragment, menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.menu_item_feed_help -> {
            val prefs = SettingsPreferences.get(requireContext())
            val key = getString(R.string.feed_use_dedicated_fetch_method_key)
            val enabled = prefs.getBoolean(key, false)
            AlertDialog.Builder(requireContext())
                .setMessage(R.string.feed_use_dedicated_fetch_method_help_text)
                .setNeutralButton(
                    if (enabled) {
                        R.string.feed_use_dedicated_fetch_method_disable_button
                    } else {
                        R.string.feed_use_dedicated_fetch_method_enable_button
                    }
                ) { _, _ -> prefs.edit { putBoolean(key, !enabled) } }
                .setPositiveButton(R.string.ok, null)
                .show()
            true
        }

        R.id.menu_item_feed_toggle_played_items -> {
            showFilters = true
            true
        }

        else -> super.onOptionsItemSelected(item)
    }

    override fun onDestroyOptionsMenu() {
        super.onDestroyOptionsMenu()
        activity?.supportActionBar?.let { if (it.subtitle == groupName) it.subtitle = null }
    }

    override fun onDestroyView() {
        viewDisposables.clear()
        super.onDestroyView()
    }

    override fun onDestroy() {
        viewDisposables.dispose()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHOW_FILTERS, showFilters)
    }

    @Composable
    private fun VisibilityOptions() {
        val visible = viewModel.display.visibility()
        FeedVisibilityDialog(
            title = getString(R.string.feed_hide_streams_title),
            accept = getString(R.string.ok),
            cancel = getString(R.string.cancel),
            labels = listOf(
                getString(R.string.feed_show_watched),
                getString(R.string.feed_show_partially_watched),
                getString(R.string.feed_show_upcoming)
            ),
            initial = booleanArrayOf(visible.watched, visible.partiallyWatched, visible.upcoming),
            onSave = {
                viewModel.display.save(FeedVisibility(it[0], it[1], it[2]))
                showFilters = false
            },
            onClose = { showFilters = false }
        )
    }

    private fun openStream(id: Long) {
        val stream = content.rows.firstOrNull { it.stream.uid == id }?.stream ?: return
        NavigationHelper.openVideoDetailFragment(
            requireContext(),
            fm,
            stream.serviceId,
            stream.url,
            stream.title,
            null,
            false
        )
    }

    private fun showStreamActions(id: Long) {
        val stream = content.rows.firstOrNull { it.stream.uid == id }?.stream ?: return
        InfoItemDialog.Builder(requireActivity(), requireContext(), this, stream.toStreamInfoItem())
            .create().show()
    }

    private fun handleItemsErrors(errors: List<Throwable>) {
        errors.forEachIndexed { i, t ->
            if (t is FeedRefresh.RequestException &&
                t.cause is ContentNotAvailableException
            ) {
                val context = requireContext().applicationContext
                viewDisposables.add(
                    Single.fromCallable {
                        NewPipeDatabase.getInstance(context).subscriptionDAO()
                            .getSubscription(t.subscriptionId)
                    }
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(
                            { subscriptionEntity ->
                                handleFeedNotAvailable(
                                    subscriptionEntity,
                                    t.cause,
                                    errors.subList(i + 1, errors.size)
                                )
                            },
                            { throwable -> Log.e(TAG, "Unable to process", throwable) }
                        )
                )
                // this will be called on the remaining errors by handleFeedNotAvailable()
                return
            }
        }

        if (errors.isNotEmpty()) {
            // if no error was a ContentNotAvailableException, show a general error snackbar
            val details = FeedErrorContext(errors)
            ErrorUtil.showSnackbar(
                this,
                ErrorInfo(errors, UserAction.REQUESTED_FEED, details.request, details.serviceId)
            )
        }
    }

    private fun handleFeedNotAvailable(
        subscriptionEntity: SubscriptionEntity,
        cause: Throwable?,
        nextItemsErrors: List<Throwable>
    ) {
        val sharedPreferences = SettingsPreferences.get(requireContext())
        val isFastFeedModeEnabled = sharedPreferences.getBoolean(
            getString(R.string.feed_use_dedicated_fetch_method_key),
            false
        )

        val builder = AlertDialog.Builder(requireContext())
            .setTitle(R.string.feed_load_error)
            .setPositiveButton(R.string.unsubscribe) { _, _ ->
                val context = requireContext().applicationContext
                // deleteSubscription observes on the main thread
                SubscriptionManager(requireContext())
                    .deleteSubscription(subscriptionEntity.serviceId, subscriptionEntity.url!!)
                    .subscribe(
                        {},
                        { throwable ->
                            ErrorUtil.reportDetached(
                                context,
                                throwable,
                                UserAction.SUBSCRIPTION_CHANGE,
                                "Unsubscribing from a channel that failed to load"
                            )
                        }
                    )
                handleItemsErrors(nextItemsErrors)
            }
            .setNegativeButton(R.string.cancel, null)

        var message = getString(R.string.feed_load_error_account_info, subscriptionEntity.name)
        if (cause is AccountTerminatedException) {
            message += "\n" + getString(R.string.feed_load_error_terminated)
        } else if (cause is ContentNotAvailableException) {
            if (isFastFeedModeEnabled) {
                message += "\n" + getString(R.string.feed_load_error_fast_unknown)
                builder.setNeutralButton(R.string.feed_use_dedicated_fetch_method_disable_button) { _, _ ->
                    sharedPreferences.edit {
                        putBoolean(getString(R.string.feed_use_dedicated_fetch_method_key), false)
                    }
                }
            } else if (!isNullOrEmpty(cause.message)) {
                message += "\n" + cause.message
            }
        }
        builder.setMessage(message)
            .show()
    }

    companion object {
        private const val KEY_SHOW_FILTERS = "show_feed_filters"
        const val KEY_GROUP_ID = "ARG_GROUP_ID"
        const val KEY_GROUP_NAME = "ARG_GROUP_NAME"

        @JvmStatic
        fun newInstance(groupId: Long = FeedGroupEntity.GROUP_ALL_ID, groupName: String? = null): FeedFragment {
            return FeedFragment().apply {
                arguments = bundleOf(KEY_GROUP_ID to groupId, KEY_GROUP_NAME to groupName)
            }
        }
    }
}

internal fun isNewFeedStream(uploadDate: OffsetDateTime?, mostRecentRefresh: OffsetDateTime): Boolean = uploadDate?.isAfter(mostRecentRefresh) != false

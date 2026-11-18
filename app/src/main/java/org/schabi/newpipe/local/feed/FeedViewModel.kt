package org.schabi.newpipe.local.feed

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.time.OffsetDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import org.schabi.newpipe.App
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.stream.StreamWithState

internal class FeedViewModel(application: Application, groupId: Long) : ViewModel() {
    private val database = NewPipeDatabase.getInstance(application)
    private val dao = database.feedDAO()
    val display = FeedDisplayPreferences(application)
    private val timeGeneration = MutableStateFlow(0L)
    private val all = groupId == FeedGroupEntity.GROUP_ALL_ID

    @OptIn(ExperimentalCoroutinesApi::class)
    private val streams = combine(
        display.preferences.observeDisplay(display::visibility),
        timeGeneration
    ) { filter, _ -> filter }.flatMapLatest { filter ->
        dao.observeStreams(
            groupId,
            filter.watched,
            filter.partiallyWatched,
            uploadDateBefore = null,
            hideUpcoming = !filter.upcoming
        )
    }

    private val oldest = if (all) dao.observeOldestSubscriptionUpdateFromAll() else dao.observeOldestSubscriptionUpdate(groupId)
    private val notLoaded = if (all) dao.observeNotLoadedCount() else dao.observeNotLoadedCountForGroup(groupId)

    val content = combine(streams, oldest, notLoaded, database.feedGroupDAO().observeAll()) { rows, date, count, groups ->
        Content(rows, date, count, groups, loading = false)
    }.catch { emit(Content(loading = false, error = it)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Content())

    fun advanceTimeFilter() {
        if (!display.visibility().upcoming) timeGeneration.update { it + 1 }
    }

    data class Content(
        val rows: List<StreamWithState> = emptyList(),
        val oldest: OffsetDateTime? = null,
        val notLoaded: Long = 0,
        val groups: List<FeedGroupEntity> = emptyList(),
        val loading: Boolean = true,
        val error: Throwable? = null
    )

    companion object {
        fun factory(groupId: Long) = viewModelFactory {
            initializer { FeedViewModel(App.instance, groupId) }
        }
    }
}

package org.schabi.newpipe.local.subscription

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import org.schabi.newpipe.NewPipeDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.feed.model.FeedGroupSubscriptionEntity
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.local.feed.observeDisplay

internal class SubscriptionViewModel(application: Application) : AndroidViewModel(application) {
    private val database = NewPipeDatabase.getInstance(application)
    val display = SubscriptionDisplayPreferences(application)

    val content = combine(
        database.subscriptionDAO().observeAll(),
        database.feedGroupDAO().observeAll(),
        database.feedGroupDAO().observeMemberships(),
        display.preferences.observeDisplay(display::read)
    ) { subscriptions, groups, memberships, preferences ->
        Content(subscriptions, groups, memberships, preferences, loading = false)
    }.catch { emit(Content(loading = false, error = it)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Content())

    suspend fun saveGroup(groupId: Long?, name: String, icon: FeedGroupIcon, members: Set<Long>) = withContext(Dispatchers.IO) {
        val groups = database.feedGroupDAO()
        database.runInTransaction {
            val id = if (groupId == null) {
                groups.insert(FeedGroupEntity(0, name, icon))
            } else {
                // Update only editable fields. Keep the latest committed sort order.
                check(groups.updatePresentation(groupId, name, icon) == 1)
                groupId
            }
            groups.updateSubscriptionsForGroup(id, members.toList())
        }
    }

    suspend fun deleteGroup(groupId: Long) = withContext(Dispatchers.IO) {
        database.feedGroupDAO().delete(groupId)
    }

    suspend fun reorderGroups(ids: List<Long>) = withContext(Dispatchers.IO) {
        database.feedGroupDAO().updateOrder(ids.withIndex().associate { (index, id) -> id to index.toLong() })
    }

    data class Content(
        val subscriptions: List<SubscriptionEntity> = emptyList(),
        val groups: List<FeedGroupEntity> = emptyList(),
        val memberships: List<FeedGroupSubscriptionEntity> = emptyList(),
        val display: SubscriptionDisplay = SubscriptionDisplay(),
        val loading: Boolean = true,
        val error: Throwable? = null
    )
}

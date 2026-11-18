package org.schabi.newpipe.local.feed

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.ui.feed.FeedLayout

internal data class FeedVisibility(
    val watched: Boolean,
    val partiallyWatched: Boolean,
    val upcoming: Boolean
)

internal class FeedDisplayPreferences(context: Context) {
    val preferences = SettingsPreferences.get(context)
    private val watchedKey = context.getString(R.string.feed_show_watched_items_key)
    private val partiallyWatchedKey = context.getString(R.string.feed_show_partially_watched_items_key)
    private val upcomingKey = context.getString(R.string.feed_show_future_items_key)

    fun visibility() = FeedVisibility(
        preferences.getBoolean(watchedKey, true),
        preferences.getBoolean(partiallyWatchedKey, true),
        preferences.getBoolean(upcomingKey, true)
    )

    fun save(visibility: FeedVisibility) {
        preferences.edit {
            putBoolean(watchedKey, visibility.watched)
            putBoolean(partiallyWatchedKey, visibility.partiallyWatched)
            putBoolean(upcomingKey, visibility.upcoming)
        }
    }
}

internal fun <T> SharedPreferences.observeDisplay(read: () -> T): Flow<T> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read()) }
    registerOnSharedPreferenceChangeListener(listener)
    trySend(read())
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.distinctUntilChanged()

internal fun feedLayoutPreference(context: Context): FeedLayout {
    val preferences = SettingsPreferences.get(context)
    return when (preferences.getString(context.getString(R.string.list_view_mode_key), null)) {
        context.getString(R.string.list_view_mode_list_key) -> FeedLayout.List
        context.getString(R.string.list_view_mode_grid_key) -> FeedLayout.Grid
        context.getString(R.string.list_view_mode_card_key) -> FeedLayout.Card
        else -> FeedLayout.Auto
    }
}

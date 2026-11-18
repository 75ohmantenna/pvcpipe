package org.schabi.newpipe.local.feed.service

import android.content.Context
import android.content.SharedPreferences
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.Callable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.schabi.newpipe.R
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.feed.FeedInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.ktx.getStringSafe
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.subscription.SubscriptionManager
import org.schabi.newpipe.settings.SettingsPreferences
import org.schabi.newpipe.util.CancellableExtraction
import org.schabi.newpipe.util.ChannelTabHelper
import org.schabi.newpipe.util.ExtractorHelper.getChannelInfo
import org.schabi.newpipe.util.ExtractorHelper.getChannelTab
import org.schabi.newpipe.util.ExtractorHelper.getMoreChannelTabItems
import org.schabi.newpipe.util.ServiceHelper

/** Applies application extraction and storage policy to manual and notification refreshes. */
class FeedLoadManager(private val context: Context) {
    private val subscriptionManager = SubscriptionManager(context)
    private val feedDatabaseManager = FeedDatabaseManager(context)

    internal suspend fun refresh(
        groupId: Long,
        ignoreOutdatedThreshold: Boolean = false,
        requestedAt: OffsetDateTime? = null,
        notify: (suspend (FeedNotificationInfo) -> Unit)? = null,
        cancellation: FeedRefresh.Cancellation = FeedRefresh.Cancellation(),
        onProgress: suspend (FeedRefresh.Progress) -> Unit = {}
    ): List<Throwable> = refreshLock.withLock {
        val preferences = SettingsPreferences.get(context)
        val useFeedExtractor = preferences.getBoolean(
            context.getString(R.string.feed_use_dedicated_fetch_method_key),
            false
        )
        // Stable eligibility across WorkManager restarts, even when the age setting is zero.
        val referenceTime = requestedAt ?: OffsetDateTime.now(ZoneOffset.UTC)
        val threshold = if (ignoreOutdatedThreshold) {
            referenceTime
        } else {
            referenceTime.minusSeconds(
                preferences.getStringSafe(
                    context.getString(R.string.feed_update_threshold_key),
                    context.getString(R.string.feed_update_threshold_default_value)
                ).toLong()
            )
        }
        val storage = AndroidOperations(context, preferences, subscriptionManager, feedDatabaseManager)
        FeedRefresh(object : FeedRefresh.Operations {
            override suspend fun subscriptions() = storage.subscriptions(groupId, threshold)

            override suspend fun fetch(subscription: SubscriptionEntity) = CancellableExtraction.run {
                storage.fetch(subscription, useFeedExtractor)
            }

            override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>) = storage.persist(subscription, result, notify)

            override suspend fun trim() = withContext(Dispatchers.IO) { storage.trim() }
        }).refresh(cancellation, onProgress)
    }

    /** External extraction and database operations used by the refresh pipeline. */
    internal class AndroidOperations(
        private val context: Context,
        private val defaultSharedPreferences: SharedPreferences,
        private val subscriptionManager: SubscriptionManager,
        private val feedDatabaseManager: FeedDatabaseManager
    ) {
        suspend fun subscriptions(
            groupId: Long,
            outdatedThreshold: OffsetDateTime
        ): List<SubscriptionEntity> {
            val outdated = when (groupId) {
                FeedGroupEntity.GROUP_ALL_ID -> feedDatabaseManager.outdatedSubscriptions(
                    outdatedThreshold
                )

                GROUP_NOTIFICATION_ENABLED -> feedDatabaseManager.outdatedSubscriptionsWithNotificationMode(
                    outdatedThreshold,
                    NotificationMode.ENABLED
                )

                else -> feedDatabaseManager.outdatedSubscriptionsForGroup(groupId, outdatedThreshold)
            }
            // A subscription of a service the app no longer has cannot be loaded. Leave it out,
            // or every refresh would report it as an error.
            return outdated.filter { ServiceHelper.hasService(it.serviceId) }
        }

        fun fetch(
            subscriptionEntity: SubscriptionEntity,
            useFeedExtractor: Boolean
        ): FeedUpdateInfo {
            var error: Throwable? = null
            val storeOriginalErrorAndRethrow = { e: Throwable ->
                // keep original to prevent blockingGet() from wrapping it into RuntimeException
                error = e
                throw e
            }

            try {
                // check for and load new streams
                // either by using the dedicated feed method or by getting the channel info
                var originalInfo: Info? = null
                var streams: List<StreamInfoItem>? = null
                val errors = ArrayList<Throwable>()

                if (useFeedExtractor) {
                    NewPipe.getService(subscriptionEntity.serviceId)
                        .getFeedExtractor(subscriptionEntity.url)
                        ?.also { feedExtractor ->
                            // the user wants to use a feed extractor and there is one, use it
                            val feedInfo = FeedInfo.getInfo(feedExtractor)
                            errors.addAll(feedInfo.errors)
                            originalInfo = feedInfo
                            streams = feedInfo.relatedItems
                        }
                }

                if (originalInfo == null) {
                    // Use the normal channel tabs extractor if the user did not request
                    // a dedicated feed extractor, or this service does not provide one.

                    val channelInfo = getChannelInfo(
                        subscriptionEntity.serviceId,
                        subscriptionEntity.url,
                        true
                    )
                        .onErrorReturn(storeOriginalErrorAndRethrow)
                        .blockingGet()
                    errors.addAll(channelInfo.errors)
                    originalInfo = channelInfo

                    streams = channelInfo.tabs
                        .filter { tab ->
                            ChannelTabHelper.fetchFeedChannelTab(
                                context,
                                defaultSharedPreferences,
                                tab,
                                subscriptionEntity.serviceId
                            )
                        }
                        .map {
                            Pair(
                                getChannelTab(subscriptionEntity.serviceId, it, true)
                                    .onErrorReturn(storeOriginalErrorAndRethrow)
                                    .blockingGet(),
                                it
                            )
                        }
                        .flatMap { (channelTabInfo, linkHandler) ->
                            errors.addAll(channelTabInfo.errors)
                            if (channelTabInfo.relatedItems.isEmpty() &&
                                channelTabInfo.nextPage != null
                            ) {
                                val infoItemsPage = getMoreChannelTabItems(
                                    subscriptionEntity.serviceId,
                                    linkHandler,
                                    channelTabInfo.nextPage
                                )
                                    .blockingGet()

                                errors.addAll(infoItemsPage.errors)
                                return@flatMap infoItemsPage.items
                            } else {
                                return@flatMap channelTabInfo.relatedItems
                            }
                        }
                        .filterIsInstance<StreamInfoItem>()
                }

                return FeedUpdateInfo(
                    subscriptionEntity,
                    originalInfo!!,
                    streams!!,
                    errors
                )
            } catch (e: Throwable) {
                // Preserve the original extraction error rather than blockingGet's wrapper.
                throw error ?: e
            }
        }

        fun trim() {
            feedDatabaseManager.removeOrphansOrOlderStreams()
        }

        suspend fun persist(
            subscription: SubscriptionEntity,
            result: Result<FeedUpdateInfo>,
            notify: (suspend (FeedNotificationInfo) -> Unit)? = null
        ): List<Throwable> = withContext(NonCancellable + Dispatchers.IO) {
            val stored = storeSubscription(subscription, result, includeNotification = notify != null)
            // Finish publishing this commit's alerts if WorkManager stops the run
            // while the transaction or its notification callback is in flight.
            stored.notification?.let { notify?.invoke(it) }
            stored.errors
        }

        private fun storeSubscription(
            subscription: SubscriptionEntity,
            result: Result<FeedUpdateInfo>,
            includeNotification: Boolean
        ): FeedRefresh.Persistence = feedDatabaseManager.database().runInTransaction(
            Callable {
                // A channel can be removed while extraction is in flight.
                if (!subscriptionManager.subscriptionTable().exists(subscription.uid, subscription.serviceId, subscription.url)) {
                    return@Callable FeedRefresh.Persistence(null, emptyList())
                }
                val info = result.getOrNull()
                if (info == null) {
                    feedDatabaseManager.markAsOutdated(subscription.uid)
                    return@Callable FeedRefresh.Persistence(null, listOf(result.exceptionOrNull()!!))
                }
                val newStreams = if (includeNotification) filterNewStreams(info.streams) else emptyList()
                feedDatabaseManager.upsertAll(info.uid, info.streams)
                subscriptionManager.updateFromInfo(info)
                if (info.errors.isNotEmpty()) {
                    feedDatabaseManager.markAsOutdated(info.uid)
                }
                FeedRefresh.Persistence(
                    newStreams.takeIf { it.isNotEmpty() }?.let {
                        FeedNotificationInfo(info.name, info.avatarUrl, info.url, info.serviceId, it)
                    },
                    info.errors.map { FeedRefresh.RequestException(info.uid, info.serviceId, info.url, it) }
                )
            }
        )

        private fun filterNewStreams(list: List<StreamInfoItem>): List<StreamInfoItem> {
            return list.filter {
                !feedDatabaseManager.doesStreamExist(it) &&
                    it.uploadDate != null &&
                    // Streams older than this date are automatically removed from the feed.
                    // Therefore, streams which are not in the database,
                    // but older than this date, are considered old.
                    it.uploadDate!!.offsetDateTime().isAfter(
                        FeedDatabaseManager.FEED_OLDEST_ALLOWED_DATE
                    )
            }
        }
    }

    companion object {
        private val refreshLock = Mutex()

        /** Select subscriptions with enabled new-stream notifications. */
        const val GROUP_NOTIFICATION_ENABLED = -2L
    }
}

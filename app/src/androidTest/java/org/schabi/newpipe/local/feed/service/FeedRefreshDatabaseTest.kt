/*
 * SPDX-FileCopyrightText: 2026 PVCPipe contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.local.feed.service

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.database.AppDatabase
import org.schabi.newpipe.database.feed.model.FeedGroupEntity
import org.schabi.newpipe.database.subscription.NotificationMode
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.local.feed.FeedDatabaseManager
import org.schabi.newpipe.local.subscription.SubscriptionManager

/** Exercises the refresh pipeline and production storage against an isolated Room database. */
class FeedRefreshDatabaseTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var storage: FeedLoadManager.AndroidOperations
    private lateinit var preferencesName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferencesName = "feed-refresh-integration-${UUID.randomUUID()}"
        storage = FeedLoadManager.AndroidOperations(
            context,
            context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE),
            SubscriptionManager(database),
            FeedDatabaseManager(database)
        )
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteSharedPreferences(preferencesName)
    }

    @Test
    fun canceledRefreshLeavesCommittedChannelAndRetrySelectsOnlyUnfinishedChannels() = runBlocking {
        withTimeout(10_000) {
            val subscriptions = insertSubscriptions(8)
            val waiting = CompletableDeferred<Long>()
            val requestedAt = OffsetDateTime.now(ZoneOffset.UTC)
            var firstId: Long? = null
            val run = launch {
                refresh(requestedAt) { subscription ->
                    if (firstId == null) {
                        firstId = subscription.uid
                        update(subscription)
                    } else {
                        awaitCancellation()
                    }
                }.refresh { progress ->
                    if (progress is FeedRefresh.Progress.Loading && progress.current == 1) {
                        waiting.complete(checkNotNull(firstId))
                    }
                }
            }
            val committedId = waiting.await()
            run.cancelAndJoin()
            assertEquals(1, rowCount("streams"))
            assertEquals(1, rowCount("feed"))
            assertEquals(1, updatedSubscriptionCount())
            assertEquals("updated-$committedId", database.subscriptionDAO().getSubscription(committedId).name)
            val retried = mutableListOf<Long>()
            val errors = refresh(requestedAt) { subscription ->
                retried += subscription.uid
                update(subscription)
            }.refresh()
            assertTrue(errors.isEmpty())
            assertEquals(subscriptions.map { it.uid }.toSet() - committedId, retried.toSet())
            assertEquals(8, rowCount("streams"))
            assertEquals(8, rowCount("feed"))
            assertEquals(8, updatedSubscriptionCount())
        }
    }

    @Test
    fun removedSubscriptionIsNotRestoredAndCannotRollBackOtherChannels() = runBlocking {
        val subscriptions = insertSubscriptions(3)
        val removed = subscriptions.last()
        val errors = refresh { subscription ->
            if (subscription.uid == removed.uid) database.subscriptionDAO().delete(subscription)
            update(subscription)
        }.refresh()
        assertTrue(errors.isEmpty())
        assertEquals(2, rowCount("subscriptions"))
        assertEquals(2, rowCount("feed"))
        assertEquals(2, rowCount("streams"))
        assertEquals(2, updatedSubscriptionCount())
        assertFalse(database.streamDAO().exists(removed.serviceId, streamUrl(removed.uid)))
        subscriptions.dropLast(1).forEach {
            assertEquals("updated-${it.uid}", database.subscriptionDAO().getSubscription(it.uid).name)
        }
    }

    private fun refresh(
        requestedAt: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC),
        fetch: suspend (SubscriptionEntity) -> FeedUpdateInfo
    ): FeedRefresh = FeedRefresh(object : FeedRefresh.Operations {
        override suspend fun subscriptions() = storage.subscriptions(
            FeedGroupEntity.GROUP_ALL_ID,
            requestedAt
        )

        override suspend fun fetch(subscription: SubscriptionEntity) = fetch.invoke(subscription)

        override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>) = storage.persist(subscription, result)

        override suspend fun trim() = storage.trim()
    })

    private fun insertSubscriptions(count: Int): List<SubscriptionEntity> {
        return database.subscriptionDAO().upsertAll(
            (1..count).map { index ->
                SubscriptionEntity(
                    serviceId = 1,
                    url = "https://example.com/channel/$index",
                    name = "original-$index",
                    description = "old description",
                    subscriberCount = 7L,
                    notificationMode = NotificationMode.ENABLED
                )
            }
        )
    }

    private fun update(subscription: SubscriptionEntity): FeedUpdateInfo {
        val stream = StreamInfoItem(
            subscription.serviceId,
            streamUrl(subscription.uid),
            "stream-${subscription.uid}",
            StreamType.VIDEO_STREAM
        ).apply {
            uploaderName = "uploader-${subscription.uid}"
            uploaderUrl = subscription.url
            duration = 60
            uploadDate = DateWrapper(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(1))
        }
        return FeedUpdateInfo(
            uid = subscription.uid,
            notificationMode = subscription.notificationMode,
            name = "updated-${subscription.uid}",
            avatarUrl = null,
            url = subscription.url!!,
            serviceId = subscription.serviceId,
            description = "new description",
            subscriberCount = 42L,
            streams = listOf(stream),
            errors = emptyList()
        )
    }

    private fun rowCount(table: String): Int {
        return database.query("SELECT COUNT(*) FROM $table", emptyArray()).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }
    }

    private fun updatedSubscriptionCount(): Int {
        return database.query(
            "SELECT COUNT(*) FROM feed_last_updated WHERE last_updated IS NOT NULL",
            emptyArray()
        ).use { cursor ->
            check(cursor.moveToFirst())
            cursor.getInt(0)
        }
    }

    private fun streamUrl(subscriptionId: Long) = "https://example.com/watch/$subscriptionId"
}

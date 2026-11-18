package org.schabi.newpipe.local.feed.service

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList

class FeedRefreshTest {
    @Test
    fun `fetch and transaction failures leave other channels eligible to commit`() = runBlocking {
        val extractionFailure = IOException("offline")
        val storageFailure = IllegalStateException("transaction aborted")
        val effects = mutableListOf<String>()
        val operations = object : Operations(4) {
            override suspend fun fetch(subscription: SubscriptionEntity): FeedUpdateInfo {
                if (subscription.uid == 1L) throw extractionFailure
                return super.fetch(subscription)
            }

            override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>): List<Throwable> {
                if (subscription.uid == 2L) throw storageFailure
                effects += "commit-${subscription.uid}"
                return super.persist(subscription, result)
            }

            override suspend fun trim() {
                effects += "trim"
            }
        }
        val progress = mutableListOf<FeedRefresh.Progress>()
        val errors = FeedRefresh(operations).refresh {
            if (it is FeedRefresh.Progress.Loading && it.current > 0) {
                assertTrue(progress.filterIsInstance<FeedRefresh.Progress.Loading>().last().current < it.current)
            }
            progress += it
        }.filterIsInstance<FeedRefresh.RequestException>().associateBy { it.subscriptionId }

        assertEquals(setOf(1L, 2L), errors.keys)
        assertSame(extractionFailure, errors.getValue(1L).cause)
        assertSame(storageFailure, errors.getValue(2L).cause)
        assertEquals(setOf("commit-1", "commit-3", "commit-4"), effects.dropLast(1).toSet())
        assertEquals("trim", effects.last())
        assertEquals(listOf(0, 1, 2, 3, 4), progress.filterIsInstance<FeedRefresh.Progress.Loading>().map { it.current })
        assertEquals(FeedRefresh.Progress.Processing, progress.last())
    }

    @Test
    fun `empty refresh still trims`() = runBlocking {
        var trimmed = false
        val operations = object : Operations(0) {
            override suspend fun trim() {
                trimmed = true
            }
        }
        val progress = mutableListOf<FeedRefresh.Progress>()
        assertTrue(FeedRefresh(operations).refresh { progress += it }.isEmpty())
        assertTrue(trimmed)
        assertEquals(listOf(FeedRefresh.Progress.Processing), progress)
    }

    @Test
    fun `forced coroutine stop leaves earlier committed channels`() = runBlocking {
        withTimeout(5_000) {
            val waiting = CompletableDeferred<Unit>()
            val firstCommitted = CompletableDeferred<Unit>()
            var started = 0
            val committed = mutableListOf<Long>()
            val operations = object : Operations(12) {
                override suspend fun fetch(subscription: SubscriptionEntity): FeedUpdateInfo {
                    if (++started == 1) return super.fetch(subscription)
                    if (started == 4) waiting.complete(Unit)
                    awaitCancellation()
                }

                override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>): List<Throwable> {
                    committed += subscription.uid
                    firstCommitted.complete(Unit)
                    return super.persist(subscription, result)
                }

                override suspend fun trim() = error("A canceled refresh must not trim")
            }
            val refresh = launch { FeedRefresh(operations).refresh() }
            firstCommitted.await()
            waiting.await()
            refresh.cancelAndJoin()
            assertEquals(4, started)
            assertEquals(1, committed.size)
        }
    }

    @Test
    fun `explicit stop drains the three admitted extractions before trimming`() = runBlocking {
        withTimeout(5_000) {
            val admitted = mutableListOf<Long>()
            val committed = mutableListOf<Long>()
            val readingThree = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var trimmed = false
            val cancellation = FeedRefresh.Cancellation()
            val operations = object : Operations(12) {
                override suspend fun fetch(subscription: SubscriptionEntity): FeedUpdateInfo {
                    admitted += subscription.uid
                    if (admitted.size == 3) readingThree.complete(Unit)
                    release.await()
                    return super.fetch(subscription)
                }

                override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>): List<Throwable> {
                    committed += subscription.uid
                    return super.persist(subscription, result)
                }

                override suspend fun trim() {
                    trimmed = true
                }
            }
            val refresh = launch { assertTrue(FeedRefresh(operations).refresh(cancellation).isEmpty()) }
            readingThree.await()
            cancellation.stop()
            release.complete(Unit)
            refresh.join()
            assertEquals(3, admitted.size)
            assertEquals(admitted.toSet(), committed.toSet())
            assertTrue(trimmed)
        }
    }

    @Test
    fun `restored cancellation before dispatch never admits a channel`() = runBlocking {
        withTimeout(5_000) {
            val operations = object : Operations(2) {
                override suspend fun fetch(subscription: SubscriptionEntity) = error("No extraction may be admitted")
            }
            val cancellation = FeedRefresh.Cancellation().apply { stop() }
            assertTrue(FeedRefresh(operations).refresh(cancellation).isEmpty())
        }
    }

    @Test
    fun `subscription query and trim failures propagate as terminal errors`() = runBlocking {
        val queryError = IOException("query")
        val query = object : Operations(1) {
            override suspend fun subscriptions(): List<SubscriptionEntity> = throw queryError
            override suspend fun trim() = error("A failed query must stop refresh")
        }
        val trimError = IOException("trim")
        val trim = object : Operations(1) {
            override suspend fun trim() = throw trimError
        }
        for ((operations, expected) in listOf(query to queryError, trim to trimError)) {
            try {
                FeedRefresh(operations).refresh()
                fail("Expected refresh failure")
            } catch (e: IOException) {
                assertEquals(expected.message, e.message)
                // Coroutines may copy the exception to recover the suspended stack trace.
                assertTrue(generateSequence<Throwable>(e) { it.cause }.any { it === expected })
            }
        }
    }

    @Test
    fun `throttles every fifty YouTube extractions without delaying other services alone`() = runBlocking {
        var throttles = 0
        val operations = Operations(102, ServiceList.YouTube.serviceId)
        assertTrue(FeedRefresh(operations) { throttles++ }.refresh().isEmpty())
        assertEquals(2, throttles)
        assertTrue(FeedRefresh(Operations(102, ServiceList.SoundCloud.serviceId)) { throttles++ }.refresh().isEmpty())
        assertEquals(2, throttles)
    }

    private open class Operations(count: Int, serviceId: Int = ServiceList.SoundCloud.serviceId) : FeedRefresh.Operations {
        private val channels = (1L..count.toLong()).map {
            SubscriptionEntity(uid = it, serviceId = serviceId, url = "https://example.test/channel/$it", name = "channel $it")
        }

        override suspend fun subscriptions() = channels

        override suspend fun fetch(subscription: SubscriptionEntity) = FeedUpdateInfo(
            subscription.uid,
            subscription.notificationMode,
            subscription.name.orEmpty(),
            null,
            subscription.url!!,
            subscription.serviceId,
            null,
            null,
            emptyList(),
            emptyList()
        )

        override suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>) = listOfNotNull(result.exceptionOrNull())

        override suspend fun trim() = Unit
    }
}

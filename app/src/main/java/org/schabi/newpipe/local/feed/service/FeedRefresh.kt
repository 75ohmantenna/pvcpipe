package org.schabi.newpipe.local.feed.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.schabi.newpipe.database.subscription.SubscriptionEntity
import org.schabi.newpipe.extractor.ServiceList

/** Extracts at most three channels at once and publishes progress after each committed result. */
internal class FeedRefresh(
    private val operations: Operations,
    private val throttle: suspend () -> Unit = { delay((6000L..12000L).random()) }
) {
    suspend fun refresh(
        cancellation: Cancellation = Cancellation(),
        onProgress: suspend (Progress) -> Unit = {}
    ): List<Throwable> = coroutineScope {
        val subscriptions = operations.subscriptions().shuffled()
        val errors = mutableListOf<Throwable>()
        if (subscriptions.isNotEmpty()) {
            onProgress(Progress.Loading("", 0, subscriptions.size))
            val inputs = Channel<SubscriptionEntity>(Channel.RENDEZVOUS)
            val results = Channel<Extraction>(Channel.RENDEZVOUS)
            val dispatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    var youtubeCount = 0
                    for (subscription in subscriptions) {
                        if (subscription.serviceId == ServiceList.YouTube.serviceId) {
                            if (youtubeCount != 0 && youtubeCount % YOUTUBE_BATCH_SIZE == 0) throttle()
                            youtubeCount++
                        }
                        inputs.send(subscription)
                    }
                } finally {
                    inputs.close()
                }
            }
            val stopDispatching = cancellation.request.invokeOnCompletion { dispatcher.cancel() }
            val workers = List(PARALLEL_EXTRACTIONS) {
                launch {
                    for (subscription in inputs) {
                        if (cancellation.requested) break
                        results.send(extract(subscription))
                    }
                }
            }
            launch {
                workers.forEach { it.join() }
                results.close()
            }
            try {
                var current = 0
                for ((subscription, result) in results) {
                    currentCoroutineContext().ensureActive()
                    val description = result.getOrNull()?.name.orEmpty()
                    val problem = try {
                        operations.persist(subscription, result)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        listOf(StorageException(subscription.uid, subscription.serviceId, subscription.url, e))
                    }
                    errors.addAll(problem)
                    onProgress(Progress.Loading(description, ++current, subscriptions.size))
                }
            } finally {
                stopDispatching.dispose()
            }
        }
        onProgress(Progress.Processing)
        operations.trim()
        errors
    }

    private suspend fun extract(subscription: SubscriptionEntity): Extraction {
        val result = try {
            Result.success(operations.fetch(subscription))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(requestFailure(subscription, e))
        }
        return Extraction(subscription, result)
    }

    private fun requestFailure(subscription: SubscriptionEntity, cause: Throwable) = RequestException(
        subscription.uid,
        subscription.serviceId,
        subscription.url,
        cause
    )

    open class RequestException(
        val subscriptionId: Long,
        val serviceId: Int,
        val url: String?,
        cause: Throwable
    ) : Exception("$serviceId:$url", cause)

    class StorageException(subscriptionId: Long, serviceId: Int, url: String?, cause: Throwable) :
        RequestException(subscriptionId, serviceId, url, cause)

    private data class Extraction(val subscription: SubscriptionEntity, val result: Result<FeedUpdateInfo>)

    interface Operations {
        suspend fun subscriptions(): List<SubscriptionEntity>
        suspend fun fetch(subscription: SubscriptionEntity): FeedUpdateInfo
        suspend fun persist(subscription: SubscriptionEntity, result: Result<FeedUpdateInfo>): List<Throwable>
        suspend fun trim()
    }

    class Cancellation {
        internal val request = CompletableDeferred<Unit>()
        val requested: Boolean get() = request.isCompleted

        fun stop() {
            request.complete(Unit)
        }
    }

    data class Persistence(val notification: FeedNotificationInfo?, val errors: List<Throwable>)

    sealed interface Progress {
        data class Loading(val description: String, val current: Int, val total: Int) : Progress
        data object Processing : Progress
    }

    private companion object {
        const val PARALLEL_EXTRACTIONS = 3
        const val YOUTUBE_BATCH_SIZE = 50
    }
}

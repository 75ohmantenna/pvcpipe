package org.schabi.newpipe.local.feed.service

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.schabi.newpipe.util.CancellableExtraction

class FeedExtractionCancellationTest {
    @Test
    fun `forced coroutine cancellation closes the active extractor HTTP call`() = runBlocking {
        withTimeout(10_000) {
            val registered = CompletableDeferred<Unit>()
            val released = CountDownLatch(1)
            val call = mock(Call::class.java)
            doAnswer {
                released.countDown()
                null
            }.`when`(call).cancel()

            val extraction = launch {
                CancellableExtraction.run {
                    CancellableExtraction.startCall(call)
                    try {
                        registered.complete(Unit)
                        assertTrue(released.await(5, TimeUnit.SECONDS))
                    } finally {
                        CancellableExtraction.endCall(call)
                    }
                }
            }
            registered.await()
            extraction.cancelAndJoin()
            verify(call).cancel()
        }
    }
}

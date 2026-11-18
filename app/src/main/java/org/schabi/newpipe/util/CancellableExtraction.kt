package org.schabi.newpipe.util

import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call

/** Delimits a blocking extractor invocation so coroutine cancellation can close its HTTP call. */
object CancellableExtraction {
    private val scopes = ThreadLocal<RequestScope>()

    suspend fun <T> run(extract: () -> T): T = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val scope = RequestScope()
            continuation.invokeOnCancellation { scope.cancel() }
            scopes.set(scope)
            try {
                if (continuation.isActive) {
                    continuation.resumeWith(runCatching(extract))
                }
            } finally {
                scopes.remove()
            }
        }
    }

    @JvmStatic
    fun startCall(call: Call) {
        scopes.get()?.start(call)
    }

    @JvmStatic
    fun endCall(call: Call) {
        scopes.get()?.end(call)
    }

    private class RequestScope {
        private var cancelled = false
        private var currentCall: Call? = null

        @Synchronized
        fun start(call: Call) {
            if (cancelled) throw CancellationException()
            currentCall = call
        }

        @Synchronized
        fun end(call: Call) {
            if (currentCall === call) currentCall = null
        }

        @Synchronized
        fun cancel() {
            cancelled = true
            currentCall?.cancel()
        }
    }
}

package com.mss9ln.sky

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun <T> driveOperation(block: (CloudTransport, () -> Unit) -> T): T = withContext(Dispatchers.IO) {
    val context = currentCoroutineContext()
    suspendCancellableCoroutine { waiting ->
        val calls = CloudCallRegistry()
        waiting.invokeOnCancellation { calls.cancel() }
        if (waiting.isActive) {
            try {
                waiting.resume(block(HttpsCloudTransport.registered(calls), context::ensureActive))
            } catch (error: Exception) {
                waiting.resumeWithException(error)
            }
        }
    }
}

internal class CloudCallRegistry {
    private val cancelled = AtomicBoolean()
    private val active = AtomicReference<Call?>()

    fun cancel() {
        cancelled.set(true)
        active.get()?.cancel()
    }

    fun <T> execute(call: Call, consume: () -> T): T {
        check(active.compareAndSet(null, call))
        try {
            if (cancelled.get()) call.cancel()
            return consume()
        } finally {
            active.set(null)
        }
    }
}

package rocks.urzahil.cadence.data.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** Sent with every request: some podcast hosts block the default `okhttp/x.y` agent. */
const val CADENCE_USER_AGENT = "Cadence-Podcast/1.0 (Android)"

/** Adds [CADENCE_USER_AGENT] unless the request already sets its own. */
object UserAgentInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header("User-Agent") != null) return chain.proceed(request)
        return chain.proceed(request.newBuilder().header("User-Agent", CADENCE_USER_AGENT).build())
    }
}

/**
 * Runs the blocking [Call.execute] and hands the response to [block], cancelling the call as
 * soon as the calling coroutine is cancelled. That aborts a blocked connect or socket read
 * (including reads of the body inside [block]) instead of waiting for a timeout.
 *
 * A watcher coroutine does the cancelling, so the caller must run on a dispatcher with more
 * than one thread (such as Dispatchers.IO) for the abort to be immediate.
 */
suspend fun <T> Call.executeCancellable(block: suspend (Response) -> T): T = coroutineScope {
    val call = this@executeCancellable
    val finished = AtomicBoolean(false)
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!finished.get()) call.cancel()
        }
    }
    try {
        call.execute().use { response -> block(response) }
    } catch (e: IOException) {
        // A call aborted by cancellation fails with "Canceled": report the cancellation instead.
        ensureActive()
        throw e
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}

package kz.kbtu.releaseflow.data.remote

import kotlinx.coroutines.delay
import retrofit2.HttpException
import java.io.IOException

/**
 * Retries a network call on transient failures — no connection, timeouts, 5xx and 429 — with
 * exponential back-off (0.5 s, 1 s, 2 s). Anything else (4xx: wrong token, not found…) is
 * rethrown at once, because a retry would not change the answer. Used by every repository that
 * talks to a server and by the sync worker.
 */
suspend fun <T> retryOnNetwork(
    times: Int = 3,
    initialDelayMs: Long = 500,
    block: suspend (attempt: Int) -> T,
): T {
    var delayMs = initialDelayMs
    repeat(times - 1) { attempt ->
        try {
            return block(attempt)
        } catch (e: IOException) {
            // fall through to the delay
        } catch (e: HttpException) {
            if (!e.isTransient) throw e
        }
        delay(delayMs)
        delayMs *= 2
    }
    return block(times - 1)
}

/** Server-side hiccups and rate limits are worth a second try; client errors are not. */
val HttpException.isTransient: Boolean
    get() = code() >= 500 || code() == 429 || code() == 408

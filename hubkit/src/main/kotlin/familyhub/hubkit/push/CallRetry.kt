package familyhub.hubkit.push

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/**
 * The retry of a call's answer and decline (`fh:docs/PUSH.md`, "Calls"): on 408, 429, 5xx and network errors only;
 * waits 1 s, doubling, or the answer's `Retry-After` (at most 60 s); gives up once the next try would come after the
 * deadline (a call's [PushCall.answerDeadline], `exp` + 15 s). Any other error is thrown at once.
 *
 * Ported from `CallRetry` in `fh:ios/HubKit/Sources/HubKit/Push/PublicNotifyClient.swift` (family-hub v1.11.0).
 *
 * @param now the clock (tests inject theirs).
 * @param sleep the wait between tries (tests advance their clock instead).
 */
class CallRetry(
    private val now: () -> Instant = Instant::now,
    private val sleep: suspend (Duration) -> Unit = { delay(it.toMillis()) },
) {
    /**
     * Runs [attempt] until it succeeds, fails with an error that is not retried, or the deadline comes; the last error
     * is thrown then.
     */
    suspend fun <T> run(until: Instant, attempt: suspend () -> T): T {
        var delaySeconds = FIRST_DELAY_SECONDS
        while (true) {
            try {
                return attempt()
            } catch (e: HubError) {
                if (!isRetryable(e)) throw e
                // Retry-After replaces this wait only; the doubling goes on underneath.
                val wait = Duration.ofSeconds(e.retryAfter?.toLong()?.coerceAtMost(MAX_DELAY_SECONDS) ?: delaySeconds)
                if (now().plus(wait) > until) throw e
                sleep(wait)
                delaySeconds = (delaySeconds * 2).coerceAtMost(MAX_DELAY_SECONDS)
            }
        }
    }

    companion object {
        /** The first wait, in seconds. */
        const val FIRST_DELAY_SECONDS = 1L

        /** The longest wait, for `Retry-After` and for the doubling, in seconds. */
        const val MAX_DELAY_SECONDS = 60L

        /** 408, 429 and 5xx, and no answer at all (`offline`, or `unreachable` without a status). */
        fun isRetryable(error: Throwable): Boolean {
            if (error !is HubError) return false
            val status = error.status
            if (status != 0) return status == 408 || status == 429 || status in 500..599
            return error.code == HubErrorCode.Offline || error.code == HubErrorCode.Unreachable
        }
    }
}

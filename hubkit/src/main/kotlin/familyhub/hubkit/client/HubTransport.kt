package familyhub.hubkit.client

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An answer of the hub: the status, the headers and the whole body. */
class HubAnswer(val status: Int, val headers: Headers, val body: ByteArray)

/**
 * The HTTP layer under [HubClient] and `Discovery` (`fh:ios/HubKit/Sources/HubKit/Client/HubTransport.swift`,
 * family-hub v1.11.0): an OkHttp client that keeps no cookies and no cache and never follows a redirect (a redirect
 * would carry the session header to wherever it points), and the mapping of answers to [HubError].
 */
object HubTransport {
    /** The base client when the app passes none: one for the process, so its connection pool is shared. */
    val defaultClient: OkHttpClient by lazy { OkHttpClient() }

    /**
     * A client on [base]'s connection pool and dispatcher with cookies, caching, redirects and authentication retries
     * off whatever [base] says. The read and write timeouts are 60 seconds, as URLSession's request timeout.
     *
     * [base]'s interceptors stay: the app must not give a base with one that logs headers (the session token is in
     * `Authorization`) or adds any (`Origin` and `Sec-Fetch-*` must never be sent).
     */
    fun hardened(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        // A 401 is the hub's answer, never a prompt for credentials to retry with.
        .authenticator(Authenticator.NONE)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private const val TIMEOUT_SECONDS = 60L

    /**
     * Sends [request] on [http] and reads the whole answer. A transport failure becomes [HubError]: `offline` when
     * [isOnline] says the device has no network, `unreachable` otherwise. Cancelling the coroutine cancels the call.
     *
     * With [maxBody] the body is read only as far as [maxBody] + 1 bytes, however long the hub says it is: a caller
     * that checks the size itself sees an answer that is too large, and the app never holds more.
     */
    suspend fun send(http: OkHttpClient, request: Request, isOnline: () -> Boolean, maxBody: Int? = null): HubAnswer =
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            // Only the coroutine's own cancellation is a cancellation: OkHttp also cancels a call that runs past the
            // base client's call timeout, and that is a hub that did not answer.
            val cancelled = AtomicBoolean(false)
            continuation.invokeOnCancellation {
                cancelled.set(true)
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(failure(cancelled.get(), e, isOnline))
                }

                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use { HubAnswer(it.code, it.headers, readBody(it.body, maxBody)) }
                    } catch (e: IOException) {
                        continuation.resumeWithException(failure(cancelled.get(), e, isOnline))
                        return
                    }
                    continuation.resume(answer)
                }
            })
        }

    private fun readBody(body: ResponseBody, maxBody: Int?): ByteArray {
        if (maxBody == null) return body.bytes()
        val source = body.source()
        source.request(maxBody.toLong() + 1)
        return source.readByteArray(minOf(source.buffer.size, maxBody.toLong() + 1))
    }

    private fun failure(cancelled: Boolean, e: IOException, isOnline: () -> Boolean): Exception = when {
        cancelled -> CancellationException("the call was cancelled").apply { initCause(e) }
        !isOnline() -> HubError.offline(e)
        else -> HubError.unreachable(message = e.toString(), cause = e)
    }

    /** True when the answer says it is JSON. */
    fun isJson(headers: Headers): Boolean =
        (headers["Content-Type"] ?: "").lowercase().contains("application/json")

    /**
     * The error of an answer that is not a `2xx`. A redirect (`3xx`) is never followed and is `unreachable`, whatever
     * its body. JSON: the hub's `{"error","message",…}` (a JSON answer without a usable code is `internal`); anything
     * else, a proxy's page included, is `unreachable`.
     */
    fun error(answer: HubAnswer): HubError {
        val status = answer.status
        if (status in 300..399) return HubError.unreachable(status, "the hub answered $status, a redirect")
        if (!isJson(answer.headers)) return HubError.unreachable(status, "the hub answered $status without JSON")
        val body = try {
            HubJson.parse(answer.body) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: JsonObject(emptyMap())
        val wire = body.string("error") ?: ""
        val retry = answer.headers["Retry-After"]?.trim(' ', '\t')?.toIntOrNull()
        return HubError(
            code = if (wire.isEmpty()) HubErrorCode.Internal else HubErrorCode.fromWire(wire),
            status = status,
            message = body.string("message") ?: "HTTP $status",
            module = body.string("module"),
            reason = body.string("reason"),
            retryAfter = retry?.takeIf { it > 0 },
            details = JsonObject(body - "error" - "message"),
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

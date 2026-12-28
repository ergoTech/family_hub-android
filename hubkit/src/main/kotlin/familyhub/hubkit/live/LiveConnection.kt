package familyhub.hubkit.live

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** What a viewer's connection reports, in order: the module's messages, then one [Closed] at the end. */
sealed interface LiveEvent {
    data class Message(val message: LiveMessage) : LiveEvent

    data class Closed(val close: LiveClose) : LiveEvent
}

/**
 * One open viewer WebSocket of a live session (`HubApi.openLive`): the module's messages come as [events], the person's
 * input goes with [send]. It ends once: the hub or the module closes it ([LiveEvent.Closed] with the code), the line drops
 * ([LiveClose.ABNORMAL]), or the viewer closes it ([close], after which no event comes)
 * (`fh:ios/HubKit/Sources/HubKit/Live/LiveConnection.swift`, family-hub v1.22.0).
 */
interface LiveConnection {
    /** The module's messages and the end, for one collector. It completes after [LiveEvent.Closed], and after [close]. */
    val events: Flow<LiveEvent>

    /** Sends one input, after those sent before it. False once the connection is over, or for one past the wire's limits. */
    fun send(input: LiveInput): Boolean

    /** Closes it normally (1000): the viewer leaves, and the session lives on. */
    fun close()
}

/**
 * The hub's WebSocket on OkHttp: the hub's own client (no cookies, no redirects), the app's `Authorization: Session
 * <token>` and `User-Agent`, and no `Origin`, as a native client sends none.
 */
internal class WebSocketLiveConnection private constructor() : WebSocketListener(), LiveConnection {
    // Bounded: a screen that does not keep up holds the socket's reader back, and TCP the hub, instead of the frames
    // piling up here. (The viewer hands frames to its queue at once, so in practice nothing waits.)
    private val channel = Channel<LiveEvent>(BUFFERED_EVENTS)
    override val events: Flow<LiveEvent> = flow {
        // A channel the viewer's own [close] cancelled just ends the events.
        while (true) emit(channel.receiveCatching().getOrNull() ?: break)
    }

    /** Completed by the upgrade, or failed with the error to throw. */
    private val opening = CompletableDeferred<Unit>()
    private val finished = AtomicBoolean(false)
    private lateinit var socket: WebSocket
    private lateinit var isOnline: () -> Boolean

    /** A message came already: a `session` from now on is not the hub's. Only the reader's thread uses it. */
    private var sawMessage = false

    override fun send(input: LiveInput): Boolean {
        val json = input.json ?: return false
        return !finished.get() && socket.send(json)
    }

    override fun close() {
        val first = finished.compareAndSet(false, true)
        // Also after the end: the socket's reader may wait for room for it.
        channel.cancel()
        if (!first) return
        // What was sent before goes out first (a «Done» and the close right after it).
        socket.close(LiveClose.NORMAL, null)
        // A hub that does not answer the close must not keep the socket open while the app is in the background.
        CLEANUP.launch {
            delay(CLOSE_GRACE_MS)
            socket.cancel()
        }
    }

    // The socket's reader

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opening.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        // The hub's `session` is its own first message, before anything of the module: one after any other message is a
        // module's, forged, and goes (a second line behind the hub's own filter).
        val first = !sawMessage
        sawMessage = true
        val message = LiveMessage.decode(text) ?: return
        if (first || message !is LiveMessage.Session) report(LiveEvent.Message(message))
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        sawMessage = true
        if (bytes.size > LiveWire.MAX_BINARY) return
        LiveMessage.decode(bytes.toByteArray())?.let { report(LiveEvent.Message(it)) }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        end(LiveClose(code, reason))
        webSocket.close(LiveClose.NORMAL, null)
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (opening.completeExceptionally(upgradeError(response?.code, response?.header("Retry-After"), t, isOnline()))) return
        end(LiveClose(LiveClose.ABNORMAL))
    }

    private fun report(event: LiveEvent) {
        if (!finished.get()) channel.trySendBlocking(event)
    }

    /** The one end: [LiveEvent.Closed], then the events complete. */
    private fun end(close: LiveClose) {
        if (!finished.compareAndSet(false, true)) return
        channel.trySendBlocking(LiveEvent.Closed(close))
        channel.close()
    }

    companion object {
        /** How long the upgrade may take. */
        private const val OPEN_TIMEOUT_MS = 20_000L

        /** How often the viewer pings: a dead line (the network gone without a word) shows within two of them. */
        private const val PING_SECONDS = 15L

        private const val CLOSE_GRACE_MS = 3_000L
        private const val BUFFERED_EVENTS = 16

        private val CLEANUP = CoroutineScope(Dispatchers.Default)

        /**
         * Opens the WebSocket of [request] and waits for its upgrade. Throws [HubError] for an answer that is no upgrade
         * and for a network failure, also when it takes longer than [timeoutMs]. Cancelling the coroutine drops it.
         */
        suspend fun open(
            http: OkHttpClient,
            request: Request,
            isOnline: () -> Boolean,
            timeoutMs: Long = OPEN_TIMEOUT_MS,
        ): LiveConnection {
            val client = http.newBuilder().pingInterval(PING_SECONDS, TimeUnit.SECONDS).build()
            val connection = WebSocketLiveConnection()
            connection.isOnline = isOnline
            connection.socket = client.newWebSocket(request, connection)
            try {
                withTimeoutOrNull(timeoutMs) { connection.opening.await() }
                    ?: throw HubError.unreachable(message = "the live view did not open in time")
            } catch (e: Exception) {
                connection.finished.set(true)
                connection.socket.cancel()
                connection.channel.cancel()
                throw e
            }
            return connection
        }

        /**
         * The error of an upgrade that did not happen: the hub's refusal by its [status], else the network's [failure].
         * The body of a refusal is not needed: the contract names one code for each status.
         */
        internal fun upgradeError(status: Int?, retryAfter: String?, failure: Throwable?, online: Boolean): Exception = when (status) {
            null, 101 -> when {
                failure is CancellationException -> failure
                failure is IOException && !online -> HubError.offline(failure)
                else -> HubError.unreachable(message = "the upgrade did not happen: ${failure?.javaClass?.simpleName}", cause = failure)
            }
            401 -> HubError(HubErrorCode.NoSession, status)
            403 -> HubError(HubErrorCode.Forbidden, status)
            404 -> HubError(HubErrorCode.NotFound, status)
            429 -> HubError(HubErrorCode.RateLimited, status, retryAfter = retryAfter?.trim()?.toIntOrNull()?.takeIf { it > 0 })
            else -> HubError.unreachable(status, "the hub answered $status to the upgrade")
        }
    }
}

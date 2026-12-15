package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the system says about the network (G2): a flag Compose observes (`NetworkMonitor` of
 * `fh:ios/FamilyHub/Model/HubConnection.swift`, family-hub v1.11.0). Fakes and tests drive it by hand with [set]; the
 * live one ([liveNetworkMonitor]) follows the system's default network.
 *
 * @param onStop what [stop] does: the live monitor unregisters its callback.
 */
@Stable
class NetworkMonitor(initiallyOnline: Boolean = true, private val onStop: () -> Unit = {}) {
    /** The device has a network that reaches the internet. */
    var isOnline: Boolean by mutableStateOf(initiallyOnline)
        private set

    private var stopped = false

    fun set(online: Boolean) {
        if (isOnline != online) isOnline = online
    }

    /** Stops listening to the system. A second call does nothing. */
    fun stop() {
        if (stopped) return
        stopped = true
        onStop()
    }
}

/**
 * The retry schedule of the offline states (IA G3): 2, 5 and 10 s, then every 30 s (`RetrySchedule` of
 * `HubConnection.swift`). The connection banner's loop ([HubConnection]) and the full-screen "hub offline" retry share it.
 */
object RetrySchedule {
    val delays: List<Duration> = listOf(2.seconds, 5.seconds, 10.seconds)
    val steady: Duration = 30.seconds

    /** The wait before the retry with the number [attempt], counted from 0. */
    fun delay(attempt: Int, delays: List<Duration> = this.delays, steady: Duration = this.steady): Duration =
        delays.getOrElse(attempt) { steady }
}

/**
 * Whether the active hub can be reached (G2, G3), and how it gets back (`HubConnection` of `HubConnection.swift`): the
 * banner reads [problem]; [failed] and [succeeded] come from every call through [ActiveHub.call]; the retry schedule
 * is [RetrySchedule], and a retry also runs at once when the network returns and when the app comes back to the front.
 * Read and changed on the main thread.
 *
 * @param scope where the retries run; the main thread's.
 */
@Stable
class HubConnection(
    private val scope: CoroutineScope,
    private val delays: List<Duration> = RetrySchedule.delays,
    private val steady: Duration = RetrySchedule.steady,
) {
    enum class Problem {
        /** The device has no network (G2). */
        DeviceOffline,

        /** The network is there but the hub does not answer (G3). */
        HubUnreachable,
    }

    /** What is wrong now; null while the hub answers. */
    var problem: Problem? by mutableStateOf(null)
        private set

    /** A retry is running. */
    var isRetrying: Boolean by mutableStateOf(false)
        private set

    /** Grows each time the hub answers again after a problem. */
    var recoveries: Int by mutableIntStateOf(0)
        private set

    /** Is the hub there? Discovery needs no session, so it works whatever the person's state. */
    var probe: suspend () -> Boolean = { false }

    /** Runs when the hub answers again after a problem. */
    var onRecovery: () -> Unit = {}

    private var deviceOnline = true
    private var loop: Job? = null

    /** [stop] was called: a read of the old hub that ends later must not bring the retries back. */
    private var stopped = false

    /** A call could not reach the hub. Other errors are not a connection problem. */
    fun failed(error: HubError) {
        if (stopped || !error.isConnectivity) return
        problem = if (error.code == HubErrorCode.Offline || !deviceOnline) Problem.DeviceOffline else Problem.HubUnreachable
        if (loop?.isActive != true && deviceOnline) startLoop(immediately = false)
    }

    /** A call got an answer. */
    fun succeeded() {
        if (problem != null) recovered()
    }

    /**
     * The network came or went. The shell also says how it is each time it appears: what the connection knows already is
     * not a change, and leaves the retries to their schedule.
     */
    fun networkChanged(online: Boolean) {
        if (stopped) return
        val changed = online != deviceOnline
        deviceOnline = online
        if (!online) {
            problem = Problem.DeviceOffline
            loop?.cancel()
            loop = null
            isRetrying = false
        } else if (changed && problem != null) {
            retryNow()
        }
    }

    /** «Retry», the foreground, a network change: try at once, then go on with the schedule. */
    fun retryNow() {
        if (!stopped && problem != null) startLoop(immediately = true)
    }

    /** The hub is no longer the active one: no more retries. */
    fun stop() {
        stopped = true
        loop?.cancel()
        loop = null
        isRetrying = false
    }

    private fun startLoop(immediately: Boolean) {
        loop?.cancel()
        loop = scope.launch {
            var attempt = 0
            var waits = !immediately
            while (true) {
                if (waits) {
                    delay(RetrySchedule.delay(attempt, delays, steady))
                    attempt += 1
                }
                waits = true
                isRetrying = true
                // A cancelled loop leaves `isRetrying` to whoever cancelled it: a newer loop owns it by then.
                val answered = try {
                    probe()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
                isRetrying = false
                if (answered) {
                    recovered()
                    return@launch
                }
                // Without a network the next try waits for the network's return ([networkChanged]).
                if (!deviceOnline) return@launch
            }
        }
    }

    private fun recovered() {
        loop?.cancel()
        loop = null
        isRetrying = false
        problem = null
        recoveries += 1
        onRecovery()
    }
}

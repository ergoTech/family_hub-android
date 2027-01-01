package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.time.Instant

/**
 * Family → «Notifications and calls», the logic (`NotifySettingsModel` of
 * `fh:ios/FamilyHub/UI/Family/NotifySettingsModel.swift`, family-hub v1.23.0): the services that notify, with a switch
 * per kind they declare, and the person's devices with «Ring this device», «Remove» and the tests. Switches are
 * optimistic: one flips at once and flips back when the hub says no. Read and changed on the main thread; Compose
 * observes its fields.
 *
 * Android has no watch of its own to register, so the iPhone page's Apple Watch rows are not here. The switches, the
 * devices and the tests need no app session (`fh:internal/notify/switches.go`).
 */
@Stable
class NotifySettingsModel(private val hub: ActiveHub) {
    /** Whether the hub can push to this phone. */
    enum class Reach {
        Yes,

        /** The hub takes no Android app's token (discovery has no `fcm`). */
        HubCannot,

        /** Google gives this phone no token, or the build has no Firebase. */
        PhoneCannot,
    }

    /** The name of [module] on the page: as its tab shows it, else the manifest's, which the settings carry. */
    fun name(module: NotifyModule): String = hub.moduleName(module.id, fallback = module.name)

    /** What the hub last said; null until the first read. */
    var settings: NotifySettings? by mutableStateOf(null)
        private set

    /** The first read failed and there is nothing to show yet. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** A write the hub refused: the page shows it once ([dismissError]). */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** A read again failed while the page showed what it had: said once, until a read succeeds. */
    private var toldRevalidation = false

    private val phone = hub.model.env.phone

    /** «Confirmations»: this phone's keys on a hub that takes them; null where the app offers none. */
    val confirmKeys: ConfirmKeysModel? =
        phone?.takeIf { hub.document?.confirm == true }?.let { ConfirmKeysModel(hub, it, registered = { load() }) }

    /** This phone's device id on the hub, when the app made one. */
    var thisDeviceId: String? by mutableStateOf(null)
        private set

    /** Null where the app has no phone to register (the demo). */
    var reach: Reach? by mutableStateOf(null)
        private set

    private var notificationsAllowed by mutableStateOf(true)
    private var fullScreenAllowed by mutableStateOf(true)

    /** A test of a device, or «Get them on this device» ([THIS_PHONE]): one at a time. */
    var running: Any? by mutableStateOf(null)
        private set

    /** The key in [running] of the test of [kind] on [device]. */
    fun testKey(device: PushDevice, kind: NotifyKind): Any = device.id to kind

    /** The words of what was just done, until the screen has shown them ([consumeFlash]). */
    var flash: Int? by mutableStateOf(null)
        private set

    fun consumeFlash() {
        flash = null
    }

    /** The person's devices: this phone first, then by the last use. */
    val devices: List<PushDevice>
        get() = settings?.devices.orEmpty().sortedWith(
            compareByDescending<PushDevice> { it.id == thisDeviceId }.thenByDescending { it.lastUsedAt ?: Instant.MIN },
        )

    fun isThisDevice(device: PushDevice): Boolean = device.id == thisDeviceId

    /** The hub has this phone's push token, so its notifications and calls come here. */
    val phoneGetsPushes: Boolean get() = settings?.devices.orEmpty().any { isThisDevice(it) && it.alerts }

    /** This phone could be on the hub and is not: «Get them on this device». */
    val offersThisPhone: Boolean
        get() = settings?.push == true && reach == Reach.Yes && settings?.devices.orEmpty().none(::isThisDevice)

    /** The system does not let the app show notifications, while the hub sends this phone some. */
    val systemOff: Boolean get() = !notificationsAllowed && phoneGetsPushes

    /** A call cannot light this phone's dark screen, while the hub calls this phone. */
    val fullScreenOff: Boolean get() = !fullScreenAllowed && phoneGetsPushes

    /**
     * The tests a device's card offers, in order. This phone and another Android phone: both through their one push token,
     * none without one. An iPhone or a watch: none, as the iPhone app offers none for another's.
     */
    fun testKinds(device: PushDevice): List<NotifyKind> =
        if (device.isApple || !device.alerts) emptyList() else listOf(NotifyKind.CALL, NotifyKind.ALERT)

    /** «Ring this device» means something: an iPhone or a watch always; another app's device only with its push token. */
    fun showsRing(device: PushDevice): Boolean = device.isApple || device.alerts

    private val PushDevice.isApple: Boolean get() = platform == "ios" || platform == "watchos"

    /** What the system lets the app do now; the person may just be back from its settings. */
    fun readSystem() {
        val system = hub.model.env.notifications ?: return
        notificationsAllowed = system.allowed
        fullScreenAllowed = system.fullScreenCalls
    }

    /** A switch the page flips at once. */
    private sealed interface Key {
        /** One kind of one module. */
        data class Module(val id: String, val kind: NotifyKind) : Key

        /** «Ring this device». */
        data class Ring(val deviceId: String) : Key
    }

    // The invariant: a switch shows what the person tapped last, and once nothing is on its way, what the hub has.
    //  - [confirmed]: what the hub is known to have for a key since the last read, which the page took in whole, or a
    //    write it accepted. A refused tap goes back to it, not to what the page showed (that may be an older tap's
    //    value the hub never took).
    //  - [taps]: the number of the last tap of a key. Only the last tap changes the page when it ends; an older one
    //    only teaches [confirmed].
    //  - A read is taken only if no write was on its way while it ran ([writeEpoch] did not move, [writing] is 0);
    //    (a write that began or ended meanwhile moves it); otherwise the page is read again once the writes are over ([needsReload]), also after any refused write.
    private val confirmed = HashMap<Key, Boolean>()
    private val taps = HashMap<Key, Int>()
    private var writing = 0
    private var writeEpoch = 0
    private var needsReload = false

    /** The hub sends pushes at all (`GET /api/me/notify`, else the discovery document). */
    val hubSends: Boolean get() = settings?.push ?: (hub.document?.push == true)

    fun dismissError() {
        error = null
    }

    /** Reads the switches and the devices; a failed read leaves what the page shows, and tells the person once. */
    suspend fun load() {
        readSystem()
        try {
            repeat(MAX_READS) {
                val epoch = writeEpoch
                val fresh = hub.call { it.notifySettings() }
                // What this phone knows of itself, before the answer is judged: nothing suspends after that.
                val id = deviceId()
                val reached = reachNow()
                when {
                    // A tap is on its way: the page keeps what the person set, and reads again when the writes are over.
                    writing > 0 -> {
                        needsReload = true
                        return
                    }
                    // A tap began and ended while this read ran: its answer may be older than the tap.
                    epoch != writeEpoch -> Unit
                    else -> {
                        thisDeviceId = id
                        reach = reached
                        if (fresh != settings) settings = fresh
                        confirmed.clear()
                        loadError = null
                        toldRevalidation = false
                        confirmKeys?.show(fresh.devices)
                        return
                    }
                }
            }
            // Taps keep coming: the next read, or the end of the last write, settles it.
            needsReload = true
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (settings == null) {
                loadError = e
            } else if (!(e is HubError && e.isConnectivity) && !toldRevalidation) {
                // The page stays; an alert says it once (the banner says a connectivity problem).
                toldRevalidation = true
                error = e
            }
        }
    }

    /**
     * A service's switch for [kind]: flips at once, then asks the hub; when the hub refuses (or does not answer) the
     * switch goes back to what the hub has, unless a newer tap of the same switch has been made since.
     */
    suspend fun set(module: NotifyModule, kind: NotifyKind, on: Boolean) {
        val current = settings?.modules?.firstOrNull { it.id == module.id } ?: return
        if (!current.declares(kind)) return
        flip(Key.Module(module.id, kind), current.isOn(kind), on, R.string.push_stepup_switches) {
            it.setNotify(module.id, kind, on)
        }
    }

    /** «Ring this device», as optimistic as a service's switch. */
    suspend fun setRing(device: PushDevice, on: Boolean) {
        val current = settings?.devices?.firstOrNull { it.id == device.id } ?: return
        flip(Key.Ring(device.id), current.ring, on, R.string.push_stepup_devices) { it.setDeviceRing(device.id, on) }
    }

    private suspend fun flip(key: Key, current: Boolean, on: Boolean, stepUp: Int, write: suspend (HubApi) -> Unit) {
        // Nothing of this switch is on its way, or the page shows the hub's value: the page's value is the hub's.
        confirmed.putIfAbsent(key, current)
        val tap = (taps[key] ?: 0) + 1
        taps[key] = tap
        show(key, on)
        var accepted = false
        tracked(
            onEnd = {
                if (accepted) {
                    confirmed[key] = on
                } else {
                    needsReload = true
                    if (taps[key] == tap) confirmed[key]?.let { show(key, it) }
                }
            },
        ) {
            hub.call(stepUp = hub.text(stepUp)) { write(it) }
            accepted = true
        }
    }

    /**
     * «Remove»: the device goes from the hub; this phone's own entry and keys are forgotten too, and the app does not put it
     * there again until the person turns it on. A device already gone is taken off the list.
     */
    fun remove(device: PushDevice): Job = hub.model.launch {
        val mine = isThisDevice(device)
        var removed = false
        tracked(
            onEnd = {
                if (!removed) return@tracked
                settings = settings?.let { now -> now.copy(devices = now.devices.filter { it.id != device.id }) }
                flash = R.string.push_device_removed
            },
        ) {
            val delete: suspend () -> Unit = {
                var gone = false
                try {
                    hub.call(stepUp = hub.text(R.string.push_stepup_devices)) {
                        try {
                            it.deleteDevice(device.id)
                        } catch (e: HubError) {
                            if (e.code != HubErrorCode.NotFound) throw e
                        }
                        gone = true
                    }
                } catch (e: ActionDroppedException) {
                    // The person switched hubs while the hub deleted it: the answer is dropped, the deletion is not.
                    if (!gone) throw e
                }
            }
            val place = place()
            if (mine && phone != null && place != null) phone.turnOff(place.first, place.second, delete) else delete()
            removed = true
        }
        if (removed && mine) confirmKeys?.show(settings?.devices.orEmpty())
    }

    /** «Test call» or «Test notification» to [device]. */
    fun test(device: PushDevice, kind: NotifyKind): Job = hub.model.launch {
        // The demo has no push service behind it: nothing would arrive.
        if (hub.model.isDemo) return@launch hub.model.explainDemo(R.string.demo_cant_notify)
        whileRunning(testKey(device, kind)) {
            hub.call { it.testDevice(device.id, kind) }
            flash = if (kind == NotifyKind.CALL) R.string.push_test_call_sent else R.string.push_test_alert_sent
        }
    }

    /** «Get them on this device»: puts this phone on the hub, then reads the page again. */
    fun turnOnThisPhone(): Job = hub.model.launch {
        val phone = phone ?: return@launch
        val (origin, person) = place() ?: return@launch
        whileRunning(THIS_PHONE) {
            hub.call(stepUp = hub.text(R.string.push_stepup_devices)) { phone.turnOn(hub.phoneTarget(it, origin, person)) }
            load()
        }
    }

    private suspend fun whileRunning(key: Any, work: suspend () -> Unit) {
        if (running != null) return
        running = key
        try {
            work()
        } catch (_: ActionDroppedException) {
            // The step-up was cancelled, or the hub is not in front any more.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        } finally {
            running = null
        }
    }

    /** A write of the page: reads that run across it are not taken, and what the hub refuses is said. */
    private suspend fun tracked(onEnd: () -> Unit, write: suspend () -> Unit) {
        writeEpoch++
        writing++
        var failure: Throwable? = null
        try {
            write()
        } catch (_: ActionDroppedException) {
            // Cancelled or no longer wanted: the page says nothing.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e
        } finally {
            writing--
            // The end of a write moves the epoch too: a read that ran while it was on its way may have the old value.
            writeEpoch++
            onEnd()
            failure?.let { error = it }
        }
        if (writing == 0 && needsReload) {
            needsReload = false
            load()
        }
    }

    private fun place(): Pair<HubOrigin, String>? {
        val origin = HubOrigin.parse(hub.saved.origin) ?: return null
        val person = hub.me?.person?.id ?: return null
        return origin to person
    }

    private suspend fun deviceId(): String? = place()?.let { (origin, person) -> phone?.deviceId(origin, person) }

    private suspend fun reachNow(): Reach? = when {
        phone == null -> null
        hub.document?.fcm != true -> Reach.HubCannot
        phone.hasToken() -> Reach.Yes
        else -> Reach.PhoneCannot
    }

    private fun show(key: Key, on: Boolean) {
        val now = settings ?: return
        settings = when (key) {
            is Key.Module -> now.copy(modules = now.modules.map { if (it.id == key.id) it.with(key.kind, on) else it })
            is Key.Ring -> now.copy(devices = now.devices.map { if (it.id == key.deviceId) it.copy(ring = on) else it })
        }
    }

    companion object {
        /** [running] while «Get them on this device» is. */
        const val THIS_PHONE = "this phone"

        /** Reads again at most this often when taps keep landing while a read runs. */
        private const val MAX_READS = 3
    }
}

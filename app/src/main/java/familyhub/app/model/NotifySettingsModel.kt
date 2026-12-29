package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.CancellationException

/**
 * Family → «Notifications and calls», the logic (`NotifySettingsModel` of
 * `fh:ios/FamilyHub/UI/Family/NotifySettingsModel.swift`, family-hub v1.11.0): the services that notify, with a switch
 * per kind they declare. Switches are optimistic: one flips at once and flips back when the hub says no. Read and
 * changed on the main thread; Compose observes its fields.
 *
 * This page holds the switches and this phone's confirmation keys ([confirmKeys]); the devices part of the iPhone page
 * (this phone, ring, tests) is not here yet (T7.6). The switches route needs no app session
 * (`fh:internal/notify/switches.go`), so it works for an Android session as it is.
 */
@Stable
class NotifySettingsModel(private val hub: ActiveHub) {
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

    /** «Confirmations»: this phone's keys on a hub that takes them; null where the app offers none. */
    val confirmKeys: ConfirmKeysModel? =
        hub.model.env.phone?.takeIf { it.offersKeys && hub.document?.confirm == true }?.let { ConfirmKeysModel(hub, it) }

    /** The hub has this phone's push token, so its notifications come here. */
    var phoneGetsPushes: Boolean by mutableStateOf(false)
        private set

    /** A switch of one kind of one module. */
    private data class Key(val moduleId: String, val kind: NotifyKind)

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

    /** Reads the switches; a failed read leaves what the page shows, and tells the person once. */
    suspend fun load() {
        try {
            repeat(MAX_READS) {
                val epoch = writeEpoch
                val fresh = hub.call { it.notifySettings() }
                when {
                    // A tap is on its way: the page keeps what the person set, and reads again when the writes are over.
                    writing > 0 -> {
                        needsReload = true
                        return
                    }
                    // A tap began and ended while this read ran: its answer may be older than the tap.
                    epoch != writeEpoch -> Unit
                    else -> {
                        if (fresh != settings) settings = fresh
                        confirmed.clear()
                        loadError = null
                        toldRevalidation = false
                        phoneGetsPushes = getsPushes(fresh.devices)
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
        val key = Key(module.id, kind)
        // Nothing of this switch is on its way, or the page shows the hub's value: the page's value is the hub's.
        confirmed.putIfAbsent(key, current.isOn(kind))
        val tap = (taps[key] ?: 0) + 1
        taps[key] = tap
        writeEpoch++
        writing++
        show(key, on)
        var accepted = false
        var failure: Throwable? = null
        try {
            hub.call(stepUp = hub.text(R.string.push_stepup_switches)) { it.setNotify(module.id, kind, on) }
            accepted = true
        } catch (_: ActionDroppedException) {
            // Cancelled or no longer wanted: the page says nothing, and the switch goes back.
            failure = null
        } catch (e: CancellationException) {
            failure = e
            throw e
        } catch (e: Exception) {
            failure = e
        } finally {
            writing--
            // The end of a write moves the epoch too: a read that ran while it was on its way may have the old value.
            writeEpoch++
            if (accepted) {
                confirmed[key] = on
            } else {
                needsReload = true
                if (taps[key] == tap) confirmed[key]?.let { show(key, it) }
            }
            if (failure != null && failure !is CancellationException) error = failure
        }
        if (writing == 0 && needsReload) {
            needsReload = false
            load()
        }
    }

    private suspend fun getsPushes(devices: List<PushDevice>): Boolean {
        val origin = HubOrigin.parse(hub.saved.origin) ?: return false
        val person = hub.me?.person?.id ?: return false
        val id = hub.model.env.phone?.deviceId(origin, person) ?: return false
        return devices.any { it.id == id && it.alerts }
    }

    private fun show(key: Key, on: Boolean) {
        val now = settings ?: return
        settings = now.copy(modules = now.modules.map { if (it.id == key.moduleId) it.with(key.kind, on) else it })
    }

    private companion object {
        /** Reads again at most this often when taps keep landing while a read runs. */
        const val MAX_READS = 3
    }
}

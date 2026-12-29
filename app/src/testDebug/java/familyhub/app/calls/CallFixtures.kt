package familyhub.app.calls

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.PushDeviceEntry
import kotlinx.coroutines.delay
import java.util.UUID

/** A stand-in for the phone's calls: records what it is told. */
class FakeCallSystem : CallSystem {
    data class Reported(val id: UUID, val caller: String, val handle: String)

    val reported = mutableListOf<Reported>()
    val ended = mutableMapOf<UUID, CallEnd>()

    /** The next call is refused. */
    var refuseNext = false

    override suspend fun reportIncoming(call: UUID, caller: String, handle: String) {
        reported += Reported(call, caller, handle)
        if (refuseNext) {
            refuseNext = false
            throw CallRefusedException("refused by the test")
        }
    }

    override fun reportEnded(call: UUID, reason: CallEnd) {
        ended[call] = reason
    }
}

/** A voice that says nothing and records it. */
class FakeSpeaker(var speakingMs: Long = 0, var canSpeak: Boolean = true) : CallSpeaker {
    val spoken = mutableListOf<String>()
    var prepared = 0
    var stopped = 0

    override fun prepare() {
        prepared++
    }

    override suspend fun speak(text: String): Boolean {
        if (!canSpeak) return false
        spoken += text
        delay(speakingMs)
        return true
    }

    override fun stop() {
        stopped++
    }
}

/** This phone as a device of the hub's viewer, kept in [store] as the app keeps it. */
fun FakeHub.addPhone(store: InMemoryPushEntryStore, bundle: String): PushDeviceEntry =
    addDevice(PushDeviceEntry.make(HubOrigin.parse(origin)!!, viewerId()!!), bundle).also(store::save)

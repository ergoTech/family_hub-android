package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.Me
import familyhub.hubkit.snapshot.HmacSnapshotNames
import familyhub.hubkit.snapshot.HubSnapshot
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.testing.SoftwareSessionCipher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext

/**
 * The snapshot tests' device: one snapshot store in a temporary folder (a software key, its own salt) that outlives
 * the app models made on it, as the files outlive the process; fake hubs behind a client that counts the reads and can
 * hold or fail them. The store's work runs where it is called, so the tests read the store as soon as a launch returns.
 */
internal class SnapshotRig {
    val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    val cipher = SoftwareSessionCipher()
    val store = SnapshotStore(Files.createTempDirectory("app-snapshots-").toFile(), cipher, HmacSnapshotNames(HmacSnapshotNames.makeSalt()))
    val origin: HubOrigin = HubOrigin.parse(FakeHub.DEFAULT_ORIGIN)!!

    fun close() = scope.cancel()

    /** The fake device on [fake], its client [api]; [saved] in place of the hubs the fakes say are saved. */
    fun env(fake: FakeHub, api: CountingHub = CountingHub(fake), saved: List<SavedHub>? = null): FakeEnv =
        FakeEnv(
            FakeAppEnvironment(
                hubs = listOf(fake),
                language = { "en" },
                snapshots = store,
                snapshotContext = EmptyCoroutineContext,
                client = { api },
            ),
            api,
            saved,
        )

    /** The app started on [env]: the launch, and its snapshot work, are over. */
    fun launch(env: AppEnvironment): AppModel {
        val model = AppModel(env, scope)
        runBlocking {
            model.start().join()
            model.snapshotSettled()
        }
        return model
    }

    /** The first launch on a hub: the shell's reads, and the snapshot is on disk. */
    fun firstLaunch(fake: FakeHub): Pair<AppModel, ActiveHub> {
        val model = launch(env(fake))
        val hub = model.active!!
        check(hub.state == HubState.Ready) { "the first launch: ${hub.state}" }
        check(found("per_alice") != null) { "no snapshot after the first launch" }
        return model to hub
    }

    fun found(person: String, at: HubOrigin = origin): HubSnapshot? =
        (store.read(at, person) as? SnapshotStore.Read.Found)?.snapshot

    /** The plaintext of a file, opened as the store opens it: the format byte, the nonce, the sealed JSON. */
    fun plaintext(person: String, at: HubOrigin = origin): String {
        val bytes = store.file(at, person).readBytes()
        val sealed = SessionCipher.Sealed(bytes.copyOfRange(1, 13), bytes.copyOfRange(13, bytes.size))
        return cipher.open(sealed, byteArrayOf(1) + "${at.string} $person".encodeToByteArray()).decodeToString()
    }
}

/** A [FakeAppEnvironment] with its counting client, and the saved hubs a test chose. */
internal class FakeEnv(val inner: FakeAppEnvironment, val api: CountingHub, private val saved: List<SavedHub>?) :
    AppEnvironment by inner {
    override fun savedHubs(): List<SavedHub> = saved ?: inner.savedHubs()
}

/** The fake hub's client: counts the reads in order, and holds or fails those a test says. */
internal class CountingHub(private val fake: FakeHub) : HubApi by fake {
    private val calls = mutableListOf<String>()

    /** Set: discovery waits for it. */
    @Volatile var holdDiscovery: CompletableDeferred<Unit>? = null

    /** Set: `GET /api/account` waits for it. */
    @Volatile var holdAccount: CompletableDeferred<Unit>? = null

    /** Set: `GET /api/me` throws it. */
    @Volatile var meFailure: HubError? = null

    /** The calls sent, in order. */
    fun calls(): List<String> = synchronized(calls) { calls.toList() }

    fun count(name: String): Int = calls().count { it == name }

    private fun record(name: String) = synchronized(calls) { calls += name }

    override suspend fun discovery(): DiscoveryFetch {
        record("discovery")
        holdDiscovery?.await()
        return fake.discovery()
    }

    override suspend fun me(): Me {
        record("me")
        meFailure?.let { throw it }
        return fake.me()
    }

    override suspend fun account(): Account {
        record("account")
        holdAccount?.await()
        return fake.account()
    }

    override suspend fun setModuleEnabled(id: String, enabled: Boolean) {
        record("setModuleEnabled")
        fake.setModuleEnabled(id, enabled)
    }
}

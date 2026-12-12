package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import java.time.Instant

/** The test values of `fh:ios/HubKit/Tests/HubKitTests/Client/StubURLProtocol.swift` (family-hub v1.11.0). */
internal val tokenA = "A".repeat(42) + "a"
internal val tokenB = "B".repeat(42) + "b"

internal val testIdentity = ClientIdentity(version = "1.0.0", model = "Pixel 9", systemVersion = "16")

internal fun signedInJson(token: String, session: String = "ses_phone22222222222") =
    """{"person":{"id":"per_alice22222222222","name":"Alice","role":"owner","superadmin":true},""" +
        """"account":{"id":"acc_family2222222222","name":"The Example Family"},""" +
        """"session":{"id":"$session","token":"$token","kind":"app","expires_at":"2026-12-15T16:40:00.000Z",""" +
        """"idle_timeout_seconds":43200}}"""

internal const val ME_JSON =
    """{"person":{"id":"per_alice22222222222","name":"Alice","role":"owner","superadmin":true},""" +
        """"account":{"id":"acc_family2222222222","name":"The Example Family"},"step_up_until":null}"""

/** A client of [hub], signed in as `per_a` with [tokenA] when [signedIn]. */
internal fun TestHub.client(
    store: SessionStore = InMemorySessionStore(),
    signedIn: Boolean = false,
    isOnline: () -> Boolean = { true },
): HubClient {
    if (signedIn) {
        store.save(StoredSession(origin, "per_a", "ses_a", tokenA, Instant.now().plusSeconds(3600)))
    }
    return HubClient(
        origin, "X-Family-Hub", testIdentity, store,
        personId = if (signedIn) "per_a" else null, http = http, isOnline = isOnline,
    )
}

/** The [HubError] [block] throws. */
internal fun hubError(block: suspend () -> Unit): HubError = runBlocking {
    try {
        block()
    } catch (e: HubError) {
        return@runBlocking e
    }
    fail("no HubError")
    error("unreachable")
}

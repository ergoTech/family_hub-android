package familyhub.vectors

import familyhub.hubkit.auth.AppAttest
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.InMemorySessionStore
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.cert.CertificateFactory
import java.util.Base64

/**
 * The app connect exchange with an Android Key Attestation, for the gatekeeper's own code (`gk:docs/NATIVE.md`, "Android
 * Key Attestation"; `gk:auth/androidattest.go`). The body is the one `HubClient` really sends, taken off the wire of a
 * test hub, with the chain of a real Pixel 9 Pro in it; the vector adds the hub's URL and this app's hash of it, the code
 * and the verifier.
 *
 * `vectors/attest/gatekeeper/kotlin_attest_test.go`, put into a clone of the gatekeeper, reads the body as the exchange
 * does, verifies its chain and compares the hash (the CI job `reference`).
 */
class AppAttestVectorTest {
    private val code = "k".repeat(43)
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
    private val publicUrl = "https://hub.example.org:8443"

    @Test
    fun writesTheExchangeForTheGatekeeper() {
        val certificates = VectorFiles.dir.resolve("attest/caiman-sdk36-tee-ec-rkp.pem").inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificates(it)
        }
        val chain = KeyAttestation(certificates.map { it.encoded })
        assertEquals(5, chain.chain.size)

        val body = TestHub().use { hub ->
            hub.enqueue(json(200, """{"token":"${"T".repeat(43)}","expires_at":"2026-12-09T10:10:00Z"}"""))
            val identity = ClientIdentity(version = "1.0.0", model = "Pixel 9", systemVersion = "16")
            val client = HubClient(hub.origin, "X-Family-Hub", identity, InMemorySessionStore(), http = hub.http)
            runBlocking { client.exchangeAppConnect(code, verifier, chain) }
            Json.parseToJsonElement(hub.last.body!!.utf8()).jsonObject
        }
        assertEquals(setOf("code", "verifier", "attestation_format", "certificate_chain"), body.keys)
        assertEquals(JsonArray(chain.wireChain.map(::JsonPrimitive)), body["certificate_chain"])

        val hash = AppAttest.clientDataHash(publicUrl, code, verifier)
        val vector = JsonObject(
            mapOf(
                "public_url" to JsonPrimitive(publicUrl),
                "client_data_hash" to JsonPrimitive(Base64.getUrlEncoder().withoutPadding().encodeToString(hash)),
                "body" to body,
            ),
        )
        VectorFiles.out.mkdirs()
        VectorFiles.out.resolve("app-connect-attestation.json").writeText(vector.toString())
    }
}

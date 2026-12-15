package familyhub.hubkit.android

import androidx.test.platform.app.InstrumentationRegistry
import familyhub.hubkit.push.PushKnownAnswerApi
import familyhub.hubkit.push.PushOpenError
import familyhub.hubkit.push.PushOpenException
import familyhub.hubkit.push.PushSeal
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

/**
 * `PushSeal` takes ChaCha20-Poly1305 from the platform: the JDK's provider in the unit tests (`:vectors`,
 * `PushVectorTest`), Conscrypt here, under another name on some versions. This opens and refuses the same vector
 * (`vectors/push/push-vector.json`, packed as an asset of this test) with the device's own provider.
 *
 * Run: `ANDROID_SERIAL=<emulator> ./gradlew :hubkit-android:connectedDebugAndroidTest`.
 */
class PushSealOnDeviceTest {
    private val vector = InstrumentationRegistry.getInstrumentation().context.assets.open("push-vector.json")
        .use { JSONObject(it.readBytes().decodeToString()) }
    private val cases = objects(vector.getJSONArray("cases"))
    private val refusals = objects(vector.getJSONArray("refuse"))

    private fun objects(array: JSONArray): List<JSONObject> = List(array.length(), array::getJSONObject)

    private fun JSONObject.bytes(name: String): ByteArray = Base64.getDecoder().decode(getString(name))

    @Test
    @OptIn(PushKnownAnswerApi::class)
    fun everyCaseOpensAndSealsToTheSameBytes() {
        assertEquals(3, cases.size)
        for (c in cases) {
            val (name, bundle, device, s) = listOf("name", "bundle", "device", "s").map(c::getString)
            val payload = c.bytes("plaintext").decodeToString().trimEnd(Char(0)).encodeToByteArray()
            assertArrayEquals(name, payload, PushSeal.open(s, c.bytes("key"), bundle, device))
            assertEquals(name, s, PushSeal.seal(payload, c.bytes("key"), bundle, device, c.bytes("nonce")))
        }
    }

    @Test
    fun everyRefusalFailsToOpen() {
        assertEquals(4, refusals.size)
        for (r in refusals) {
            val (_, bundle, device) = r.getString("aad").split('|')
            val refused = assertThrows(r.getString("name"), PushOpenException::class.java) {
                PushSeal.open(r.getString("s"), r.bytes("key"), bundle, device)
            }
            assertEquals(r.getString("name"), PushOpenError.CannotOpen, refused.error)
        }
    }
}

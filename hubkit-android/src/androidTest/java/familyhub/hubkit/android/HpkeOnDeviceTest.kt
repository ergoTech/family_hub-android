package familyhub.hubkit.android

import androidx.test.platform.app.InstrumentationRegistry
import familyhub.hubkit.confirm.AgreementKey
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec

/**
 * HPKE takes ECDH, HMAC and AES-GCM from the platform, and Tink seals on top of it: the JDK's providers in the unit
 * tests (`:vectors`, `ConfirmVectorTest`), Conscrypt here. This opens the bundle and the envelope Go sealed
 * (`vectors/confirm/confirm-vector.json`, packed as an asset of this test) and seals an envelope of its own. The keys
 * are the vector's, in software: the Keystore's key agreement key comes with the device keys (T8.3).
 *
 * Run: `ANDROID_SERIAL=<emulator> ./gradlew :hubkit-android:connectedDebugAndroidTest`.
 */
class HpkeOnDeviceTest {
    private val vector = InstrumentationRegistry.getInstrumentation().context.assets.open("confirm-vector.json")
        .use { JSONObject(it.readBytes().decodeToString()) }
    private val keys = vector.getJSONObject("keys")
    private val hub = vector.getString("hub")
    private val module = vector.getString("module")
    private val confirm = vector.getJSONObject("login").getJSONObject("item").getString("id")
    private val receiver = vector.getJSONObject("receiver_key").getJSONObject("receiver").getString("id")

    private fun public(name: String): ByteArray = ConfirmFormat.decodeKey(keys.getJSONObject(name).getString("public"))

    private fun private(name: String): PrivateKey {
        val curve = AlgorithmParameters.getInstance("EC").run {
            init(ECGenParameterSpec("secp256r1"))
            getParameterSpec(ECParameterSpec::class.java)
        }
        val scalar = BigInteger(1, ConfirmFormat.decode(keys.getJSONObject(name).getString("private"))!!)
        return KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(scalar, curve))
    }

    private fun agreement(name: String) = AgreementKey(public(name), private(name))

    private fun openBundle(): Map<String, String> {
        val bundle = vector.getJSONObject("bundle")
        val binding = BundleBinding(
            hub, module, bundle.getString("acc"), bundle.getString("person"), bundle.getString("form"),
        )
        val opened = DeviceBundle.parse(bundle.getString("value"))
            .open(agreement("device_agree"), public("device_bundle"), binding)
        return opened.values
    }

    private fun open(value: String) =
        ConfirmEnvelope.open(value, agreement("receiver_key"), hub, module, receiver, confirm)

    private fun expectedValues(): Map<String, String> {
        val values = vector.getJSONObject("bundle").getJSONObject("plain").getJSONObject("values")
        return values.keys().asSequence().associateWith(values::getString)
    }

    @Test
    fun theBundleAndTheEnvelopeGoSealedOpen() {
        assertEquals(expectedValues(), openBundle())
        assertEquals(expectedValues(), open(vector.getJSONObject("envelope").getString("value")).values)
    }

    @Test
    fun anEnvelopeSealedHereOpens() {
        val values = openBundle()
        val sealed = ConfirmEnvelope(confirm, "cmVx", "{}", values, emptyMap(), approvedAt = 1)
            .seal(public("receiver_key"), hub, module, receiver, public("device_sign")) { statement ->
                ConfirmFormat.signatureFromDer(
                    Signature.getInstance("SHA256withECDSA").run {
                        initSign(private("device_sign"))
                        update(statement)
                        sign()
                    },
                )
            }
        assertEquals(values, open(sealed).values)
    }
}

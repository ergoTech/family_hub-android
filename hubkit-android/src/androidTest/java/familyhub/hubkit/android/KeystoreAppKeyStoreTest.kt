package familyhub.hubkit.android

import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyInfo
import android.util.Log
import androidx.fragment.app.FragmentActivity
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * [KeystoreAppKeyStore] and [BiometricUserVerifier] on a device, through [AppAuthenticator]: a key made in the
 * Keystore, a registration and a signature through the system's BiometricPrompt, commit and discard, and a key lost
 * when the screen lock goes.
 *
 * The prompt is a real one, answered with the device's PIN: the test sets a PIN ([PIN]) through `cmd lock_settings`,
 * types it into the prompt with `input text`, and removes it at the end. It uses a store of its own ([DIRECTORY],
 * [ALIAS_PREFIX]), never the app's keys. Run on an emulator with no screen lock of its own:
 * `ANDROID_SERIAL=<emulator> ./gradlew :hubkit-android:connectedDebugAndroidTest`.
 */
class KeystoreAppKeyStoreTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val store = KeystoreAppKeyStore(context, DIRECTORY, ALIAS_PREFIX)
    private val relyingParty = RelyingParty.of("hub.example.org", HubOrigin.parse("https://hub.example.org")!!)
    private var activity: FragmentActivity? = null
    private var pinSet = false

    @Before
    fun setUp() {
        // The test sets and removes the device's PIN: an emulator only, never a phone.
        assumeTrue("an emulator", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        clean()
    }

    @After
    fun tearDown() {
        clean()
        activity?.finish()
        if (pinSet) removePin()
    }

    private fun clean() {
        store.allKeys().forEach(store::delete)
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.aliases().toList().filter { it.startsWith(ALIAS_PREFIX) }.forEach(keyStore::deleteEntry)
    }

    private fun setPin() {
        val out = shell("cmd lock_settings set-pin $PIN")
        check(out.contains("set to", ignoreCase = true) || out.isBlank()) { "set-pin: $out" }
        pinSet = true
    }

    private fun removePin() {
        shell("cmd lock_settings clear --old $PIN")
        pinSet = false
    }

    private fun shell(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().decodeToString() }
    }

    private fun host(): FragmentActivity = activity ?: run {
        val intent = Intent(context, PromptHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (instrumentation.startActivitySync(intent) as FragmentActivity).also { activity = it }
    }

    private fun authenticator(clock: () -> Instant = Instant::now) =
        AppAuthenticator(relyingParty, store, BiometricUserVerifier(OwnerPrompt { host() }), now = clock)

    /** Runs [block] while a helper types the PIN into the prompt whenever one is up, until [block] returns. */
    private fun <T> answeringThePrompt(block: suspend () -> T): T {
        host()
        val done = AtomicBoolean(false)
        val typist = thread(name = "pin-typist") {
            // Give the prompt time to come up, then type the PIN and confirm; typed into the host activity, the keys
            // do nothing, so a try before the prompt is up costs no attempt.
            var tries = 0
            while (!done.get() && tries < 10) {
                Thread.sleep(2_000)
                if (done.get()) break
                shell("input text $PIN")
                shell("input keyevent KEYCODE_ENTER")
                tries++
            }
        }
        try {
            return runBlocking { block() }
        } finally {
            done.set(true)
            typist.join()
        }
    }

    private fun creationOptions(user: String = "per_alice22222222222", exclude: ByteArray? = null) = WebAuthnOptions(
        (
            """{"rp":{"name":"Family Hub","id":"hub.example.org"},"user":{"name":"Alice","displayName":"Alice",""" +
                """"id":"${WebAuthnWire.base64Url(user.encodeToByteArray())}"},""" +
                """"challenge":"4k7-hZC46Gwx9KcpAiGMbqaalGnH2Djeo-2vhZag7rE",""" +
                """"pubKeyCredParams":[{"type":"public-key","alg":-7}],"attestation":"none"""" +
                (exclude?.let { ""","excludeCredentials":[{"type":"public-key","id":"${WebAuthnWire.base64Url(it)}"}]""" } ?: "") +
                "}"
            ).encodeToByteArray(),
    )

    private val requestOptions = WebAuthnOptions(
        """{"challenge":"KOpOJaKgPdq5xFZgAOp-AbNwAzqodTp2N-nVXto-0OE","rpId":"hub.example.org","userVerification":"required"}"""
            .encodeToByteArray(),
    )

    private fun assertFails(expected: PasskeyError, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("no error, expected $expected")
        } catch (e: PasskeyException) {
            assertEquals(expected, e.error)
        }
    }

    /** Registration, commit, a second key and its discard, and a signature through the prompt with a CryptoObject. */
    @Test
    fun createSignCommitDiscard() {
        setPin()
        var now = Instant.ofEpochSecond(1_800_000_000)
        val authenticator = authenticator { now }

        // Registration: a prompt without a crypto object, then a pending key in the Keystore.
        val first = answeringThePrompt { authenticator.register(creationOptions(), "Connect this phone") }
        assertTrue(first.key.isPending)
        assertArrayEquals(WebAuthnWire.credentialId(store.publicKey(first.key)), first.key.credentialId)
        assertEquals(listOf(first.key), store.allKeys())
        logKeyInfo(first.key)

        // The key needs the owner: without the prompt it does not sign.
        val unauthorized = store.signature(first.key)
        try {
            unauthorized.update(byteArrayOf(1, 2, 3))
            unauthorized.sign()
            fail("signed without the prompt")
        } catch (_: Exception) {
            // Expected: the Keystore refuses an operation the owner did not authorize.
        }

        // Commit: no longer pending, the record says so.
        authenticator.commit(first.key)
        assertFalse(store.allKeys().single().isPending)

        // A second key for the same person stays pending next to the first; discard deletes it and its Keystore entry.
        now = now.plusSeconds(60)
        val second = answeringThePrompt { authenticator.register(creationOptions(), "Connect this phone") }
        assertEquals(2, store.allKeys().size)
        assertNotEquals(WebAuthnWire.base64Url(first.key.credentialId), WebAuthnWire.base64Url(second.key.credentialId))
        authenticator.discard(second.key)
        assertEquals(listOf(WebAuthnWire.base64Url(first.key.credentialId)), store.allKeys().map { WebAuthnWire.base64Url(it.credentialId) })
        assertEquals("one Keystore entry left", 1, testAliases().size)

        // A sign-in: the prompt authorizes the signature, which verifies with the key's public key, canonical DER.
        val assertion = answeringThePrompt { authenticator.assert(requestOptions, reason = "Sign in to the hub") }
        assertArrayEquals(first.key.credentialId, assertion.key.credentialId)
        val response = Json.parseToJsonElement(assertion.credential.decodeToString()).jsonObject.getValue("response").jsonObject
        fun bytes(name: String) = WebAuthnWire.decodeBase64Url(response.getValue(name).jsonPrimitive.content)!!
        val signed = bytes("authenticatorData") + MessageDigest.getInstance("SHA-256").digest(bytes("clientDataJSON"))
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(store.publicKey(first.key))
            update(signed)
            verify(bytes("signature"))
        }
        assertTrue("the signature verifies", valid)
        assertTrue("canonical DER", isCanonicalDer(bytes("signature")))

        // A commit of a newer key deletes the older one with its Keystore entry.
        now = now.plusSeconds(60)
        val third = answeringThePrompt { authenticator.register(creationOptions(), "Connect this phone") }
        authenticator.commit(third.key)
        assertEquals(listOf(WebAuthnWire.base64Url(third.key.credentialId)), store.allKeys().map { WebAuthnWire.base64Url(it.credentialId) })
        assertEquals(1, testAliases().size)
    }

    /** Without a screen lock neither the prompt nor the Keystore makes a key, and nothing is kept. */
    @Test
    fun noScreenLockMeansNoKey() {
        assertFails(PasskeyError.NO_SCREEN_LOCK) {
            authenticator().register(creationOptions(), "Connect this phone")
        }
        // The store on its own refuses too, before the Keystore is asked.
        assertFails(PasskeyError.NO_SCREEN_LOCK) {
            store.create { id ->
                familyhub.hubkit.auth.AppKey(
                    id, relyingParty.id, relyingParty.origin, byteArrayOf(1), "A", "A", Instant.now(), isPending = true,
                )
            }
        }
        assertTrue(store.allKeys().isEmpty())
        assertTrue(testAliases().isEmpty())
    }

    /** A record that does not read (damaged, another version) never gets its Keystore entry swept by a create. */
    @Test
    fun aRecordThatDoesNotReadKeepsItsKey() {
        setPin()
        fun record(handle: Byte) = { id: ByteArray ->
            familyhub.hubkit.auth.AppKey(
                id, relyingParty.id, relyingParty.origin, byteArrayOf(handle), "A", "A", Instant.now(), isPending = false,
            )
        }
        val first = store.create(record(1)).key
        val file = java.io.File(context.noBackupFilesDir, "$DIRECTORY/${WebAuthnWire.base64Url(first.credentialId)}.json")
        val saved = file.readBytes()
        file.writeText("{")
        assertTrue(store.allKeys().isEmpty())

        store.create(record(2))
        assertEquals("both Keystore entries are kept", 2, testAliases().size)

        // Once the record reads again the key is whole.
        file.writeBytes(saved)
        assertEquals(2, store.allKeys().size)
        assertFalse(store.isLost(first))
    }

    /**
     * Removing the screen lock loses the key: its record stays (the hub is still listed), [KeystoreAppKeyStore.isLost]
     * says so, a sign-in says [PasskeyError.KEY_LOST] without a prompt, and a new registration replaces it.
     */
    @Test
    fun removingTheScreenLockLosesTheKey() {
        setPin()
        val authenticator = authenticator()
        val made = answeringThePrompt { authenticator.register(creationOptions(), "Connect this phone") }
        authenticator.commit(made.key)
        assertFalse(store.isLost(made.key))

        removePin()
        val key = store.allKeys().single()
        assertTrue("lost once the screen lock is gone", store.isLost(key))
        Log.i(TAG, "after the screen lock was removed the alias ${if (testAliases().isEmpty()) "is gone" else "is kept"}")
        assertFails(PasskeyError.KEY_LOST) { authenticator.assert(requestOptions, reason = "Sign in") }
        assertEquals("the hub is still listed", 1, AppAuthenticator.allKeys(store).size)

        // A new screen lock does not bring the key back; a device link (which lists the lost key) replaces it.
        setPin()
        assertTrue(store.isLost(key))
        val again = answeringThePrompt {
            authenticator.register(creationOptions(exclude = key.credentialId), "Connect this phone")
        }
        authenticator.commit(again.key)
        assertEquals(listOf(WebAuthnWire.base64Url(again.key.credentialId)), store.allKeys().map { WebAuthnWire.base64Url(it.credentialId) })
        assertFalse(store.isLost(again.key))
    }



    private fun testAliases(): List<String> = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        .aliases().toList().filter { it.startsWith(ALIAS_PREFIX) }

    /** Logs where the key lives (StrongBox, TEE or software): the emulator has no secure hardware to assert on. */
    private fun logKeyInfo(key: familyhub.hubkit.auth.AppKey) {
        val alias = testAliases().single()
        val privateKey = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null) as PrivateKey
        val info = KeyFactory.getInstance(privateKey.algorithm, "AndroidKeyStore").getKeySpec(privateKey, KeyInfo::class.java)
        val level = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "securityLevel=${info.securityLevel}" else "insideSecureHardware=${info.isInsideSecureHardware}"
        Log.i(TAG, "key ${WebAuthnWire.base64Url(key.credentialId)}: $level, userAuthenticationRequired=${info.isUserAuthenticationRequired}, timeout=${info.userAuthenticationValidityDurationSeconds}")
        assertTrue(info.isUserAuthenticationRequired)
    }

    private companion object {
        const val TAG = "KeystoreAppKeyStoreTest"
        const val PIN = "1357"
        const val DIRECTORY = "app-keys-test"
        const val ALIAS_PREFIX = "fh.appkey.test."

        fun isCanonicalDer(der: ByteArray): Boolean {
            val bytes = der.map { it.toInt() and 0xFF }
            if (bytes.size < 8 || bytes[0] != 0x30 || bytes[1] >= 0x80 || bytes[1] != bytes.size - 2) return false
            var index = 2
            repeat(2) {
                if (index + 2 > bytes.size || bytes[index] != 0x02) return false
                val length = bytes[index + 1]
                val start = index + 2
                if (length !in 1..33 || start + length > bytes.size) return false
                if (bytes[start] and 0x80 != 0) return false
                if (length > 1 && bytes[start] == 0 && bytes[start + 1] and 0x80 == 0) return false
                index = start + length
            }
            return index == bytes.size
        }
    }
}

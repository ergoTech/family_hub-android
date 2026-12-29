package familyhub.hubkit.android

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.biometric.BiometricManager
import androidx.fragment.app.FragmentActivity
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.sealedBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.time.Instant

/**
 * [KeystoreDeviceKeys] on a device with an enrolled fingerprint: what one prompt unlocks, and what it does not.
 *
 * The prompts are real ones, and nothing inside the device can touch its sensor: `tools/device-keys-test.sh` does it from
 * outside, on an emulator. Between the log lines `hold` and `release` it leaves the sensor alone. Without an enrolled
 * fingerprint the tests are skipped. The records and the Keystore keys are the tests' own.
 */
class KeystoreDeviceKeysTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val origin = HubOrigin.parse("https://hub.example.org")!!
    private val device = "dAlice-Android-0001"
    private val binding = BundleBinding(origin.string, "vault", "acc_a", "per_a", "add")
    private var activity: FragmentActivity? = null
    private var prompts = 0

    private val prompt = OwnerPrompt { prompts++; host() }
    private lateinit var keyring: DeviceKeyring

    @Before
    fun setUp() {
        assumeTrue("Android 12", AndroidSupport.supportsDeviceKeys())
        val strong = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        assumeTrue("an enrolled fingerprint", strong == BiometricManager.BIOMETRIC_SUCCESS)
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        val intent = Intent(context, PromptHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = instrumentation.startActivitySync(intent) as FragmentActivity
        keyring = DeviceKeySupport.keyring(context, prompt, softwareKeys = true, directory = DIRECTORY)!!
    }

    @After
    fun tearDown() {
        if (::keyring.isInitialized) keyring.forget(device)
        host()?.finish()
        File(context.noBackupFilesDir, DIRECTORY).deleteRecursively()
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    /** The activity in front: made again after a rotation. */
    private fun host(): FragmentActivity? = activity?.let { first ->
        if (first.isDestroyed) recreated ?: first else first
    }

    @Volatile
    private var recreated: FragmentActivity? = null

    /** The answer of [ask], and how many prompts it took. */
    private fun <T> onePrompt(ask: suspend () -> T): T = runBlocking {
        val before = prompts
        // Each prompt asks for the host twice: before it shows and as it shows.
        withTimeout(PROMPT_TIMEOUT_MS) { ask() }.also { assertEquals("one prompt", before + 2, prompts) }
    }

    private fun enable(): DeviceKeyRecord = onePrompt { keyring.enable(device, origin, "Turn on confirmations") }

    /** The acceptance criterion of T8.3: one BiometricPrompt unlocks `sign` and `agree`. */
    @Test
    fun onePromptUnlocksSignAndAgree() {
        val record = enable()
        val statement = ConfirmCrypto.keysStatement(origin.string, device, record.signPublic, record.agreePublic)
        ConfirmFormat.verify(record.signPublic, statement, record.proof!!)

        val value = keyring.provider.sealedBundle(record, binding, "hunter2")
        waitOutTheWindow()
        val unlocked = onePrompt { keyring.provider.unlock(record, "Approve") }
        assertEquals("agree opens", "hunter2", unlocked.open(DeviceBundle.parse(value), binding).values["password"])
        val message = "a decision".encodeToByteArray()
        ConfirmFormat.verify(record.signPublic, message, unlocked.sign(message))
        assertRefused(DeviceKeyError.FAILED) { unlocked.sign(message) }

        // The window of `agree` closes by itself.
        waitOutTheWindow()
        assertRefused(DeviceKeyError.FAILED) { unlocked.open(DeviceBundle.parse(value), binding) }
        assertFalse("a closed window is not a lost key", keyring.provider.isLost(record))
    }

    /**
     * An approval with values for a receiver (T8.4): the key signs once a prompt, so a second prompt right after the first
     * gives the second signature, and what the first one unlocked signs no more.
     */
    @Test
    fun anApprovalForAReceiverTakesTwoPrompts() {
        val record = enable()
        val (envelope, decision) = "an envelope".encodeToByteArray() to "a decision".encodeToByteArray()
        val first = onePrompt { keyring.provider.unlock(record, "Approve") }
        ConfirmFormat.verify(record.signPublic, envelope, first.sign(envelope))
        assertRefused(DeviceKeyError.FAILED) { first.sign(decision) }
        val second = onePrompt { keyring.provider.unlock(record, "Once more, to send it") }
        ConfirmFormat.verify(record.signPublic, decision, second.sign(decision))
        assertRefused(DeviceKeyError.FAILED) { first.sign(decision) }
    }

    /** The sealed prefill's prompt (T8.5) opens a bundle, and the Keystore still refuses a signature. */
    @Test
    fun theOpenersPromptDoesNotUnlockSign() {
        val record = enable()
        val value = keyring.provider.sealedBundle(record, binding, "hunter2")
        waitOutTheWindow()
        val opener = onePrompt { keyring.provider.unlockOpener(record, "Fill in") }
        assertEquals("hunter2", opener.open(DeviceBundle.parse(value), binding).values["password"])

        // Inside the window, straight from the Keystore: what a caller with the alias could try.
        try {
            Signature.getInstance("SHA256withECDSA").run {
                initSign(privateKey(record, KeystoreDeviceKeys.SIGN))
                update(byteArrayOf(1))
                sign()
            }
            fail("the opener's prompt authorized a signature")
        } catch (_: java.security.GeneralSecurityException) {
            // Expected: the key needs a prompt for this very signature.
        }
        opener.close()
        assertRefused(DeviceKeyError.INVALIDATED) { opener.open(DeviceBundle.parse(value), binding) }
    }

    /** Without a prompt nothing but the bundle key works. */
    @Test
    fun theKeysAreMadeAsThePlanSays() {
        val record = enable()
        waitOutTheWindow()
        for ((suffix, seconds) in mapOf(KeystoreDeviceKeys.SIGN to 0, KeystoreDeviceKeys.AGREE to KeystoreDeviceKeys.AGREE_SECONDS)) {
            val info = info(record, suffix)
            assertTrue(suffix, info.isUserAuthenticationRequired)
            assertEquals(suffix, KeyProperties.AUTH_BIOMETRIC_STRONG, info.userAuthenticationType)
            assertEquals(suffix, seconds, info.userAuthenticationValidityDurationSeconds)
            assertTrue(suffix, info.isInvalidatedByBiometricEnrollment)
            Log.i(TAG, "$suffix: securityLevel=${info.securityLevel}")
        }
        assertFalse(info(record, KeystoreDeviceKeys.BUNDLE).isUserAuthenticationRequired)
        val message = "a bundle".encodeToByteArray()
        ConfirmFormat.verify(record.bundlePublic, message, keyring.provider.signBundle(record, message))

        // New keys replace these, and the old private keys go.
        val next = enable()
        assertNull(privateKey(record, KeystoreDeviceKeys.SIGN))
        assertNotNull(privateKey(next, KeystoreDeviceKeys.SIGN))
        assertTrue(keyring.provider.isLost(record))
    }

    /** The release takes no keys the Keystore keeps in software, and leaves none behind. */
    @Test
    fun softwareKeysAreRefusedUnlessAllowed() {
        val software = info(enable(), KeystoreDeviceKeys.SIGN).securityLevel == KeyProperties.SECURITY_LEVEL_SOFTWARE
        assumeTrue("a Keystore in software, as an emulator's", software)
        val before = aliases()
        assertRefused(DeviceKeyError.UNSUPPORTED) {
            KeystoreDeviceKeys(context, prompt, softwareKeys = false).make(device, origin, Instant.now())
        }
        assertEquals(before, aliases())
    }

    /** AndroidX's prompt outlives the activity it was shown over, and its answer still arrives. */
    @Test
    fun thePromptSurvivesARotation() {
        val first = activity!!
        val monitor = instrumentation.addMonitor(PromptHostActivity::class.java.name, null, false)
        val record = runBlocking {
            Log.i(TAG, "hold")
            val asked = CoroutineScope(Dispatchers.IO).async { keyring.enable(device, origin, "Turn on confirmations") }
            while (prompts < 2) delay(50)
            delay(1_000)
            instrumentation.runOnMainSync { first.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            recreated = monitor.waitForActivityWithTimeout(10_000) as FragmentActivity
            while (!first.isDestroyed) delay(50)
            assertFalse("the prompt still waits", asked.isCompleted)
            Log.i(TAG, "release")
            withTimeout(PROMPT_TIMEOUT_MS) { asked.await() }
        }
        assertNotNull(record.proof)
        assertEquals("the same prompt", 2, prompts)
    }

    private fun waitOutTheWindow() = Thread.sleep((KeystoreDeviceKeys.AGREE_SECONDS + 1) * 1_000L)

    private fun aliases(): Set<String> = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList().toSet()

    private fun privateKey(record: DeviceKeyRecord, suffix: String): PrivateKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(record.alias + suffix, null) as PrivateKey?

    private fun info(record: DeviceKeyRecord, suffix: String): KeyInfo {
        val key = privateKey(record, suffix)!!
        return KeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java)
    }

    private fun assertRefused(expected: DeviceKeyError, block: () -> Unit) {
        try {
            block()
            fail("no error, expected $expected")
        } catch (e: DeviceKeyException) {
            assertEquals(expected, e.error)
        }
    }

    private companion object {
        const val TAG = "KeystoreDeviceKeysTest"
        const val DIRECTORY = "device-keys-test"
        const val PROMPT_TIMEOUT_MS = 30_000L
    }
}

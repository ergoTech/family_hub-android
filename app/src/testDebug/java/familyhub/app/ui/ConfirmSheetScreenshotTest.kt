package familyhub.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ConfirmPhone
import familyhub.app.model.ConfirmSheetModel
import familyhub.app.model.FamilyApp
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeConfirmKind
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.time.Duration
import java.util.Base64

/**
 * The confirmation's sheet: the request, one only a device with keys approves, large type, right to left, how it ends, and
 * what a phone with keys adds: the checked receiver, the trust step, a pairing, a mint and the shown values.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ConfirmSheetScreenshotTest {
    private val app = FamilyApp.make(stepUpFresh = true, conditions = FakeHub.Conditions(confirm = true))

    @After
    fun tearDown() = app.close()

    @Test
    fun requestLight() = capture("confirm_sheet_light", sheet())

    @Test
    fun requestDark() = capture("confirm_sheet_dark", sheet(), darkTheme = true)

    @Test
    fun deviceOnly() = capture("confirm_sheet_no_keys", sheet(deviceOnly = true))

    /** The longest code there is stays on one line, on a narrow screen that is tall enough to show it. */
    @Test
    @Config(qualifiers = "+w320dp-h1100dp", fontScale = 2f)
    fun largeType() = capture("confirm_sheet_large_type", sheet(code = "W8M4Q2ZK", secondsLeft = 9))

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("confirm_sheet_arabic", sheet(deviceOnly = true))

    @Test
    fun approved() = capture("confirm_sheet_approved", sheet().also { runBlocking { it.approve() } })

    @Test
    fun decidedElsewhere() {
        val sheet = sheet()
        app.fake.settleConfirm("cf_1", "denied")
        runBlocking { sheet.approve() }
        capture("confirm_sheet_decided", sheet)
    }

    @Test
    fun notSent() {
        val sheet = sheet()
        app.fake.update { it.copy(unreachable = true) }
        runBlocking { sheet.approve() }
        capture("confirm_sheet_not_sent", sheet)
    }

    // With this phone's keys

    @Test
    fun checkedReceiver() = keyed("confirm_sheet_receiver") { ask(FakeConfirmKind.LOGIN) }

    @Test
    fun trustStep() = keyed("confirm_sheet_trust") { ask(FakeConfirmKind.LOGIN).also { it.approve() } }

    @Test
    fun trustStepNextToOneOfTheSameName() = keyed("confirm_sheet_trust_same_name", darkTheme = true) {
        pin("rcv_mac_0", "Mac (Paseo)")
        ask(FakeConfirmKind.LOGIN).also { it.approve() }
    }

    @Test
    @Config(qualifiers = "+w320dp-h1500dp", fontScale = 2f)
    fun trustStepLargeType() = keyed("confirm_sheet_trust_large_type") {
        pin("rcv_mac_0", "Mac (Paseo)")
        ask(FakeConfirmKind.LOGIN).also { it.approve() }
    }

    @Test
    fun mint() = keyed("confirm_sheet_mint") { ask(FakeConfirmKind.SIGNUP) }

    @Test
    fun pairingWithTheKeptCode() = keyed("confirm_sheet_pair") {
        phone.codes.keep(FakeHub.PAIRING_CODE, origin, "school", clock)
        pair()
    }

    @Test
    fun pairingWithAnotherCode() = keyed("confirm_sheet_pair_mismatch") {
        phone.codes.keep(FakeHub.STRANGER_CODE, origin, "school", clock)
        pair()
    }

    @Test
    fun pairingAsksForTheCode() = keyed("confirm_sheet_pair_code") { pair().also { it.enteredCode = "G3SP" } }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun pairingArabic() = keyed("confirm_sheet_pair_arabic") { pair() }

    @Test
    fun forged() = keyed("confirm_sheet_forged") { ask(FakeConfirmKind.FORGED) }

    @Test
    fun shownValues() {
        val app = ConfirmPhone()
        val sheet = runBlocking { app.ask(FakeConfirmKind.SHOW) }
        val approving = CoroutineScope(Dispatchers.Unconfined).launch { sheet.approve() }
        capture("confirm_sheet_shown", sheet)
        approving.cancel()
        app.close()
    }

    private suspend fun ConfirmPhone.pair(): ConfirmSheetModel {
        checkNotNull(fake.askPairing())
        return tap()
    }

    private fun keyed(name: String, darkTheme: Boolean = false, sheet: suspend ConfirmPhone.() -> ConfirmSheetModel) {
        val app = ConfirmPhone()
        app.fake.rotateReceiverIdentity(RECEIVER)
        capture(name, runBlocking { app.sheet() }, darkTheme)
        app.close()
    }

    private fun sheet(deviceOnly: Boolean = false, code: String = "4821", secondsLeft: Long = 102): ConfirmSheetModel {
        app.fake.addConfirm(
            "cf_1", "Log in to example.com?", moduleId = "vault", moduleName = "Vault",
            lines = listOf("Site: https://login.example.com", "Asked by Zoë's agent"), code = code,
            requires = if (deviceOnly) "device" else "any",
            receiver = if (deviceOnly) "Mac (Paseo)" to "YWKM KTLR HZN7 PWC2" else null,
            expiresIn = Duration.ofMinutes(10),
        )
        val request = runBlocking { app.fake.pendingConfirms().single() }
        val now = request.expires!!.minusSeconds(secondsLeft)
        return ConfirmSheetModel(request, app.hub, { now }) {}
    }

    private fun capture(name: String, sheet: ConfirmSheetModel, darkTheme: Boolean = false) {
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxWidth()) { ConfirmSheetContent(sheet, launch = {}, close = {}) }
            }
        }
    }

    private companion object {
        /**
         * The receiver's identity, so that its fingerprint is the same in every run: the throwaway `receiver_identity` of
         * vectors/confirm/confirm-vector.json.
         */
        val RECEIVER: KeyPair = run {
            fun scalar(text: String) = BigInteger(1, Base64.getUrlDecoder().decode(text))
            val curve = AlgorithmParameters.getInstance("EC").run {
                init(ECGenParameterSpec("secp256r1"))
                getParameterSpec(ECParameterSpec::class.java)
            }
            val point = Base64.getUrlDecoder().decode("BC_fj_Vw26lRt2GoZc42Gx-uy9jDsvO5vmw_naRLPcz8xFHuIWz1u31aXSkd140KBAmgJ5vkG8TQKW8QoVDuFq0")
            val public = ECPoint(BigInteger(1, point.copyOfRange(1, 33)), BigInteger(1, point.copyOfRange(33, 65)))
            val factory = KeyFactory.getInstance("EC")
            KeyPair(
                factory.generatePublic(ECPublicKeySpec(public, curve)),
                factory.generatePrivate(ECPrivateKeySpec(scalar("_aY4LlBHhDo2gwmdOa-W7miQFtJ4Oe6Kh_Jw6IeowWA"), curve)),
            )
        }
    }
}

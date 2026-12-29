package familyhub.app.ui.family

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.PhoneDevice
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.InMemoryReceiverPinStore
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.push.InMemoryPushEntryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** «Notifications and calls» → «Confirmations» through the whole app on a `FakeHub`, with software keys. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class ConfirmKeysSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val software = SoftwareDeviceKeys()
    private val fake = FakeHub(conditions = FakeHub.Conditions(confirm = true), stepUpFresh = true)
    private var unavailable: DeviceKeyError? = null
    private val receivers = InMemoryReceiverPinStore()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun open(supported: Boolean = true) {
        val phone = PhoneDevice(
            entries = InMemoryPushEntryStore(),
            keyring = if (supported) DeviceKeyring(InMemoryDeviceKeyStore(), software) else null,
            publicApi = fake,
            bundle = "org.example.app",
            language = { "en" },
            receivers = receivers,
            availability = { unavailable },
            work = Dispatchers.Unconfined,
        )
        val env = FakeAppEnvironment(
            listOf(fake), language = { "en" }, phone = phone,
            words = { id, args -> context.getString(id, *args.toTypedArray()) },
        )
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        tap(R.string.tab_account)
        compose.onNodeWithText(text(R.string.push_title)).performScrollTo()
        tap(R.string.push_title)
    }

    private fun tap(@StringRes id: Int) {
        compose.onNodeWithText(text(id)).performClick()
        compose.waitForIdle()
    }

    private fun fingerprint(): String =
        runBlocking { fake.notifySettings() }.devices.first { it.platform == "android" }.keys!!.sign

    @Test
    fun confirmationsAreTurnedOnAndTheFingerprintShows() {
        open()
        tap(R.string.confirm_settings_on)
        assertEquals("the prompt's title", listOf(text(R.string.confirm_faceid_enable)), software.unlocks)
        val first = fingerprint()
        compose.onNodeWithText(first).assertExists()

        // New keys only after the question.
        tap(R.string.confirm_settings_reset)
        compose.onNodeWithText(text(R.string.confirm_settings_reset_text)).assertExists()
        tap(R.string.common_cancel)
        assertEquals(first, fingerprint())
    }

    @Test
    fun aPhoneThatCannotSaysSoInPlaceOfTheButton() {
        open(supported = false)
        compose.onNodeWithText(text(R.string.android_confirm_unsupported)).assertExists()
        compose.onNodeWithText(text(R.string.confirm_settings_on)).assertDoesNotExist()
    }

    @Test
    fun aPhoneWithoutAFingerprintGetsTheWordsForIt() {
        unavailable = DeviceKeyError.NOT_ENROLLED
        open()
        tap(R.string.confirm_settings_on)
        compose.onNodeWithText(text(R.string.android_confirm_no_biometrics)).assertExists()
    }

    /** Those of this hub alone, and forgotten only after the question. */
    @Test
    fun aTrustedReceiverIsListedAndForgotten() {
        val origin = HubOrigin.parse(fake.origin)!!
        fun pin(at: HubOrigin, name: String) =
            ReceiverPin(at, "school", "rcv_$name", FakeHub.STRANGER_IDENTITY, name, Instant.parse("2027-01-15T08:00:00Z")).also(receivers::save)
        val mac = pin(origin, "macbook")
        pin(HubOrigin.parse("https://other.example.org")!!, "elsewhere")
        open()
        tap(R.string.confirm_settings_on)
        compose.onNodeWithText("macbook").assertExists()
        compose.onNodeWithText(mac.fingerprint).assertExists()
        compose.onNodeWithText("elsewhere").assertDoesNotExist()

        tap(R.string.confirm_receivers_forget)
        tap(R.string.common_cancel)
        assertEquals(listOf(mac), receivers.pins(origin))
        tap(R.string.confirm_receivers_forget)
        compose.onAllNodesWithText(text(R.string.confirm_receivers_forget)).onLast().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("macbook").assertDoesNotExist()
        assertEquals(emptyList<ReceiverPin>(), receivers.pins(origin))
    }

    @Test
    fun aHubThatRefusesIsSaidOnThePage() {
        fake.setConditions(FakeHub.Conditions(confirm = true, android = false))
        open()
        tap(R.string.confirm_settings_on)
        compose.onNodeWithText(text(R.string.confirm_settings_notregistered)).assertExists()
        fake.setConditions(FakeHub.Conditions(confirm = true))
        tap(R.string.confirm_retry)
        compose.onNodeWithText(fingerprint()).assertExists()
    }
}

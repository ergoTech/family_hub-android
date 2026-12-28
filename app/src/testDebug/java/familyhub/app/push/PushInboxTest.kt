package familyhub.app.push

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import familyhub.app.R
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKeyStore
import familyhub.hubkit.push.PushKeyStoreException
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushSeal
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Instant

/** From FCM's data to what the person sees ([PushInbox], [PushNotifications]), on pushes sealed as the hub seals them. */
@RunWith(RobolectricTestRunner::class)
class PushInboxTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val origin = HubOrigin.parse("https://hub.example.org")!!
    private val entry = PushDeviceEntry.make(origin, "per_alice")
    private val entries = InMemoryPushEntryStore().apply { save(entry) }
    private val now = Instant.parse("2026-12-27T12:00:00Z")

    private val shown get() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    private fun inbox(store: PushKeyStore = entries) = PushInbox(PushOpener(store, BUNDLE), PushNotifications(context)) { now }

    private fun receive(payload: PushPayload, by: PushDeviceEntry = entry) = inbox().receive(sealed(payload, by))

    private fun sealed(payload: PushPayload, by: PushDeviceEntry = entry) =
        mapOf("r" to entry.deviceId, "s" to PushSeal.seal(payload, by.sealKey, BUNDLE, entry.deviceId))

    private fun payload(kind: PushKind, id: String = "ntf_1") = PushPayload(hub = origin.string, kind = kind, id = id)

    /** A payload with a call's fields, which rings until [exp]. */
    private fun PushPayload.ringing(exp: Instant) = copy(
        t0 = exp.minusSeconds(45).toEpochMilli(), exp = exp.toEpochMilli(), cap = "c".repeat(43),
        api = "${origin.string}/api/notify/public/v1",
    )

    private fun words(n: Notification) = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT)
        .map { n.extras.getCharSequence(it)?.toString() }

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun aModulesAlertShowsItsWordsUnderTheHubsNameOfTheModule() {
        receive(
            payload(PushKind.ALERT)
                .copy(module = "school", moduleName = "School diary", title = "A new mark", subtitle = "Maths", body = "12"),
        )
        assertEquals(listOf("A new mark", "Maths\n12", "School diary"), words(shown.single()))
        assertEquals(PushNotifications.CHANNEL, shown.single().channelId)
    }

    @Test
    fun anAlertOfTheHubItselfIsFromFamilyHub() {
        receive(payload(PushKind.ALERT).copy(title = "The tunnel is down", body = "Your router hasn't answered since 12:12."))
        assertEquals(text(R.string.app_name), words(shown.single())[2])
    }

    @Test
    fun anAlertWithoutATitleIsTitledByItsSender() {
        receive(payload(PushKind.ALERT).copy(module = "school", moduleName = "School diary", body = "12"))
        assertEquals(listOf("School diary", "12", null), words(shown.single()))
    }

    @Test
    fun theTestsOfTheSettingsPageHaveTheAppsOwnWords() {
        receive(payload(PushKind.TEST))
        assertEquals(listOf(text(R.string.push_test_alert), text(R.string.push_test_alert_body), null), words(shown.single()))
        receive(payload(PushKind.TEST, "ntf_2").ringing(now.plusSeconds(30)))
        assertEquals(
            setOf(text(R.string.push_test_alert), text(R.string.push_test_call)),
            shown.map { words(it)[0] }.toSet(),
        )
    }

    @Test
    fun aConfirmationShowsItsCodeAndTheModulesId() {
        receive(
            payload(PushKind.CONFIRM).copy(module = "vault", moduleName = "Vault", title = "Log in?", code = "4821")
                .ringing(now.plusSeconds(60)),
        )
        assertEquals(listOf("Log in?", text(R.string.push_confirm_body, "4821"), "Vault · vault"), words(shown.single()))
    }

    @Test
    fun aCallIsShownUntilItStopsRinging() {
        val call = payload(PushKind.CALL).copy(module = "school", moduleName = "School diary", title = "Class starts")
        receive(call.ringing(now))
        assertEquals("past its exp", 0, shown.size)
        receive(call.ringing(now.plusMillis(1)))
        assertEquals("Class starts", words(shown.single())[0])
    }

    @Test
    fun aPushThatComesTwiceIsShownOnce() {
        val alert = payload(PushKind.ALERT).copy(module = "school", title = "A new mark")
        receive(alert)
        receive(alert)
        assertEquals(1, shown.size)
        receive(alert.copy(id = "ntf_2"))
        assertEquals(2, shown.size)
    }

    /** Anybody who saw the token can send that (`fh:docs/PUSH.md`, "Threats"). */
    @Test
    fun whatNoHubOfThisPhoneSealedDrawsNothing() {
        val alert = payload(PushKind.ALERT).copy(title = "Pay here")
        receive(alert, by = PushDeviceEntry.make(origin, "per_eve"))
        inbox().receive(sealed(alert) + ("r" to "x".repeat(24)))
        inbox().receive(mapOf("title" to "Pay here"))
        assertEquals(0, shown.size)
    }

    @Test
    fun whatThisVersionCannotReadIsStillSaid() {
        receive(payload(PushKind.ALERT).copy(title = "A new mark", url = "http://hub.example.org"))
        assertEquals(unreadable, words(shown.single()))
    }

    @Test
    fun aPushThatComesWhileTheKeysCannotBeReadIsStillSaid() {
        inbox { throw PushKeyStoreException("locked") }.receive(sealed(payload(PushKind.ALERT)))
        assertEquals(unreadable, words(shown.single()))
    }

    /** The app's own words, and nothing of the push. */
    private val unreadable get() = listOf(text(R.string.app_name), text(R.string.android_push_unreadable), null)

    @Test
    fun aTapOpensTheApp() {
        receive(payload(PushKind.TEST))
        val intent = shadowOf(shown.single().contentIntent)
        assertEquals("familyhub.app.MainActivity", intent.savedIntent.component!!.className)
        assertEquals(true, intent.isImmutable)
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
    }
}

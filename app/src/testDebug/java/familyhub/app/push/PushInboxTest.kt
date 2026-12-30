package familyhub.app.push

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import familyhub.app.R
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.InMemoryPushSeenStore
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKeyStore
import familyhub.hubkit.push.PushKeyStoreException
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushSeal
import familyhub.hubkit.push.PushSeen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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

    private val manager = context.getSystemService(NotificationManager::class.java)
    private var clock = now
    private val seen = InMemoryPushSeenStore()

    /** Every notification but the groups' summaries. */
    private val shown get() = shadowOf(manager).allNotifications.filterNot(::isSummary)

    /** The notification of the push [id]; the manager keeps no order of its own. */
    private fun of(id: String) = shadowOf(manager).getNotification(PushSeen.key(origin, id), 1)

    private val summaries get() = shadowOf(manager).allNotifications.filter(::isSummary)

    private fun isSummary(n: Notification) = n.flags and Notification.FLAG_GROUP_SUMMARY != 0

    /** The calls handed over to ring, by their ids. */
    private val rung = mutableListOf<String>()

    /** The phone takes no call: each is shown as a notification. */
    private var refusesCalls = true

    private val calls = PushCalls { push, instead ->
        rung += push.payload.id
        if (refusesCalls) instead()
    }

    private fun inbox(store: PushKeyStore = entries) =
        PushInbox(PushOpener(store, BUNDLE), PushNotifications(context, seen) { clock }, calls) { clock }

    private fun receive(payload: PushPayload, by: PushDeviceEntry = entry) = inbox().receive(sealed(payload, by))

    private fun sealed(payload: PushPayload, by: PushDeviceEntry = entry) =
        mapOf("r" to entry.deviceId, "s" to PushSeal.seal(payload, by.sealKey, BUNDLE, entry.deviceId))

    private fun sealedFor(payload: PushPayload, device: PushDeviceEntry) =
        mapOf("r" to device.deviceId, "s" to PushSeal.seal(payload, device.sealKey, BUNDLE, device.deviceId))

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
    fun aCallRingsAndShowsNoNotificationOfItsOwn() {
        refusesCalls = false
        val call = payload(PushKind.CALL).copy(module = "school", moduleName = "School diary", title = "Class starts")
        receive(call.ringing(now.plusSeconds(30)))
        receive(payload(PushKind.TEST, "ntf_2").ringing(now.plusSeconds(30)))
        assertEquals("the test call rings too", listOf("ntf_1", "ntf_2"), rung)
        assertEquals(0, shown.size)
        receive(payload(PushKind.TEST, "ntf_3"))
        receive(payload(PushKind.CONFIRM, "ntf_4").copy(module = "vault", code = "4821").ringing(now.plusSeconds(60)))
        assertEquals("a test alert and a confirmation do not ring", 2, rung.size)
        assertEquals(2, shown.size)
    }

    /**
     * `anUnreadablePushTheSystemNeedNotSeeIsNotReported` of `CallCoordinatorTests`: Apple wants every call's push on the
     * call screen, FCM does not.
     */
    @Test
    fun aCallThatDoesNotOpenDoesNotRing() {
        refusesCalls = false
        val call = payload(PushKind.CALL).copy(title = "Class starts").ringing(now.plusSeconds(30))
        receive(call, by = PushDeviceEntry.make(origin, "per_eve"))
        inbox().receive(sealed(call) + ("s" to "CQkJ".repeat(100)))
        inbox().receive(sealed(call) + ("r" to "x".repeat(24)))
        inbox().receive(emptyMap())
        receive(call.copy(cap = null))
        assertEquals(emptyList<String>(), rung)
    }

    @Test
    fun aCallThatCouldNotRingSaysWhatItWouldHaveReadAloud() {
        val call = payload(PushKind.CALL).copy(module = "school", moduleName = "School diary", title = "Class starts")
        receive(call.copy(speech = "Maths starts in five minutes").ringing(now.plusSeconds(30)))
        assertEquals(listOf("Class starts", "Maths starts in five minutes", "School diary"), words(shown.single()))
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
    fun theChannelsSayHowLoudEachComes() {
        receive(payload(PushKind.ALERT, "ntf_1"))
        receive(payload(PushKind.ALERT, "ntf_2").copy(urgent = true))
        receive(payload(PushKind.ALERT, "ntf_3").copy(quiet = true, urgent = true))
        assertEquals(
            listOf(PushNotifications.CHANNEL, PushNotifications.URGENT_CHANNEL, PushNotifications.QUIET_CHANNEL),
            listOf("ntf_1", "ntf_2", "ntf_3").map { of(it).channelId },
        )
        fun importance(id: String) = manager.getNotificationChannel(id).importance
        assertEquals(NotificationManager.IMPORTANCE_HIGH, importance(PushNotifications.URGENT_CHANNEL))
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, importance(PushNotifications.CHANNEL))
        assertEquals(NotificationManager.IMPORTANCE_LOW, importance(PushNotifications.QUIET_CHANNEL))
    }

    @Test
    fun aConfirmationIsUrgentOnlyWhenTheHubSaysSoAndACallAlwaysIs() {
        val confirm = payload(PushKind.CONFIRM).copy(module = "vault", code = "4821").ringing(now.plusSeconds(60))
        receive(confirm)
        receive(confirm.copy(id = "ntf_2", urgent = true))
        receive(payload(PushKind.CALL, "ntf_3").ringing(now.plusSeconds(30)))
        receive(payload(PushKind.TEST, "ntf_4").ringing(now.plusSeconds(30)))
        receive(payload(PushKind.TEST, "ntf_5"))
        assertEquals(
            listOf("alerts", "urgent", "urgent", "urgent", "alerts"),
            listOf("ntf_1", "ntf_2", "ntf_3", "ntf_4", "ntf_5").map { of(it).channelId },
        )
    }

    /** `aDuplicateGoesQuietly` of `AlertContentTests`, on the channel that stands for iOS's passive level. */
    @Test
    fun aDuplicateGoesQuietlyForADay() {
        val alert = payload(PushKind.ALERT).copy(module = "school", title = "Trip tomorrow", urgent = true)
        receive(alert)
        assertEquals(PushNotifications.URGENT_CHANNEL, shown.single().channelId)
        clock = now.plusSeconds(60)
        receive(alert)
        assertEquals(PushNotifications.QUIET_CHANNEL, shown.single().channelId)
        assertEquals("Trip tomorrow", words(shown.single())[0])
        manager.cancelAll()
        receive(alert)
        assertEquals("shown again, still quietly", PushNotifications.QUIET_CHANNEL, shown.single().channelId)
        clock = clock.plus(PushSeen.ALERT_WINDOW).plusSeconds(60)
        receive(alert)
        assertEquals(PushNotifications.URGENT_CHANNEL, shown.single().channelId)
    }

    @Test
    fun aModulesNotificationsAreOneGroupUnderItsName() {
        val alert = payload(PushKind.ALERT).copy(module = "school", moduleName = "School diary", title = "A new mark")
        receive(alert)
        receive(alert.copy(id = "ntf_2"))
        receive(alert.copy(id = "ntf_3", module = "notes", moduleName = "Hello notes"))
        receive(payload(PushKind.ALERT, "ntf_4").copy(title = "The tunnel is down"))
        val groups = listOf("ntf_1", "ntf_2", "ntf_3", "ntf_4").map { of(it).group }
        assertEquals(groups[0], groups[1])
        assertNotEquals(groups[0], groups[2])
        assertNull("the hub's own alerts are no module's", groups[3])
        assertEquals(setOf(groups[0], groups[2]), summaries.map { it.group }.toSet())
        assertEquals(setOf("School diary", "Hello notes"), summaries.map { words(it)[0] }.toSet())
        for (n in listOf(of("ntf_1"), of("ntf_2"), of("ntf_3")) + summaries) assertEquals(Notification.GROUP_ALERT_CHILDREN, n.groupAlertBehavior)
    }

    /** A louder notification moves the group's summary up; a quieter one does not move it down. */
    @Test
    fun theSummaryKeepsTheLoudestChannel() {
        val alert = payload(PushKind.ALERT).copy(module = "school", title = "A new mark")
        receive(alert.copy(quiet = true))
        assertEquals(PushNotifications.QUIET_CHANNEL, summaries.single().channelId)
        receive(alert.copy(id = "ntf_2", urgent = true))
        receive(alert.copy(id = "ntf_3"))
        assertEquals(PushNotifications.URGENT_CHANNEL, summaries.single().channelId)
    }

    @Test
    fun aLaterAlertOfAGroupTakesTheEarlierOnesPlace() {
        val group = "0123456789abcdef0123456789abcdef"
        val down = payload(PushKind.ALERT).copy(title = "The tunnel is down", collapse = group, t0 = 1_000_000)
        val restored = down.copy(id = "ntf_2", title = "The tunnel works again", quiet = true, t0 = 2_000_000)
        receive(down)
        receive(restored)
        assertEquals("The tunnel works again", words(shown.single())[0])
        assertEquals("it may sound in the earlier one's place", 0, shown.single().flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals(PushNotifications.QUIET_CHANNEL, shown.single().channelId)
        // Delivery is at least once: a late copy of the «down» does not bring it back.
        receive(down)
        assertEquals("The tunnel works again", words(shown.single())[0])
        // Another hub's group of the same digits is its own.
        val other = PushDeviceEntry.make(HubOrigin.parse("https://other.example.org")!!, "per_bob").also(entries::save)
        inbox().receive(sealedFor(down.copy(hub = other.origin.string), other))
        assertEquals(2, shown.size)
    }

    @Test
    fun aLockedScreenThatHidesSensitiveContentShowsNothingOfThePush() {
        receive(payload(PushKind.ALERT).copy(module = "school", moduleName = "School diary", title = "A new mark", body = "12"))
        for (n in shown + summaries) {
            assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
            assertEquals(listOf(text(R.string.app_name), text(R.string.android_push_unreadable), null), words(n.publicVersion))
        }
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

    /** `applyingLeavesUserInfoAsItCame`: a tap gets the sealed push and nothing else of it. */
    @Test
    fun aTapCarriesTheSealedPushAloneToTheApp() {
        val data = sealed(payload(PushKind.ALERT).copy(module = "school", title = "A new mark", url = "https://a.example.org/x"))
        inbox().receive(data + ("google.message_id" to "1"))
        val intent = shadowOf(shown.single().contentIntent)
        assertEquals("familyhub.app.MainActivity", intent.savedIntent.component!!.className)
        assertEquals(true, intent.isImmutable)
        assertEquals(data, NotificationTap.sealed(intent.savedIntent))
        assertEquals(2, intent.savedIntent.extras!!.size())
    }

    @Test
    fun theTapsOfTwoNotificationsAreApart() {
        receive(payload(PushKind.ALERT, "ntf_1"))
        receive(payload(PushKind.ALERT, "ntf_2"))
        val (first, second) = shown.map { shadowOf(it.contentIntent).savedIntent }
        assertFalse(first.filterEquals(second))
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
    }
}

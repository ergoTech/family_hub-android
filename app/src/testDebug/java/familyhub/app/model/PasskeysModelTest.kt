package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.deleteKeys
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import familyhub.app.R

/**
 * F5 to F7: the passkeys and the device links. The cases of `SignInScreensTests.swift` of `fh:ios/FamilyHubTests/Family`
 * (family-hub v1.11.0), suites «Passkeys» and «Device links», on a `FakeHub`. The suite «Sessions» of the same file is
 * F8's (T2.7).
 *
 * Unlike iOS's, the fake device here holds a key of its own for the viewer (the step-up signs with it), so the viewer has
 * one passkey more than the seed lists, and a device that holds a key cannot add another (`ALREADY_REGISTERED`): the
 * cases that add a passkey start from a device whose key was forgotten.
 */
class PasskeysModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(stepUpFresh: Boolean = false, client: (FakeHub) -> HubApi = { it }) =
        FamilyApp.make(stepUpFresh = stepUpFresh, client = client).also { app = it }

    private fun model(app: FamilyApp) = PasskeysModel(app.hub)

    private val seeded = listOf("iPhone", "MacBook Pro", "Family Hub AI")

    /** The device holds no key for the hub (the keys were removed, or it never had any). */
    private fun FamilyApp.forgetDeviceKey() {
        env.keys.deleteKeys(HubOrigin.parse(fake.origin)!!)
        assertTrue(AppAuthenticator.allKeys(env.keys).isEmpty())
    }

    private fun deviceKeys(app: FamilyApp) = AppAuthenticator.allKeys(app.env.keys)

    // Passkeys (F5, F6)

    @Test
    fun listsThePersonsKeys() = runBlocking {
        val app = app()
        val model = model(app)
        model.load()
        // The seed's three, and the one this fake device registered for the step-ups.
        assertEquals(seeded + "Family Hub AI", model.passkeys?.map { it.name })
        assertTrue(model.offersDeviceLinks)
        assertTrue(model.deviceLinks.isEmpty())
    }

    @Test
    fun addingAKeyAsksTheOwnersPromptAndListsIt() = runBlocking {
        val app = app(stepUpFresh = true)
        app.forgetDeviceKey()
        val model = model(app)
        model.load()
        val added = model.add()
        assertTrue(added)
        assertEquals(5, model.passkeys?.size)
        assertEquals("a fresh step-up asks nothing: the registration's prompt only", 1, app.reasons.size)
        assertNull(model.message)
        assertNull(model.error)
        assertEquals(PasskeysModel.Flash.Added, model.flash)
        assertEquals(5, app.fake.passkeyCount(app.fake.viewerId()!!))
        // The new key is the device's own, and the hub took it: it is kept, not pending.
        val kept = deviceKeys(app)
        assertEquals(1, kept.size)
        assertFalse(kept.single().isPending)
    }

    @Test
    fun addingAKeyAsksForTheStepUpFirst() = runBlocking {
        val app = app()
        val model = model(app)
        model.load()
        val added = model.add()
        // This device holds a key already: the step-up was asked (one prompt), then the key refused a second one.
        assertFalse(added)
        assertEquals(1, app.reasons.size)
        assertEquals(R.string.passkeys_exists, model.message)
        assertEquals(4, model.passkeys?.size)
    }

    @Test
    fun aCancelledRegistrationSaysNothing() = runBlocking {
        val app = app(stepUpFresh = true)
        app.forgetDeviceKey()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val model = model(app)
        model.load()
        val added = model.add()
        assertFalse(added)
        assertTrue(model.message == null && model.error == null)
        assertEquals(4, model.passkeys?.size)
        assertTrue("no key is left behind", deviceKeys(app).isEmpty())
    }

    @Test
    fun aKeyThisDeviceHoldsAlreadySaysSo() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = model(app)
        val added = model.add()
        assertFalse(added)
        assertEquals(R.string.passkeys_exists, model.message)
        assertEquals("nobody was asked", 0, app.reasons.size)
    }

    @Test
    fun aFailedRegistrationSaysCouldNotConfirm() = runBlocking {
        val app = app(stepUpFresh = true)
        app.forgetDeviceKey()
        app.env.verifier.failure = PasskeyError.USER_VERIFICATION_FAILED
        val model = model(app)
        val added = model.add()
        assertFalse(added)
        assertEquals(R.string.stepup_failed, model.message)
    }

    @Test
    fun aPhoneWithoutAScreenLockSaysSo() = runBlocking {
        val app = app(stepUpFresh = true)
        app.forgetDeviceKey()
        app.env.verifier.failure = PasskeyError.USER_VERIFICATION_UNAVAILABLE
        val model = model(app)
        assertFalse(model.add())
        assertEquals(R.string.android_no_screen_lock, model.message)
    }

    @Test
    fun aKeyTheHubRefusedIsNotKept() = runBlocking {
        val app = app(stepUpFresh = true, client = { RefusingFinish(it) })
        app.forgetDeviceKey()
        val model = model(app)
        assertFalse(model.add())
        assertEquals(HubErrorCode.Invalid, (model.error as? HubError)?.code)
        assertTrue("the hub refused it: the key goes", deviceKeys(app).isEmpty())
    }

    @Test
    fun renamingChangesTheRow() = runBlocking {
        val app = app()
        val model = model(app)
        model.load()
        val phone = model.passkeys!!.first()
        model.rename(phone, "Bella's iPhone")
        assertEquals("Bella's iPhone", model.passkeys?.first()?.name)
        assertEquals("Bella's iPhone", app.fake.passkeys().first().name)
        assertEquals("no step-up is asked", 0, app.reasons.size)
        assertEquals(PasskeysModel.Flash.Saved, model.flash)
    }

    @Test
    fun removingAKeyNeedsAStepUpAndKeepsThisSession() = runBlocking {
        val app = app()
        val model = model(app)
        model.load()
        val mac = model.passkeys!!.first { it.name == "MacBook Pro" }
        model.remove(mac)
        assertEquals(1, app.reasons.size)
        assertEquals(listOf("iPhone", "Family Hub AI", "Family Hub AI"), model.passkeys?.map { it.name })
        assertEquals(HubState.Ready, app.hub.state)
        assertNotNull(app.fake.viewerId())
        assertEquals("the other sessions ended, this one goes on", listOf(true), app.fake.sessions().map { it.current })
        assertEquals("not the app's own key", 1, deviceKeys(app).size)
        assertEquals(PasskeysModel.Flash.Removed, model.flash)
    }

    @Test
    fun theOnlyKeyCannotBeRemoved() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = model(app)
        model.load()
        val all = model.passkeys!!
        // Down to one key (the one this fake device registered, the last of the list).
        all.dropLast(1).forEach { model.remove(it) }
        val only = model.passkeys!!.single()
        assertEquals(all.last().id, only.id)
        try {
            model.remove(only)
            fail("the last passkey was removed")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.Conflict, e.code)
        }
        assertEquals(1, model.passkeys?.size)
    }

    @Test
    fun removingThisPhonesOwnKeyForgetsItOnThisPhone() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = model(app)
        model.load()
        // The seed's app key is another device's; the one this fake device registered is the last of the list.
        val own = model.passkeys!!.last { it.app != null }
        model.remove(own)
        assertTrue(deviceKeys(app).isEmpty())
        assertEquals(3, model.passkeys?.size)
    }

    @Test
    fun removingAnotherDevicesAppKeyLeavesThisPhonesKey() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = model(app)
        model.load()
        val other = model.passkeys!!.first { it.app != null }
        model.remove(other)
        assertEquals("this phone's key is still held, and the hub still lists it", 1, deviceKeys(app).size)
        assertEquals(3, model.passkeys?.size)
    }

    @Test
    fun whenTheHubsKeysCannotBeReadThePhonesKeyStays() = runBlocking {
        val app = app(stepUpFresh = true, client = { NoStepUpBegin(it) })
        val model = model(app)
        model.load()
        model.remove(model.passkeys!!.last { it.app != null })
        assertEquals(1, deviceKeys(app).size)
        assertNull(model.error)
    }

    @Test
    fun aStepUpThatEndedBeforeTheFinishCannotBeAnsweredAndTheNewKeyIsNotKept() = runBlocking {
        // The window runs out between begin and finish; this phone's old key is gone, so the step-up has no key to sign.
        val app = app(stepUpFresh = true, client = { ExpiringAfterBegin(it) })
        app.forgetDeviceKey()
        val model = model(app)
        assertFalse(model.add())
        assertEquals(4, app.fake.passkeyCount(app.fake.viewerId()!!))
        assertTrue("the hub never took it: the key goes", deviceKeys(app).isEmpty())
    }

    @Test
    fun aKeyRemovedElsewhereMeanwhileIsReadAgainNotShownAsAnError() = runBlocking {
        val app = app(stepUpFresh = true)
        val model = model(app)
        model.load()
        val mac = model.passkeys!!.first { it.name == "MacBook Pro" }
        app.fake.deletePasskey(mac.id)
        assertFalse(model.submitRename(mac, "Mac"))
        assertNull(model.error)
        assertTrue(model.passkeys!!.none { it.id == mac.id })
    }

    // Device links (F7)

    @Test
    fun makesALinkAsThePageOpens() = runBlocking {
        val app = app()
        val model = DeviceLinkModel(app.hub)
        model.make()
        val link = (model.phase as DeviceLinkModel.Phase.Link).link
        assertTrue(link.expiresAt.isAfter(java.time.Instant.now().plusSeconds(23 * 3600)))
        assertEquals("the hub always asks for a step-up first", 1, app.reasons.size)
        assertEquals(listOf(link.id), app.fake.deviceLinks().map { it.id })
    }

    @Test
    fun aCancelledStepUpClosesThePage() = runBlocking {
        val app = app()
        app.env.verifier.failure = PasskeyError.CANCELLED
        val model = DeviceLinkModel(app.hub)
        model.make()
        assertTrue(model.cancelled)
        assertTrue(app.fake.deviceLinks().isEmpty())
    }

    @Test
    fun theSixthLinkIsRefusedWithTheLimitText() = runBlocking {
        val app = app(stepUpFresh = true)
        repeat(5) { app.fake.createDeviceLink() }
        val model = DeviceLinkModel(app.hub)
        model.make()
        val failed = model.phase as DeviceLinkModel.Phase.Failed
        assertEquals(HubErrorCode.Conflict, failed.error.code)
        assertTrue(failed.limit)
    }

    @Test
    fun pendingLinksAreListedAndWithdrawn() = runBlocking {
        val app = app(stepUpFresh = true)
        val a = app.fake.createDeviceLink()
        app.fake.createDeviceLink()
        val model = model(app)
        model.load()
        assertEquals(2, model.deviceLinks.size)
        assertTrue(model.revoke(model.deviceLinks.first { it.id == a.id }))
        assertEquals(1, model.deviceLinks.size)
        assertEquals(1, app.fake.deviceLinks().size)
    }

    @Test
    fun aLinkUsedMeanwhileDisappearsQuietly() = runBlocking {
        val app = app(stepUpFresh = true)
        val link = app.fake.createDeviceLink()
        val model = model(app)
        model.load()
        val row = model.deviceLinks.first()
        app.fake.deleteDeviceLink(link.id)
        assertTrue(model.revoke(row))
        assertTrue(model.deviceLinks.isEmpty())
        assertNull(model.error)
    }

    @Test
    fun aFailedRevokeSaysSoAndKeepsTheLinkListedAsTheHubHasIt() = runBlocking {
        val app = app(stepUpFresh = true, client = { FailingRevoke(it) })
        val link = app.fake.createDeviceLink()
        val model = model(app)
        model.load()
        val row = model.deviceLinks.first { it.id == link.id }
        assertFalse(model.revoke(row))
        assertEquals("the failure is shown, not swallowed", HubErrorCode.Internal, (model.error as? HubError)?.code)
        assertEquals("the link stays listed: the hub still has it", listOf(link.id), model.deviceLinks.map { it.id })
        assertEquals(listOf(link.id), app.fake.deviceLinks().map { it.id })
    }

    @Test
    fun removingAKeyWithdrawsTheWaitingLinks() = runBlocking {
        val app = app(stepUpFresh = true)
        app.fake.createDeviceLink()
        val model = model(app)
        model.load()
        assertEquals(1, model.deviceLinks.size)
        model.remove(model.passkeys!!.first { it.name == "MacBook Pro" })
        assertTrue("the hub withdrew them with the other sessions", model.deviceLinks.isEmpty())
    }

    /** A hub that refuses a passkey's finish, as it does a credential that did not verify. */
    private class RefusingFinish(private val fake: FakeHub) : HubApi by fake {
        override suspend fun passkeyFinish(credential: ByteArray, name: String?) =
            throw HubError(HubErrorCode.Invalid, 400, "the credential did not verify")
    }

    /** A hub whose step-up window ends as soon as a passkey's begin was answered. */
    private class ExpiringAfterBegin(private val fake: FakeHub) : HubApi by fake {
        override suspend fun passkeyBegin() = fake.passkeyBegin().also { fake.expireStepUp() }
    }

    /** A hub whose `stepup/begin` fails: the keys it holds cannot be read. */
    private class NoStepUpBegin(private val fake: FakeHub) : HubApi by fake {
        override suspend fun stepUpBegin() = throw HubError(HubErrorCode.Internal, 500, "boom")
    }

    /** A hub whose withdrawal of a device link fails. */
    private class FailingRevoke(private val fake: FakeHub) : HubApi by fake {
        override suspend fun deleteDeviceLink(id: String) = throw HubError(HubErrorCode.Internal, 500, "boom")
    }
}

package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The phone's steps: where the receiver stands, approvals for a receiver and to show, every signed refusal, the unsigned
 * denial, and the checks of a document against its push. The cases of `ConfirmEngineTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub v1.23.0) but those of the keyring, which [DeviceKeysTest] has, and
 * of `facesChanged`, which on Android is the Keystore's own word; the second prompt is Android's.
 */
class ConfirmEngineTest {
    private val rig = ConfirmRig()
    private val pins = InMemoryReceiverPinStore()

    private fun mismatched(document: ConfirmDocument): String? =
        assertThrows(ConfirmCheckException::class.java) { ConfirmRequest.make(document, rig.ref) }.settled

    // The document

    @Test
    fun aDocumentMustBeOpenAndTheHubsIdAndModuleThePushs() {
        assertEquals("denied", mismatched(ConfirmDocument("denied")))
        fun document(
            hub: String = rig.hub,
            id: String = rig.ref.id,
            module: String? = rig.module,
            item: ConfirmItem? = rig.login,
        ) = ConfirmDocument("open", hub, id, module, "Vault", item)
        for (bad in listOf(
            document(hub = "https://other.example.com"), document(hub = rig.hub + "/"), document(id = "ntf_other"),
            document(module = "notes"), document(module = null), document(item = null),
            document(item = rig.login.copy(kind = "notice")), document(item = rig.login.copy(expiresAt = "soon")),
            // No UTF-8 carries it, so there is no hash to sign.
            document(item = rig.login.copy(title = "\uD800")),
        )) {
            assertNull(mismatched(bad))
        }
        val request = rig.request(rig.login)
        assertTrue(ConfirmCrypto.requestHash(rig.hub, rig.module, rig.login).contentEquals(request.requestHash))
        assertEquals("Vault · vault", request.moduleLabel)
        assertEquals(listOf("site" to "https://example.com"), request.expected)
        assertNull(request.showSeconds)
        assertEquals("never more than 30 seconds", 30, rig.request(rig.show).showSeconds)
        assertEquals(Instant.parse("2027-01-15T08:02:15Z"), request.answerDeadline)
    }

    // Receivers

    @Test
    fun aReceiverIsNewThenPinnedAndAnotherKeyForItIsAChange() = runBlocking {
        val request = rig.request(rig.login)
        assertEquals(ReceiverStatus.New(rig.fingerprint), rig.engine(pins).status(request))
        assertEquals(ConfirmDecision.APPROVED, rig.approve(rig.engine(pins), rig.login).answer.decision)
        assertEquals(ReceiverStatus.Pinned(rig.fingerprint, rig.now), rig.engine(pins).status(request))

        val stranger = newKeyPair().x963()
        pins.delete(rig.origin, rig.module, "rcv_mac_1")
        pins.save(rig.pin(identity = ConfirmFormat.encode(stranger)))
        assertEquals(
            ReceiverStatus.Changed(ConfirmFormat.fingerprint(stranger), rig.fingerprint),
            rig.engine(pins).status(request),
        )
        val refused = rig.approve(rig.engine(pins), rig.login)
        refused.assertRefused("receiver_changed")
        rig.assertVerifies(rig.login, refused.answer)
        assertEquals("the pin stays", listOf(rig.pin(identity = ConfirmFormat.encode(stranger))), pins.pins(rig.origin))
    }

    @Test
    fun aNewReceiverThePersonDidNotTrustIsDeniedUntrusted() = runBlocking {
        rig.approve(rig.engine(pins), rig.login, trust = false).assertRefused("untrusted", ConfirmDecision.DENIED)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun anExpiredOrTooLongLivedReceiverKeyIsRefused() = runBlocking {
        val exp = rig.login.bundle!!.receiver!!.keyExp
        for (at in listOf(exp, exp - 3601)) {
            val engine = rig.engine(pins, at = Instant.ofEpochSecond(at))
            assertEquals(ReceiverStatus.BadKey, engine.status(rig.request(rig.login)))
            rig.approve(engine, rig.login).assertRefused("receiver_key")
        }
        // The statement of another use does not verify.
        val bundle = rig.login.bundle!!
        val other = rig.login.copy(bundle = bundle.copy(receiver = rig.receiver().copy(keyNonce = "lr_8")))
        assertEquals(ReceiverStatus.BadKey, rig.engine().status(rig.request(other)))
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun aPinThatCannotBeReadIsNeverTakenForNew() {
        val broken = BrokenPins().apply { failRead = true }
        assertEquals(ReceiverStatus.Unknown, rig.engine(broken).status(rig.request(rig.login)))
        assertThrows(ReceiverPinException::class.java) { runBlocking { rig.approve(rig.engine(broken), rig.login) } }
        assertThrows(ReceiverPinException::class.java) { rig.engine(broken).trusted(rig.request(rig.login)) }
        broken.failRead = false
        assertEquals(emptyList<ReceiverPin>(), broken.pins(rig.origin))
    }

    @Test
    fun aNewReceiverIsPinnedOnlyOnceItsBundleHoldsTheExpectedValues() = runBlocking {
        val item = rig.login.copy(bundle = rig.login.bundle!!.copy(expect = mapOf("site" to "https://evil.example")))
        rig.approve(rig.engine(pins), item).assertRefused("mismatch")
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun aPinThatCannotBeSavedSendsNothing() {
        val broken = BrokenPins().apply { failSave = true }
        assertThrows(ReceiverPinException::class.java) { runBlocking { rig.approve(rig.engine(broken), rig.login) } }
        assertEquals(emptyList<ReceiverPin>(), broken.pins(rig.origin))
    }

    @Test
    fun theTrustStepListsTheModulesOtherTrustedReceivers() {
        val elsewhere = rig.pin("rcv_d").copy(origin = HubOrigin.parse("https://other.example.com")!!)
        listOf(
            rig.pin("rcv_b", name = "Bella's Mac"), rig.pin("rcv_a", name = "Alice's Mac"),
            rig.pin("rcv_c").copy(module = "notes"), elsewhere,
        ).forEach(pins::save)
        fun trusted() = rig.engine(pins).trusted(rig.request(rig.login)).map { it.receiver }
        assertEquals(listOf("rcv_a", "rcv_b"), trusted())
        pins.save(rig.pin())
        assertEquals("the request's own receiver is not another", listOf("rcv_a", "rcv_b"), trusted())
    }

    // Approvals

    @Test
    fun anApprovalForAReceiverSealsTheValuesToItAndSigns() = runBlocking {
        val answer = rig.approve(rig.engine(pins), rig.login).answer
        assertEquals(ConfirmDecision.APPROVED, answer.decision)
        assertEquals(rig.ref.cap to rig.ref.device, answer.cap to answer.device)
        rig.assertVerifies(rig.login, answer)
        val envelope = rig.openEnvelope(rig.login, answer)
        assertEquals(mapOf("login" to "alice@example.com", "password" to "hunter2-hunter2"), envelope.values)
        assertEquals(rig.bound, envelope.bound)
        assertEquals(rig.context to answer.decidedAt, envelope.context to envelope.approvedAt)
        assertEquals(ConfirmFormat.encode(rig.request(rig.login).requestHash), envelope.request)
        assertFalse("not a mint's", envelope.mint)
        assertRefused(ConfirmError.OPEN) { rig.openEnvelope(rig.login, answer, receiver = "rcv_mac_2") }
    }

    @Test
    fun anApprovalToShowHandsTheValuesBackAndSealsNothing() = runBlocking {
        val approval = rig.approve(rig.engine(), rig.show, trust = false)
        assertEquals(ConfirmDecision.APPROVED, approval.answer.decision)
        assertEquals("hunter2-hunter2", approval.shown!!.values["password"])
        rig.assertVerifies(rig.show, approval.answer)
    }

    @Test
    fun aPlainConfirmationIsApprovedSignedWithNothingOpened() = runBlocking {
        val approval = rig.approve(rig.engine(), rig.plain, trust = false)
        assertEquals(ConfirmDecision.APPROVED, approval.answer.decision)
        assertNull(approval.shown)
        rig.assertVerifies(rig.plain, approval.answer)
    }

    @Test
    fun anExpectTheBundleDoesNotHoldIsASignedMismatch() = runBlocking {
        for (expect in listOf(
            mapOf("site" to "https://example.com.evil.example"), mapOf("site" to "https://example.com/"),
            mapOf("site" to "https://example.com", "note" to "x"), mapOf("password" to "hunter2-hunter2"),
        )) {
            val item = rig.login.copy(bundle = rig.login.bundle!!.copy(expect = expect))
            val refused = rig.approve(rig.engine(), item)
            refused.assertRefused("mismatch", message = "$expect")
            rig.assertVerifies(item, refused.answer)
        }
    }

    @Test
    fun aBundleOfAnotherPersonAccountOrFormDoesNotOpen() = runBlocking {
        for (item in listOf(
            rig.login.copy(person = "per_cccccccccccccccc"), rig.login.copy(account = "acc_bbbbbbbbbbbbbbbb"),
            rig.login.copy(bundle = rig.login.bundle!!.copy(form = "edit")),
        )) {
            rig.approve(rig.engine(), item).assertRefused("open")
        }
    }

    /** A bundle sealed to this phone's public agree key by someone else is refused before anything is opened or pinned. */
    @Test
    fun aBundleThisPhoneDidNotSignIsRefusedBeforeAnything() = runBlocking {
        assertTrue(rig.engine().bundleSigned(rig.request(rig.login), rig.record.bundlePublic))
        assertFalse(rig.engine().bundleSigned(rig.request(rig.login), rig.record.signPublic))
        assertTrue("nothing to check", rig.engine().bundleSigned(rig.request(rig.plain), rig.record.bundlePublic))
        val stranger = newKeyPair()
        val forged = DeviceBundle.seal(mapOf("password" to "theirs"), rig.bound, rig.record.agreePublic, rig.binding) {
            ConfirmFormat.signatureFromDer(stranger.signDer(it))
        }
        for (value in listOf(forged, forged.substringBeforeLast('.'), "dsealed.v2.x", "")) {
            for (base in listOf(rig.login, rig.show)) {
                val item = base.copy(bundle = base.bundle!!.copy(value = value))
                assertFalse(rig.engine().bundleSigned(rig.request(item), rig.record.bundlePublic))
                val refused = rig.approve(rig.engine(pins), item)
                refused.assertRefused("open")
                rig.assertVerifies(item, refused.answer)
            }
        }
        assertEquals("no receiver is trusted for it", emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun aDenialIsUnsignedAndCarriesNoKey() {
        val answer = rig.engine().unsigned(rig.request(rig.login), ConfirmDecision.DENIED)
        assertEquals(rig.now.toEpochMilli(), answer.decidedAt)
        assertFalse(answer.isSigned)
        assertFalse(rig.ref.cap in answer.toString())
        assertEquals(setOf("cap", "device", "decision", "decided_at"), answer.json().keys)
        val failed = rig.engine().unsigned(rig.request(rig.login), ConfirmDecision.FAILED, ConfirmReason.RECEIVER_KEY)
        assertEquals("\"receiver_key\"", failed.json()["reason"].toString())
    }

    // The two prompts

    @Test
    fun aCancelledSecondPromptSendsNothingAndTrustsNobody() {
        for (item in listOf(rig.login, rig.mint())) {
            var asked = 0
            val e = assertThrows(DeviceKeyException::class.java) {
                runBlocking {
                    rig.engine(pins).approve(
                        rig.request(item), rig.keys(), trust = true,
                        signBundle = { rig.provider.signBundle(rig.record, it) },
                    ) {
                        asked++
                        throw DeviceKeyException(DeviceKeyError.CANCELLED)
                    }
                }
            }
            assertEquals(DeviceKeyError.CANCELLED, e.error)
            assertEquals(1, asked)
        }
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun theSecondPromptMustUnlockTheSameKeys() {
        val other = rig.provider.make(rig.ref.device, rig.origin, rig.now)
        val e = assertThrows(DeviceKeyException::class.java) {
            runBlocking {
                rig.engine(pins).approve(rig.request(rig.login), rig.keys(), trust = true) { rig.provider.unlock(other, "x") }
            }
        }
        assertEquals(DeviceKeyError.FAILED, e.error)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun aSignatureThatFailsIsPassingNotKeysGone() {
        fun failing() = UnlockedDeviceKeys(
            rig.record.signPublic, rig.record.agreePublic, rig.record.bundlePublic,
            signer = { throw DeviceKeyException(DeviceKeyError.FAILED) },
            opener = { bundle, binding -> runBlocking { rig.keys() }.open(bundle, binding) },
        )
        for (item in listOf(rig.login, rig.plain)) {
            val e = assertThrows(DeviceKeyException::class.java) {
                runBlocking { rig.engine(pins).approve(rig.request(item), failing(), trust = true) { rig.keys() } }
            }
            assertEquals(DeviceKeyError.FAILED, e.error)
        }
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    /** The Keystore refused the key agreement key (its few seconds passed): not a bundle that does not open. */
    @Test
    fun aKeyThatRefusesToOpenSendsNothing() {
        val late = UnlockedDeviceKeys(
            rig.record.signPublic, rig.record.agreePublic, rig.record.bundlePublic,
            signer = { error("nothing to sign") },
            opener = { _, _ -> throw DeviceKeyException(DeviceKeyError.FAILED) },
        )
        assertThrows(DeviceKeyException::class.java) {
            runBlocking { rig.engine().approve(rig.request(rig.login), late, trust = true) { rig.keys() } }
        }
    }

    @Test
    fun anEnvelopeAboveItsLimitIsASignedRefusalWithTheOnePrompt() = runBlocking {
        val large = DeviceBundle.seal(mapOf("password" to "p".repeat(1900)), rig.bound, rig.record.agreePublic, rig.binding) {
            rig.provider.signBundle(rig.record, it)
        }
        val bundle = rig.login.bundle!!.copy(value = large, context = "x".repeat(2100))
        val item = rig.login.copy(bundle = bundle)
        val refused = rig.approve(rig.engine(pins), item)
        refused.assertRefused("too_large")
        rig.assertVerifies(item, refused.answer)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
        assertNotNull(rig.approve(rig.engine(), item.copy(bundle = bundle.copy(context = ""))).answer.envelope)
    }
}

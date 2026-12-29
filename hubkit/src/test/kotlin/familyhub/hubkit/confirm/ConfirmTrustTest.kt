package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/**
 * Pairing a receiver: the codes a form keeps, the pins, and the phone's steps. The cases of `ConfirmTrustTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub v1.23.0) but those of the vector, which `ConfirmTrustVectorTest`
 * of :vectors has.
 */
class ConfirmTrustTest {
    @get:Rule val folder = TemporaryFolder()

    private val rig = ConfirmRig()
    private val pins = InMemoryReceiverPinStore()
    private val request = rig.request(rig.pairing)
    private val other = HubOrigin.parse("https://other.example.com")!!

    // Kept codes

    @Test
    fun codesAreNormalisedAsTheVaultDoes() {
        assertEquals("YWKMKTLRHZN7PWC2", ReceiverCode.normalized("ywkm-ktlr hzn7\r\npwc2\t"))
        assertEquals("a typed 0 and 1", "OIOI", ReceiverCode.normalized("01oi"))
        assertEquals("YWKM KTLR HZN7 PWC2", ReceiverCode.grouped("YWKMKTLRHZN7PWC2"))
        assertEquals(rig.code, ReceiverCode.of(rig.identityKey))
        assertEquals(ReceiverCode.LENGTH, rig.code.length)
        assertNull(ReceiverCode.of("not a key"))
    }

    @Test
    fun aKeptCodeLastsTenMinutesPerHubAndModule() {
        val file = File(folder.root, "deeper/codes.json")
        val now = rig.now
        for (kept in listOf(KeptReceiverCodes(), KeptReceiverCodes(file))) {
            fun codes(origin: HubOrigin = rig.origin, module: String = "vault", at: Instant = now) = kept.codes(origin, module, at)
            kept.keep("ywkm ktlr-hzn7 pwc2", rig.origin, "vault", now)
            kept.keep("   ", rig.origin, "vault", now)
            assertEquals(listOf("YWKMKTLRHZN7PWC2"), codes())
            assertEquals(emptyList<String>(), codes(module = "notes") + codes(origin = other))
            assertEquals(1, codes(at = now.plusSeconds(599)).size)
            assertEquals(0, codes(at = now.plusSeconds(600)).size)
            if (file.exists()) assertEquals("it outlives the app", codes(), KeptReceiverCodes(file).codes(rig.origin, "vault", now))

            kept.keep("AAAABBBBCCCCDDDD", rig.origin, "vault", now)
            kept.consume("YWKMKTLRHZN7PWC2", rig.origin, "vault", now)
            assertEquals(listOf("AAAABBBBCCCCDDDD"), codes())
            // Signing out drops this hub's codes, whatever the time.
            val later = Instant.now().plusSeconds(60)
            kept.keep("EEEEFFFFGGGGHHHH", other, "vault", later)
            kept.deleteAll(rig.origin)
            assertEquals(emptyList<String>(), codes())
            assertEquals(1, codes(origin = other, at = later).size)
            kept.deleteAll(other)

            for (n in 2 until 2 + KeptReceiverCodes.MAX_PER_MODULE + 3) kept.keep("CODE$n", rig.origin, "vault", now.plusSeconds(n.toLong()))
            assertEquals("the newest", (5..12).map { ReceiverCode.normalized("CODE$it") }, codes())
        }
        file.writeText("not json")
        assertEquals(emptyList<String>(), KeptReceiverCodes(file).codes(rig.origin, "vault", now))
    }

    // Pins

    @Test
    fun aPinIsAddedNeverReplacedAndForgotten() {
        val file = File(folder.root, "deeper/pins.json")
        for (store in listOf(InMemoryReceiverPinStore(), FileReceiverPinStore(file))) {
            store.save(rig.pin())
            assertThrows(ReceiverPinException::class.java) { store.save(rig.pin(identity = "b")) }
            assertEquals(rig.pin(), store.pin(rig.origin, rig.module, "rcv_mac_1"))
            assertNull(store.pin(other, rig.module, "rcv_mac_1"))
            assertNull(store.pin(rig.origin, "notes", "rcv_mac_1"))
            store.save(rig.pin("rcv_2"))
            store.save(rig.pin().copy(origin = other))
            if (file.exists()) assertEquals("it outlives the app", 2, FileReceiverPinStore(file).pins(rig.origin).size)
            store.delete(rig.origin, rig.module, "rcv_mac_1")
            store.delete(rig.origin, rig.module, "rcv_mac_1")
            assertEquals(listOf(rig.pin("rcv_2")), store.pins(rig.origin))
            store.deleteAll(rig.origin)
            assertEquals(0 to 1, store.pins(rig.origin).size to store.pins(other).size)
            store.deleteAll(other)
        }
        assertTrue("nothing left behind", folder.root.walk().none { it.isFile })
    }

    @Test
    fun aPinFileThatDoesNotReadIsAFailureNotNoPins() {
        val file = File(folder.root, "pins.json")
        for (text in listOf("", "{", "{\"pins\":[{}]}")) {
            file.writeText(text)
            val store = FileReceiverPinStore(file)
            assertThrows(ReceiverPinException::class.java) { store.pins(rig.origin) }
            assertThrows(ReceiverPinException::class.java) { store.save(rig.pin()) }
            assertEquals(ReceiverStatus.Unknown, rig.engine(store).status(request))
            assertEquals("kept as it is", text, file.readText())
        }
        // Signing out of the hub is the way out.
        FileReceiverPinStore(file).run { deleteAll(rig.origin); save(rig.pin()) }
        assertEquals(1, FileReceiverPinStore(file).pins(rig.origin).size)
    }

    // The phone's steps

    @Test
    fun theKeyIsCheckedAgainstTheKeptCodes() {
        val engine = rig.engine(pins)
        assertEquals("Zoë's MacBook", request.receiverName)
        assertNull(request.receiver)
        assertEquals(TrustCheck.Matches(rig.code), engine.trustCheck(request, listOf("AAAABBBBCCCCDDDD", rig.code)))
        assertEquals(TrustCheck.Mismatch(rig.fingerprint), engine.trustCheck(request, listOf("AAAABBBBCCCCDDDD")))
        assertEquals(TrustCheck.NeedsCode, engine.trustCheck(request, emptyList()))
        assertNull("no pairing", engine.trustCheck(rig.request(rig.login), listOf(rig.code)))
        assertEquals(ReceiverStatus.New(rig.fingerprint), engine.status(request))
    }

    @Test
    fun anApprovalPinsTheReceiverAndSignsWithNoEnvelope() = runBlocking {
        val approval = rig.approve(rig.engine(pins), rig.pairing, kept = listOf(rig.code))
        assertEquals(ConfirmDecision.APPROVED, approval.answer.decision)
        assertNull(approval.answer.envelope)
        rig.assertVerifies(rig.pairing, approval.answer)
        assertEquals(listOf(rig.pin("rcv_k3v7q2m9", name = "Zoë's MacBook")), pins.pins(rig.origin))
        assertEquals(ReceiverStatus.Pinned(rig.fingerprint, rig.now), rig.engine(pins).status(request))

        // A later login for that receiver needs no trust step.
        val login = rig.login.copy(bundle = rig.login.bundle!!.copy(receiver = rig.receiver("rcv_k3v7q2m9")))
        assertEquals(ReceiverStatus.Pinned(rig.fingerprint, rig.now), rig.engine(pins).status(rig.request(login)))

        // The same pairing again needs a match again; the pin stays as it was.
        assertTrue(refusedPairing(emptyList()).needsCode)
        val later = rig.engine(pins, at = rig.now.plusSeconds(5))
        assertEquals(ConfirmDecision.APPROVED, rig.approve(later, rig.pairing, kept = listOf(rig.code)).answer.decision)
        assertEquals(rig.now, pins.pins(rig.origin).single().pinnedAt)
    }

    private fun refusedPairing(kept: List<String>): ConfirmTrustException = assertThrows(ConfirmTrustException::class.java) {
        runBlocking { rig.approve(rig.engine(pins), rig.pairing, kept = kept) }
    }

    @Test
    fun aKeyThatIsNotTheEnteredCodeIsNeverApproved() {
        assertEquals(false, refusedPairing(listOf("AAAABBBBCCCCDDDD")).needsCode)
        assertEquals(true, refusedPairing(emptyList()).needsCode)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }

    @Test
    fun aReceiverPinnedWithAnotherKeyIsRefusedAndABadKeyToo() = runBlocking {
        val stranger = ConfirmFormat.encode(newKeyPair().x963())
        pins.save(rig.pin("rcv_k3v7q2m9", stranger))
        assertTrue(rig.engine(pins).status(request) is ReceiverStatus.Changed)
        rig.approve(rig.engine(pins), rig.pairing, kept = listOf(rig.code)).assertRefused("receiver_changed")
        assertEquals(stranger, pins.pins(rig.origin).single().identity)

        val bad = rig.pairing.copy(trust = rig.pairing.trust!!.copy(identity = "AAAA"))
        assertEquals(ReceiverStatus.BadKey, rig.engine().status(rig.request(bad)))
        assertNull(rig.engine().trustCheck(rig.request(bad), emptyList()))
        rig.approve(rig.engine(), bad).assertRefused("receiver_key")
    }

    @Test
    fun aPairingThePersonDidNotTrustIsDeniedUntrusted() = runBlocking {
        rig.approve(rig.engine(pins), rig.pairing, trust = false, kept = listOf(rig.code))
            .assertRefused("untrusted", ConfirmDecision.DENIED)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
    }
}

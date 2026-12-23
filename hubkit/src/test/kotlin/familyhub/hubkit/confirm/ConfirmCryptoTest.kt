package familyhub.hubkit.confirm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// Ported from pkg/contract/confirm/confirm_test.go (family-hub v1.11.0) and trust_test.go (v1.16.0): what Go's vectors
// do not reach.
class ConfirmCryptoTest {
    private val hub = "https://hub.example.com"
    private val module = "vault"
    private val now = Instant.ofEpochSecond(1_800_000_000)

    private val identity = newKeyPair()
    private val shortLived = newKeyPair()

    private fun receiver(exp: Long, nonce: String = "lr_1"): ConfirmReceiver {
        val statement = ConfirmCrypto.receiverKeyStatement(hub, module, "rcv_mac_1", shortLived.x963(), exp, nonce)
        return ConfirmReceiver(
            id = "rcv_mac_1", name = "Mac", identity = ConfirmFormat.encode(identity.x963()),
            key = ConfirmFormat.encode(shortLived.x963()), keyExp = exp, keyNonce = nonce,
            keySig = ConfirmFormat.encode(ConfirmFormat.signatureFromDer(identity.signDer(statement))),
        )
    }

    private fun check(receiver: ConfirmReceiver, now: Instant = this.now) =
        ConfirmCrypto.checkReceiverKey(hub, module, receiver, now)

    @Test
    fun aReceiversKeyIsCheckedForItsTimeAndEverySignedField() {
        val good = receiver(now.epochSecond + 60)
        assertArrayEquals(identity.x963(), check(good).identity)
        assertArrayEquals(shortLived.x963(), check(good).key)
        check(receiver(now.epochSecond + 60, nonce = ""))

        for (changed in listOf(
            good.copy(id = "rcv_other"),
            good.copy(keyExp = good.keyExp + 1),
            good.copy(keyNonce = "lr_2"),
            good.copy(keySig = "x"),
            good.copy(identity = good.key),
        )) {
            assertRefused(ConfirmError.SIGNATURE, "$changed") { check(changed) }
        }
        assertRefused(ConfirmError.KEY) { check(good.copy(identity = "x")) }
        assertRefused(ConfirmError.KEY) { check(good.copy(key = "x")) }
    }

    @Test
    fun aReceiversKeyLivesFromNowToAnHourAhead() {
        val start = now.epochSecond
        check(receiver(start + 1), now.plusMillis(999))
        check(receiver(start + 3600))
        check(receiver(start + 3600), now.plusMillis(1))
        for (exp in listOf(start, start - 1, 0, -1, Long.MIN_VALUE, start + 3601, Long.MAX_VALUE)) {
            assertRefused(ConfirmError.KEY, "$exp") { check(receiver(exp)) }
        }
        assertRefused(ConfirmError.KEY) { check(receiver(start), now.plusMillis(1)) }
    }

    private val item = ConfirmItem(
        id = "c1", account = "acc", person = "per", title = "Title", lines = listOf("a", "b"), code = "1234",
        requires = "any", createdAt = "2027-01-15T08:00:00Z", expiresAt = "2027-01-15T08:02:00Z",
    )
    private val bundle = ConfirmBundleRef(
        form = "add", value = "v", expect = mapOf("b" to "2", "a" to "1"), context = "ctx",
        receiver = ConfirmReceiver("r", "n", "i", "k", 5, "o", "s"),
    )

    private fun text(vararg fields: String) = ConfirmFormat.tuple(fields.toList())

    /** The contract's order, written out by hand (docs/CONTRACT.md "Formats", "Request hash"). */
    @Test
    fun theRequestTupleHasEveryFieldInTheContractsOrder() {
        val head = arrayOf(
            "fh-confirm/v1", hub, module, "acc", "per", "c1", "Title", "2", "a", "b", "1234", "any",
            "2027-01-15T08:00:00Z", "2027-01-15T08:02:00Z",
        )
        assertArrayEquals(text(*head, "0"), ConfirmCrypto.requestTuple(hub, module, item))
        assertArrayEquals(
            text(*head, "1", "add", "v", "2", "a", "1", "b", "2", "ctx", "0", "1", "r", "n", "i", "k", "5", "o", "s"),
            ConfirmCrypto.requestTuple(hub, module, item.copy(bundle = bundle)),
        )
        val show = ConfirmBundleRef(form = "add", value = "v", show = 30)
        assertArrayEquals(
            text(*head, "1", "add", "v", "0", "", "30", "0"),
            ConfirmCrypto.requestTuple(hub, module, item.copy(bundle = show)),
        )
    }

    private val paired = item.copy(
        requires = "device", trust = ConfirmTrust("rcv_mac_1", "Mac", ConfirmFormat.encode(identity.x963())),
    )

    private fun trust(id: String = "rcv_mac_1", name: String = "Mac", identity: String = paired.trust!!.identity) =
        paired.copy(trust = ConfirmTrust(id, name, identity))

    /** Go's TestCheckTrust and more of the same rules. */
    @Test
    fun aTrustFollowsGosRules() {
        val key = paired.trust!!.identity
        fun point(code: Int) = String(Character.toChars(code))
        for ((name, bad) in mapOf(
            "requires any" to paired.copy(requires = "any"),
            "no requires" to paired.copy(requires = ""),
            "with a bundle" to paired.copy(bundle = bundle),
            "empty id" to trust(id = ""),
            "id with a space" to trust(id = "rcv mac"),
            "id with a newline at its end" to trust(id = "rcv_mac\n"),
            "id that is not ASCII" to trust(id = "rcv_" + point(0x661)),
            "long id" to trust(id = "r".repeat(65)),
            "empty name" to trust(name = ""),
            "blank name" to trust(name = "   "),
            "name of no-break spaces" to trust(name = point(0xA0) + point(0x3000)),
            "long name" to trust(name = "n".repeat(41)),
            "name with a newline" to trust(name = "mac\nbook"),
            "name with a C1 control" to trust(name = "mac" + point(0x85)),
            "name with bidi" to trust(name = "mac" + point(0x202E) + "book"),
            "name with a zero-width space" to trust(name = "mac" + point(0x200B)),
            "name with a line separator" to trust(name = "mac" + point(0x2028)),
            "name with a paragraph separator" to trust(name = "mac" + point(0x2029)),
            "name with a tag character" to trust(name = "mac" + point(0xE0041)),
            "name with a lone surrogate" to trust(name = "mac" + Char(0xD83D)),
        )) {
            assertRefused(ConfirmError.FORMAT, name) { ConfirmCrypto.checkTrust(bad) }
        }
        for ((name, bad) in mapOf(
            "identity not a key" to "x",
            "identity padded" to "$key=",
            "identity of zeros" to ConfirmFormat.encode(ByteArray(65)),
            "no identity" to "",
        )) {
            assertRefused(ConfirmError.KEY, name) { ConfirmCrypto.checkTrust(trust(identity = bad)) }
        }

        ConfirmCrypto.checkTrust(paired)
        ConfirmCrypto.checkTrust(trust(id = "r".repeat(64), name = "n".repeat(40)))
        // 40 characters are 40 code points, also outside the BMP; the zero-width joiner and non-joiner are fine.
        ConfirmCrypto.checkTrust(trust(name = point(0x1F4BB).repeat(40)))
        ConfirmCrypto.checkTrust(trust(name = "a" + point(0x200C) + "b" + point(0x200D) + "c"))
        // Without trust nothing is asked.
        ConfirmCrypto.checkTrust(item)
        ConfirmCrypto.checkTrust(item.copy(bundle = bundle))
    }

    /** What the contract does not define is not hashed; a bad identity is, since its refusal is signed. */
    @Test
    fun trustWithABundleOrWithoutRequiresDeviceHasNoTuple() {
        for (bad in listOf(paired.copy(requires = "any"), paired.copy(bundle = bundle))) {
            assertRefused(ConfirmError.FORMAT, "$bad") { ConfirmCrypto.requestTuple(hub, module, bad) }
            assertRefused(ConfirmError.FORMAT, "$bad") { ConfirmCrypto.requestHash(hub, module, bad) }
        }
        assertArrayEquals(
            text(
                "fh-confirm/v1", hub, module, "acc", "per", "c1", "Title", "2", "a", "b", "1234", "device",
                "2027-01-15T08:00:00Z", "2027-01-15T08:02:00Z", "0", "trust", "rcv_mac_1", "Mac", "x",
            ),
            ConfirmCrypto.requestTuple(hub, module, trust(identity = "x")),
        )
    }

    @Test
    fun aDecisionWithoutAnEnvelopeHasAnEmptyField() {
        fun statement(envelope: String?) = ConfirmCrypto.decisionStatement(
            ByteArray(32), ConfirmDecision.DENIED, "untrusted", "kid", 7, envelope,
        )
        val label = "fh-confirm-decision/v1".encodeToByteArray()
        fun bytes(text: String) = text.encodeToByteArray()
        val without = ConfirmFormat.tuple(
            label, ByteArray(32), bytes("denied"), bytes("untrusted"), bytes("kid"), bytes("7"), ByteArray(0),
        )
        assertArrayEquals(without, statement(null))
        // Go's Statement takes "" for no envelope; the iPhone app would hash it.
        assertArrayEquals(without, statement(""))
        assertEquals(without.size + 32, statement("e").size)
    }

    @Test
    fun expectHoldsForExactBoundValuesOnly() {
        val bound = mapOf("site" to "https://example.com")
        assertTrue(ConfirmCrypto.expectHolds(emptyMap(), bound))
        assertTrue(ConfirmCrypto.expectHolds(bound, bound))
        assertFalse(ConfirmCrypto.expectHolds(mapOf("site" to "https://example.org"), bound))
        assertFalse("a key the bundle does not bind", ConfirmCrypto.expectHolds(mapOf("alias" to ""), bound))
    }

    // Bundle and envelope strings

    private val agreeKid = ConfirmFormat.kid(shortLived.x963())
    private val binding = BundleBinding(hub, module, "acc", "per", "add")

    private fun bundleString(ciphertext: ByteArray, signature: ByteArray = ByteArray(64)) =
        "dsealed.v2.$agreeKid.${ConfirmFormat.encode(ciphertext)}.${ConfirmFormat.encode(signature)}"

    @Test
    fun aBundleVerifiesForItsKeyBindingAndCiphertextOnly() {
        val ciphertext = ByteArray(65 + 256 + 16) { it.toByte() }
        val raw = ConfirmFormat.signatureFromDer(
            identity.signDer(DeviceBundle.statement(binding, agreeKid, ciphertext)),
        )
        val parsed = DeviceBundle.parse(bundleString(ciphertext, raw))
        assertEquals(agreeKid, parsed.kid)
        assertArrayEquals(ciphertext, parsed.ciphertext)
        assertArrayEquals(raw, parsed.signature)
        parsed.verify(identity.x963(), binding)

        assertRefused(ConfirmError.SIGNATURE) { parsed.verify(shortLived.x963(), binding) }
        for (other in listOf(
            binding.copy(hub = "https://other.example.com"), binding.copy(module = "notes"),
            binding.copy(account = "acc2"), binding.copy(person = "per2"), binding.copy(form = "edit"),
        )) {
            assertRefused(ConfirmError.SIGNATURE, "$other") { parsed.verify(identity.x963(), other) }
            assertNotEquals(
                ConfirmFormat.encode(DeviceBundle.info(binding, agreeKid)),
                ConfirmFormat.encode(DeviceBundle.info(other, agreeKid)),
            )
        }
        val flipped = ciphertext.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertRefused(ConfirmError.SIGNATURE) {
            DeviceBundle.parse(bundleString(flipped, raw)).verify(identity.x963(), binding)
        }
    }

    @Test
    fun onlyABundleStringParses() {
        val one = ByteArray(65 + 256 + 16)
        val good = bundleString(one)
        DeviceBundle.parse(good)
        assertTrue("the largest fits", bundleString(ByteArray(65 + 2048 + 16)).length <= DeviceBundle.MAX_LENGTH)
        DeviceBundle.parse(bundleString(ByteArray(65 + 2048 + 16)))
        for ((name, bad) in mapOf(
            "empty" to "",
            "plaintext" to "s3cret",
            "a short kid" to good.replace(agreeKid, agreeKid.drop(1)),
            "a kid with stray bits" to good.replace(agreeKid, "A".repeat(21) + "B"),
            "no payload" to "dsealed.v2.$agreeKid.",
            "unsigned" to good.substringBeforeLast('.'),
            "a short signature" to bundleString(one, ByteArray(63)),
            "a long signature" to bundleString(one, ByteArray(65)),
            "the old format" to good.replace("dsealed.v2.", "dsealed.v1."),
            "no block" to bundleString(ByteArray(65 + 16)),
            "half a block" to bundleString(ByteArray(65 + 384 + 16)),
            "nine blocks" to bundleString(ByteArray(65 + 2304 + 16)),
            "an empty ciphertext" to bundleString(ByteArray(0)),
        )) {
            assertRefused(ConfirmError.FORMAT, name) { DeviceBundle.parse(bad) }
        }
    }

    @Test
    fun onlyAnEnvelopeStringHasAKid() {
        fun envelope(body: Int) = "fhenv.v1.$agreeKid.${ConfirmFormat.encode(ByteArray(65 + body + 16))}"
        assertEquals(agreeKid, ConfirmEnvelope.kid(envelope(256)))
        assertEquals(agreeKid, ConfirmEnvelope.kid(envelope(4096)))
        val bad = listOf("", "fhenv.v1.x", envelope(0), envelope(257), envelope(4352), bundleString(ByteArray(337)))
        for (bad in bad) {
            assertRefused(ConfirmError.FORMAT, bad.take(40)) { ConfirmEnvelope.kid(bad) }
        }
    }
}

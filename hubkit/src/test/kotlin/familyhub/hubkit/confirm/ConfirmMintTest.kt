package familyhub.hubkit.confirm

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

/**
 * A mint: the checks before the prompt, the approval that makes a bundle the phone opens later and an envelope the
 * receiver opens, the v2 decision, the floor, the pattern and the refusals. The cases of `ConfirmMintTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub v1.23.0).
 */
class ConfirmMintTest {
    private val rig = ConfirmRig()
    private val pinned = InMemoryReceiverPinStore(listOf(rig.pin()))

    private fun generating(rule: GenerateRule) = rig.mint { it.copy(generate = mapOf("password" to rule)) }

    private fun password(item: ConfirmItem, random: () -> RandomSource = ::SystemRandomSource): String = runBlocking {
        val answer = rig.approve(rig.engine(pinned, random = random), item, trust = false).answer
        rig.openBundle(answer.bundle!!).values.getValue("password")
    }

    @Test
    fun anApprovalMakesABundleThePhoneOpensAndAnEnvelopeTheReceiverOpens() = runBlocking {
        val item = rig.mint()
        val engine = rig.engine(pinned)
        assertEquals(
            MintFacts(
                given = listOf(
                    MintFacts.Given("site", "https://example.com", isWebsite = true),
                    MintFacts.Given("alias", "example.com"), MintFacts.Given("login", "alice@example.com"),
                ),
                made = listOf(MintFacts.Made("password", 20)),
            ),
            engine.mintFacts(rig.request(item)),
        )
        val approval = rig.approve(engine, item, trust = false)
        val answer = approval.answer
        assertNull("the values it made are not handed back", approval.shown)
        rig.assertVerifies(item, answer)

        val saved = rig.openBundle(answer.bundle!!)
        assertEquals(rig.bound, saved.bound)
        assertEquals(setOf("login", "password"), saved.values.keys)
        assertEquals("alice@example.com", saved.values["login"])
        val password = saved.values.getValue("password")
        assertEquals(20, password.length)
        assertEquals(listOf(6, 13), password.indices.filter { password[it] == '-' })
        assertRefused(ConfirmError.SIGNATURE) { runBlocking { rig.openBundle(answer.bundle, form = "edit") } }

        val envelope = rig.openEnvelope(item, answer)
        assertEquals(saved.values to saved.bound, envelope.values to envelope.bound)
        assertEquals(rig.context to answer.decidedAt, envelope.context to envelope.approvedAt)
        assertTrue("marked, and the mark is signed", envelope.mint)

        // The v1 statement of the same answer does not verify.
        val v1 = ConfirmCrypto.decisionStatement(
            rig.request(item).requestHash, answer.decision, answer.reason, answer.deviceKey!!, answer.decidedAt, answer.envelope,
        )
        assertRefused(ConfirmError.SIGNATURE) {
            ConfirmFormat.verify(rig.record.signPublic, v1, ConfirmFormat.decode(answer.sig!!)!!)
        }
        assertFalse(answer.bundle in answer.toString())
        assertEquals("\"${answer.bundle}\"", answer.json()["bundle"].toString())
    }

    @Test
    fun eachApprovalMakesANewPassword() {
        assertEquals(5, List(5) { password(rig.mint()) }.toSet().size)
    }

    @Test
    fun theGeneratorTakesTheEnginesRandomSource() {
        val stream = (0 until 12).flatMap { listOf(it % 26, 26 + it % 26, 52 + it % 10) }
        assertEquals("aA0bB1cC2dD3", password(generating(GenerateRule(12, "none"))) { StreamRandom(stream) })
    }

    @Test
    fun theFloorHoldsWhateverTheItemAsks() {
        for ((rule, length) in listOf(
            GenerateRule(8, "basic") to 12, GenerateRule(20, "none", max = 10) to 10, GenerateRule(8, "none", max = 10) to 10,
        )) {
            assertEquals(length, rig.engine().mintFacts(rig.request(generating(rule)))!!.made.single().length)
            assertEquals(length, password(generating(rule)).length)
        }
    }

    @Test
    fun twoGeneratedFieldsAndExtendedSymbols() = runBlocking {
        val item = rig.mint {
            it.copy(generate = mapOf("password" to GenerateRule(24, "extended"), "pin" to GenerateRule(8, "none", max = 8)))
        }
        val saved = rig.openBundle(rig.approve(rig.engine(pinned), item).answer.bundle!!).values
        assertEquals(24 to 8, saved.getValue("password").length to saved.getValue("pin").length)
        assertTrue(PasswordGenerator.holdsClasses(saved.getValue("password").toCharArray(), symbol = true))
    }

    @Test
    fun aPatternFiltersAndOneNothingMeetsFailsSigned() = runBlocking {
        val lower = password(generating(GenerateRule(20, "basic", pattern = "[a-z]{3}.*")))
        assertTrue(lower, lower.take(3).all { it in 'a'..'z' })

        val never = generating(GenerateRule(20, "basic", pattern = "x{20}"))
        assertNotNull(rig.engine().mintFacts(rig.request(never)))
        val refused = rig.approve(rig.engine(pinned), never)
        refused.assertRefused("rules")
        rig.assertVerifies(never, refused.answer)
    }

    @Test
    fun aPatternThatTakesTooLongEndsInRulesWithoutHanging() = runBlocking {
        val start = System.nanoTime()
        rig.approve(rig.engine(pinned), generating(GenerateRule(64, "basic", pattern = "(([A-Za-z0-9-])+)+!"))).assertRefused("rules")
        assertTrue(System.nanoTime() - start < 3_000_000_000)

        val spent = ConfirmEngine(pinned, { rig.now }, patternBudget = Duration.ZERO)
        rig.approve(spent, generating(GenerateRule(20, "basic", pattern = ".*"))).assertRefused("rules")
        // Without a pattern the budget does not matter.
        assertEquals(ConfirmDecision.APPROVED, rig.approve(spent, rig.mint()).answer.decision)
    }

    @Test
    fun aMintWithoutAReceiverReturnsOnlyTheBundle() = runBlocking {
        val item = rig.mint { it.copy(receiver = null, context = "") }
        assertEquals(ReceiverStatus.None, rig.engine().status(rig.request(item)))
        val answer = rig.approve(rig.engine(), item, trust = false).answer
        assertNotNull(answer.bundle)
        rig.assertVerifies(item, answer)
    }

    @Test
    fun aBundleAboveItsLimitIsTooLarge() = runBlocking {
        val values = (1..5).associate { "k$it" to "v".repeat(500) }
        val item = rig.mint { it.copy(values = values) }
        assertNotNull(rig.engine().mintFacts(rig.request(item)))
        val refused = rig.approve(rig.engine(pinned), item)
        refused.assertRefused("too_large")
        rig.assertVerifies(item, refused.answer)
    }

    // The receiver

    @Test
    fun aNewReceiverIsTrustedFirstAndPinnedOnlyOnApproval() = runBlocking {
        val pins = InMemoryReceiverPinStore()
        val item = rig.mint()
        assertEquals(ReceiverStatus.New(rig.fingerprint), rig.engine(pins).status(rig.request(item)))
        val denied = rig.approve(rig.engine(pins), item, trust = false)
        denied.assertRefused("untrusted", ConfirmDecision.DENIED)
        rig.assertVerifies(item, denied.answer)
        assertEquals(emptyList<ReceiverPin>(), pins.pins(rig.origin))
        assertEquals(ConfirmDecision.APPROVED, rig.approve(rig.engine(pins), item).answer.decision)
        assertEquals(listOf(rig.pin()), pins.pins(rig.origin))
    }

    @Test
    fun aChangedOrBadReceiverKeyIsRefusedSigned() = runBlocking {
        val changed = InMemoryReceiverPinStore(listOf(rig.pin(identity = ConfirmFormat.encode(newKeyPair().x963()))))
        val item = rig.mint()
        val refused = rig.approve(rig.engine(changed), item)
        refused.assertRefused("receiver_changed")
        rig.assertVerifies(item, refused.answer.also { assertTrue(it.isSigned) })

        val other = rig.mint { it.copy(receiver = rig.receiver().copy(keyNonce = "lr_8")) }
        assertEquals(ReceiverStatus.BadKey, rig.engine().status(rig.request(other)))
        rig.approve(rig.engine(), other).assertRefused("receiver_key")
    }

    // Refusals

    @Test
    fun whatBreaksTheMintRulesIsRefusedBeforeThePrompt() = runBlocking {
        fun value(text: String) = rig.mint { it.copy(values = mapOf("login" to text)) }
        val rule = GenerateRule(20, "basic")
        val bad = listOf(
            rig.mint().copy(bundle = rig.login.bundle),
            rig.mint().copy(trust = rig.pairing.trust),
            rig.mint().copy(requires = "any"),
            rig.mint { it.copy(form = "Add") },
            rig.mint { it.copy(generate = emptyMap()) },
            rig.mint { it.copy(generate = mapOf("a" to rule, "b" to rule, "c" to rule)) },
            generating(rule.copy(min = 40, max = 30)),
            generating(rule.copy(symbols = "symbols")),
            generating(rule.copy(length = 7)),
            generating(rule.copy(max = 65)),
            generating(rule.copy(maxConsecutive = 10)),
            generating(rule.copy(pattern = "é")),
            generating(rule.copy(pattern = "a".repeat(513))),
            rig.mint { it.copy(values = mapOf("password" to "given")) },
            rig.mint { it.copy(bound = mapOf("login" to "alice@example.com")) },
            value("alice\u0000@example.com"), value("alice\u2028@example.com"), value("alice\u202E@example.com"),
            value("   "), value("a".repeat(513)), value("é".repeat(257)), value(""),
            rig.mint { it.copy(bound = mapOf("site" to "")) },
            rig.mint { it.copy(values = (0 until 9).associate { n -> "k$n" to "v" }) },
            rig.mint { it.copy(context = "é") },
            rig.mint { it.copy(context = "x".repeat(1025)) },
            rig.mint { it.copy(receiver = null, context = "{}") },
            rig.mint { it.copy(receiver = rig.receiver().copy(id = "")) },
            rig.mint { it.copy(receiver = rig.receiver().copy(name = "")) },
            rig.mint { it.copy(receiver = rig.receiver().copy(key = rig.identityKey)) },
            rig.mint { it.copy(receiver = rig.receiver().copy(keySig = "AAAA")) },
        )
        for ((i, item) in bad.withIndex()) {
            assertNull("item $i", rig.engine().mintFacts(rig.request(item)))
            rig.approve(rig.engine(pinned), item).assertRefused("rules", message = "item $i")
        }
        assertNotNull("a joiner is clean text", rig.engine().mintFacts(rig.request(value("a\u200Db"))))
        assertEquals("a<U+200D>b", MintFacts.Given("login", "a\u200Db").shown)
    }

    @Test
    fun aMintNeedsTheBundleKey() {
        val e = assertThrows(DeviceKeyException::class.java) {
            runBlocking { rig.engine(pinned).approve(rig.request(rig.mint()), rig.keys(), trust = false) { rig.keys() } }
        }
        assertEquals(DeviceKeyError.UNSUPPORTED, e.error)
    }

    @Test
    fun aMintIsNeitherAPairingNorAPlainConfirmation() {
        val request = rig.request(rig.mint().copy(trust = rig.pairing.trust))
        assertNull(request.trust)
        assertEquals("rcv_mac_1", request.receiver?.id)
    }

    @Test
    fun aKeyIsNamedPlainlyAndAWebAddressIsOneWithAHost() {
        assertEquals("New login", MintFacts.plainKey("new_login"))
        for (yes in listOf("https://example.com", "http://127.0.0.1:8080/x", "HTTPS://example.com", "https://приклад.укр/x", "https://my_nas.example.com", "http://[::1]:80/")) assertTrue(yes, MintFacts.isWebAddress(yes))
        for (no in listOf("example.com", "ftp://example.com", "https://", "https://a b", "https://:80/x", "https://me@/x", "https:example.com")) assertFalse(no, MintFacts.isWebAddress(no))
    }

    @Test
    fun everyFieldOfTheMintChangesTheHash() {
        fun hash(item: ConfirmItem) = ConfirmFormat.encode(ConfirmCrypto.requestHash(rig.hub, rig.module, item))
        val rule = rig.mint().mint!!.generate.getValue("password")
        val items = listOf(
            rig.plain, rig.mint(), rig.mint { it.copy(form = "edit") }, rig.mint { it.copy(values = mapOf("login" to "b")) },
            rig.mint { it.copy(bound = emptyMap()) }, rig.mint { it.copy(context = "{}") }, rig.mint { it.copy(receiver = null) },
            generating(rule.copy(length = 21)), generating(rule.copy(symbols = "none")), generating(rule.copy(min = 1)),
            generating(rule.copy(max = 33)), generating(rule.copy(maxConsecutive = 1)), generating(rule.copy(pattern = ".*")),
        )
        assertEquals(items.size, items.map(::hash).toSet().size)
        assertNotEquals(hash(items[0]), hash(items[1]))
    }
}

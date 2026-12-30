package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.PushConfirmRef
import org.junit.Assert.assertEquals
import java.time.Instant

/**
 * One phone with software keys, one module (`vault`) and its receiver, whose private keys the test holds. The receiver's
 * keys are new in every test, where the Swift tests take the throwaway ones of Go's vector (:vectors checks that).
 */
internal class ConfirmRig {
    val origin = HubOrigin.parse("https://hub.example.com")!!
    val hub = origin.string
    val module = "vault"
    val now: Instant = Instant.parse("2027-01-15T08:00:42Z")
    val ref = PushConfirmRef(origin, "ntf_k3v7q2m9x4b8c1d5", "dAlice-Pixel-0000001", "c".repeat(43), module)

    val provider = SoftwareDeviceKeys()
    val record = provider.make(ref.device, origin, now)

    val identity = newKeyPair()
    val short = newKeyPair()
    val identityKey: String = ConfirmFormat.encode(identity.x963())

    /** The receiver's fingerprint and its code. */
    val fingerprint = ConfirmFormat.fingerprint(identity.x963())
    val code = ReceiverCode.normalized(fingerprint)

    val context = """{"v":1,"req":"lr_7"}"""
    val bound = mapOf("site" to "https://example.com", "alias" to "example.com")
    val binding = BundleBinding(hub, module, ACCOUNT, PERSON, "add")

    /** A form this phone once submitted: its login and password. */
    val stored = DeviceBundle.seal(
        mapOf("login" to "alice@example.com", "password" to "hunter2-hunter2"), bound, record.agreePublic, binding,
    ) { provider.signBundle(record, it) }

    fun receiver(id: String = "rcv_mac_1", exp: Long = now.epochSecond + 258, nonce: String = "lr_7"): ConfirmReceiver {
        val statement = ConfirmCrypto.receiverKeyStatement(hub, module, id, short.x963(), exp, nonce)
        return ConfirmReceiver(
            id = id, name = "Mac (Paseo)", identity = identityKey, key = ConfirmFormat.encode(short.x963()), keyExp = exp,
            keyNonce = nonce, keySig = ConfirmFormat.encode(ConfirmFormat.signatureFromDer(identity.signDer(statement))),
        )
    }

    /** "Log in to example.com?" for the receiver. */
    val login = ConfirmItem(
        id = "vault:lr_7", account = ACCOUNT, person = PERSON, title = "Log in to example.com?",
        lines = listOf("Through: Mac (Paseo)"), code = "4821", requires = "device",
        createdAt = "2027-01-15T08:00:00Z", expiresAt = "2027-01-15T08:02:00Z",
        bundle = ConfirmBundleRef("add", stored, mapOf("site" to "https://example.com"), receiver(), context),
    )
    val show = login.copy(bundle = ConfirmBundleRef("add", stored, mapOf("site" to "https://example.com"), show = 45))
    val plain = login.copy(bundle = null)

    /** "Pair Zoë's MacBook?" */
    val pairing = plain.copy(
        id = "vault:pair:rcv_k3v7q2m9", title = "Pair Zoë's MacBook?",
        trust = ConfirmTrust("rcv_k3v7q2m9", "Zoë's MacBook", identityKey),
    )

    fun mint(change: (ConfirmMint) -> ConfirmMint = { it }): ConfirmItem = plain.copy(
        title = "Create a login on example.com?",
        mint = change(
            ConfirmMint(
                form = "add", values = mapOf("login" to "alice@example.com"),
                generate = mapOf("password" to GenerateRule(20, GenerateRule.BASIC, max = 32)), bound = bound,
                receiver = receiver(), context = context,
            ),
        ),
    )

    fun request(item: ConfirmItem): ConfirmRequest =
        ConfirmRequest.make(ConfirmDocument("open", hub, ref.id, module, "Vault", item), ref)

    fun engine(
        pins: ReceiverPinStore = InMemoryReceiverPinStore(),
        at: Instant = now,
        random: () -> RandomSource = ::SystemRandomSource,
    ) = ConfirmEngine(pins, { at }, random)

    fun pin(id: String = "rcv_mac_1", identity: String = identityKey, name: String = "Mac (Paseo)") =
        ReceiverPin(origin, module, id, identity, name, now)

    suspend fun keys(): UnlockedDeviceKeys = provider.unlock(record, FIRST)

    /** One approval as the sheet does it: a prompt, and another when the engine asks. */
    suspend fun approve(
        engine: ConfirmEngine,
        item: ConfirmItem,
        trust: Boolean = true,
        kept: List<String> = emptyList(),
    ): ConfirmApproval {
        val before = provider.unlocks.size
        val approval = engine.approve(
            request(item), keys(), trust, kept, signBundle = { provider.signBundle(record, it) },
        ) { provider.unlock(record, SECOND) }
        val prompts = provider.unlocks.drop(before)
        val expected = if (approval.answer.envelope == null) listOf(FIRST) else listOf(FIRST, SECOND)
        assertEquals("one prompt a signature", expected, prompts)
        return approval
    }

    /** Go's `VerifyAnswer`, what the module checks of a device's answer. */
    fun assertVerifies(item: ConfirmItem, a: ConfirmAnswerBody) {
        assertEquals(record.signKid, a.deviceKey)
        val approved = a.decision == ConfirmDecision.APPROVED
        val receiver = item.bundle?.receiver ?: item.mint?.receiver
        assertEquals("an envelope exactly on an approval for a receiver", approved && receiver != null, a.envelope != null)
        assertEquals("a bundle exactly on an approved mint", approved && item.mint != null, a.bundle != null)
        a.envelope?.let { assertEquals(ConfirmFormat.kid(short.x963()), ConfirmEnvelope.kid(it)) }
        val statement = ConfirmCrypto.decisionStatement(
            ConfirmCrypto.requestHash(hub, module, item), a.decision, a.reason, a.deviceKey!!, a.decidedAt, a.envelope,
            mint = item.mint != null, bundle = a.bundle,
        )
        ConfirmFormat.verify(record.signPublic, statement, ConfirmFormat.decode(a.sig!!)!!)
    }

    fun openEnvelope(item: ConfirmItem, a: ConfirmAnswerBody, receiver: String = "rcv_mac_1"): ConfirmEnvelope =
        ConfirmEnvelope.open(a.envelope!!, AgreementKey(short.x963(), short.private), hub, module, receiver, item.id)

    /** A bundle this phone made, opened as it opens one later. */
    suspend fun openBundle(value: String, form: String = "add"): OpenedBundle =
        keys().open(DeviceBundle.parse(value), binding.copy(form = form))

    companion object {
        const val ACCOUNT = "acc_abcdefgh234567ab"
        const val PERSON = "per_bcdefgh234567abc"
        const val FIRST = "first"
        const val SECOND = "second"
    }
}

/** An answer that is a signed refusal for [reason]: nothing sealed, nothing shown. */
internal fun ConfirmApproval.assertRefused(reason: String, decision: ConfirmDecision = ConfirmDecision.FAILED, message: String = "") {
    assertEquals(message, decision, answer.decision)
    assertEquals(message, reason, answer.reason)
    assertEquals(message, listOf(true, null, null, null), listOf(answer.isSigned, answer.envelope, answer.bundle, shown))
}

/** Pins whose reads or saves fail on demand. */
internal class BrokenPins(private val inner: InMemoryReceiverPinStore = InMemoryReceiverPinStore()) : ReceiverPinStore by inner {
    var failRead = false
    var failSave = false

    override fun pin(origin: HubOrigin, module: String, receiver: String): ReceiverPin? {
        if (failRead) throw ReceiverPinException()
        return inner.pin(origin, module, receiver)
    }

    override fun pins(origin: HubOrigin): List<ReceiverPin> {
        if (failRead) throw ReceiverPinException()
        return inner.pins(origin)
    }

    override fun save(pin: ReceiverPin) {
        if (failSave) throw ReceiverPinException()
        inner.save(pin)
    }
}

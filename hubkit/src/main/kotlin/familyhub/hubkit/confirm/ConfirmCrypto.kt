package familyhub.hubkit.confirm

import familyhub.hubkit.confirm.ConfirmFormat.Label
import familyhub.hubkit.confirm.ConfirmFormat.utf8
import java.time.Instant

// The statements and hashes of confirmations, as Go's pkg/contract/confirm makes them (the Go name of each is in its
// comment). No private key is made or kept here: signing and key agreement are the caller's keys.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmCrypto.swift (family-hub v1.23.0).

/**
 * What the phone and the hub sign, hash and check. `hub` is always the hub's public URL, `module` the module's id.
 * Every statement and hash here throws [ConfirmException] with [ConfirmError.FORMAT] for a text that holds a lone
 * UTF-16 surrogate ([ConfirmFormat.tuple]): such an item or binding is refused, never signed.
 */
object ConfirmCrypto {
    /** `KeysStatement`: what the device keys' proof signs. [sign] and [agree] are 65 bytes each. */
    fun keysStatement(hub: String, device: String, sign: ByteArray, agree: ByteArray): ByteArray =
        ConfirmFormat.tuple(utf8(Label.DEVICE_KEYS), utf8(hub), utf8(device), sign, agree)

    /** `ReceiverKeyStatement`: what a receiver's identity key signs to vouch for the short-lived [key] (65 bytes). */
    fun receiverKeyStatement(
        hub: String,
        module: String,
        receiver: String,
        key: ByteArray,
        exp: Long,
        nonce: String,
    ): ByteArray = ConfirmFormat.tuple(
        utf8(Label.RECEIVER_KEY), utf8(hub), utf8(module), utf8(receiver), key, utf8(exp.toString()), utf8(nonce),
    )

    /** A receiver's two keys, checked: 65 bytes each. */
    class ReceiverKeys(val identity: ByteArray, val key: ByteArray)

    /**
     * `CheckReceiverKey`: both keys are P-256 points, the short-lived key is not expired at [now] and expires at most
     * an hour after it ([ConfirmError.KEY] otherwise), and the identity key signed it for this hub, module, receiver
     * and nonce ([ConfirmError.SIGNATURE] otherwise).
     */
    fun checkReceiverKey(hub: String, module: String, receiver: ConfirmReceiver, now: Instant): ReceiverKeys {
        val identity = ConfirmFormat.decodeKey(receiver.identity)
        val key = ConfirmFormat.decodeKey(receiver.key)
        // keyExp is a whole second, so now's fraction changes neither comparison. The subtraction cannot overflow:
        // keyExp is above now by then.
        val seconds = now.epochSecond
        val alive = receiver.keyExp > seconds &&
            receiver.keyExp - ConfirmFormat.MAX_RECEIVER_KEY_LIFE_SECONDS <= seconds
        if (!alive) throw ConfirmException(ConfirmError.KEY)
        val signature = ConfirmFormat.decode(receiver.keySig) ?: throw ConfirmException(ConfirmError.SIGNATURE)
        val statement = receiverKeyStatement(hub, module, receiver.id, key, receiver.keyExp, receiver.keyNonce)
        ConfirmFormat.verify(identity, statement, signature)
        return ReceiverKeys(identity, key)
    }

    private val receiverId = Regex("[A-Za-z0-9._:-]{1,64}")

    /** `ConfirmMaxReceiverName`, in code points. */
    private const val MAX_RECEIVER_NAME = 40

    /**
     * `checkTrust`: an item with [ConfirmItem.trust] has `requires: device` and no bundle, and the trust's id and name
     * follow a receiver's rules ([ConfirmError.FORMAT] otherwise); its identity is a P-256 key ([ConfirmError.KEY]
     * otherwise). An item without trust passes.
     */
    fun checkTrust(item: ConfirmItem) {
        val trust = item.trust ?: return
        checkTrustFits(item)
        if (!receiverId.matches(trust.id) || !isCleanName(trust.name)) throw ConfirmException(ConfirmError.FORMAT)
        ConfirmFormat.decodeKey(trust.identity)
    }

    private fun checkTrustFits(item: ConfirmItem) {
        if (item.trust != null && (item.requires != "device" || item.bundle != null)) {
            throw ConfirmException(ConfirmError.FORMAT)
        }
    }

    /** A receiver's name: 1 to [MAX_RECEIVER_NAME] characters of clean text. */
    internal fun isCleanName(name: String): Boolean =
        name.codePointCount(0, name.length) <= MAX_RECEIVER_NAME && isCleanText(name)

    /**
     * Go's `cleanText`: not blank, without control characters, line or paragraph separators and format characters (bidi
     * controls, zero-width spaces) other than the zero-width joiner and non-joiner.
     */
    internal fun isCleanText(text: String): Boolean = text.isNotBlank() && text.codePoints().toArray().none {
        when (Character.getType(it).toByte()) {
            Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE -> true
            Character.FORMAT -> it != ZERO_WIDTH_NON_JOINER && it != ZERO_WIDTH_JOINER
            else -> false
        }
    }

    private const val ZERO_WIDTH_NON_JOINER = 0x200C
    private const val ZERO_WIDTH_JOINER = 0x200D

    /**
     * `RequestTuple`: the hub, the module and every field of the item exactly as written. An item with trust adds,
     * after the bundle's "0", "trust" and the trust's id, name and identity; an item with a mint adds "mint" and the
     * mint's fields there; an item with neither adds nothing.
     *
     * Trust next to a bundle (where the tuple would not cover it) or without `requires: device` is
     * [ConfirmError.FORMAT]. The hub refuses such an item; Go's tuple and the iPhone app's do not check it again. The
     * rest of [checkTrust] is not asked here: the phone also signs its refusal of a bad identity key.
     */
    fun requestTuple(hub: String, module: String, item: ConfirmItem): ByteArray = ConfirmFormat.tuple(
        buildList {
            checkTrustFits(item)
            add(Label.REQUEST)
            add(hub)
            add(module)
            add(item.account)
            add(item.person)
            add(item.id)
            add(item.title)
            add(item.lines.size.toString())
            addAll(item.lines)
            add(item.code)
            add(item.requires)
            add(item.createdAt)
            add(item.expiresAt)
            val bundle = item.bundle
            if (bundle == null) {
                add("0")
                item.trust?.let { trust ->
                    add("trust")
                    add(trust.id)
                    add(trust.name)
                    add(trust.identity)
                }
                item.mint?.let { addMint(it) }
                return@buildList
            }
            add("1")
            add(bundle.form)
            add(bundle.value)
            addCounted(bundle.expect)
            add(bundle.context)
            add(bundle.show.toString())
            addReceiver(bundle.receiver)
        },
    )

    /** "0", or "1" and the receiver's fields. */
    private fun MutableList<String>.addReceiver(receiver: ConfirmReceiver?) {
        if (receiver == null) {
            add("0")
            return
        }
        add("1")
        add(receiver.id)
        add(receiver.name)
        add(receiver.identity)
        add(receiver.key)
        add(receiver.keyExp.toString())
        add(receiver.keyNonce)
        add(receiver.keySig)
    }

    /** A mint's part of the request tuple; each map is its count, then its entries in byte order of the keys. */
    private fun MutableList<String>.addMint(mint: ConfirmMint) {
        add("mint")
        add(mint.form)
        addCounted(mint.values)
        add(mint.generate.size.toString())
        for ((key, rule) in ConfirmFormat.sortedEntries(mint.generate)) {
            add(key)
            add(rule.length.toString())
            add(rule.symbols)
            add(rule.min.toString())
            add(rule.max.toString())
            add(rule.maxConsecutive.toString())
            add(rule.pattern)
        }
        addCounted(mint.bound)
        add(mint.context)
        addReceiver(mint.receiver)
    }

    /** `RequestHash`: the SHA-256 of [requestTuple], what the phone signs. */
    fun requestHash(hub: String, module: String, item: ConfirmItem): ByteArray =
        ConfirmFormat.sha256(requestTuple(hub, module, item))

    /**
     * `Decision.Statement`: the request hash (32 bytes), the decision, its reason ("" without one), the signing key's
     * id, when (Unix milliseconds) and the SHA-256 of the envelope; without an envelope (null or "", as in Go) that
     * field is empty.
     *
     * Every decision on an item with a mint ([mint], whatever the decision) is v2: another label, and the SHA-256 of the
     * [bundle] (an empty field without one) at the end. Any other decision is v1.
     */
    fun decisionStatement(
        request: ByteArray,
        decision: ConfirmDecision,
        reason: String,
        deviceKey: String,
        decidedAt: Long,
        envelope: String?,
        mint: Boolean = false,
        bundle: String? = null,
    ): ByteArray {
        fun digest(text: String?) = if (text.isNullOrEmpty()) ByteArray(0) else ConfirmFormat.sha256(utf8(text))
        val fields = listOf(
            utf8(if (mint) Label.DECISION_V2 else Label.DECISION), request, utf8(decision.wire), utf8(reason),
            utf8(deviceKey), utf8(decidedAt.toString()), digest(envelope),
        )
        return ConfirmFormat.tuple(*(if (mint) fields + digest(bundle) else fields).toTypedArray())
    }

    /** `CheckExpect`: every expected value is the bundle's [bound] value of that key, exactly. */
    fun expectHolds(expect: Map<String, String>, bound: Map<String, String>): Boolean =
        expect.all { (key, value) -> bound[key] == value }
}

/** The number of entries, then each key and value in byte order of the keys. */
internal fun MutableList<String>.addCounted(map: Map<String, String>) {
    add(map.size.toString())
    for ((key, value) in ConfirmFormat.sortedEntries(map)) {
        add(key)
        add(value)
    }
}

/**
 * What a bundle is bound to: the fields of one submission of the form [form] by [person] of [account], at [module] on
 * [hub]. Its HPKE info and its signature both cover it.
 */
data class BundleBinding(
    val hub: String,
    val module: String,
    val account: String,
    val person: String,
    val form: String,
)

/**
 * A form submission's values sealed to the person's own phone and signed with its bundle key, as a string
 * (`dsealed.v2.<kid>.<ciphertext>.<signature>`, Go's `dsealed.go`), taken apart. The phone verifies the signature with
 * its own key before it opens a bundle, so a bundle sealed by anyone else from the public agree key is refused.
 */
class DeviceBundle private constructor(
    /** The id of the key agreement key the bundle is sealed to. */
    val kid: String,
    /** The encapsulated key and the AEAD output. */
    val ciphertext: ByteArray,
    /** `r || s`. */
    val signature: ByteArray,
) {
    /**
     * `VerifyBundle`: the signature verifies with the phone's own bundle key [bundleKey] (65 bytes) for [binding].
     * Signed by another key, or for another binding, it is [ConfirmError.SIGNATURE].
     */
    fun verify(bundleKey: ByteArray, binding: BundleBinding) =
        ConfirmFormat.verify(bundleKey, statement(binding, kid, ciphertext), signature)

    /**
     * `BundleHolds`: the plaintext is long enough for the texts [bound] and one value. All a hub can say, as it opens none.
     */
    fun hasRoomFor(bound: Map<String, String>): Boolean = try {
        val least = ConfirmPlain.json(OpenedBundle(mapOf("a" to ""), bound)).size
        ciphertext.size - ConfirmFormat.ENC_LENGTH - ConfirmFormat.TAG_LENGTH >= least
    } catch (_: ConfirmException) {
        false
    }

    /**
     * `OpenBundle`: opens the bundle with the phone's key agreement key [agree] for [binding], after checking that it
     * is sealed to that key ([ConfirmError.UNKNOWN_KEY]) and that the phone's own bundle key [bundleKey] signed it
     * ([ConfirmError.SIGNATURE], before any use of [agree]). What then does not open, or is no bundle, is
     * [ConfirmError.OPEN]. For a confirmation's bundle and for one a form offers to prefill alike.
     */
    fun open(agree: AgreementKey, bundleKey: ByteArray, binding: BundleBinding): OpenedBundle {
        if (kid != ConfirmFormat.kid(agree.publicKey)) throw ConfirmException(ConfirmError.UNKNOWN_KEY)
        verify(bundleKey, binding)
        val padded = Hpke.open(agree, info(binding, kid), ciphertext)
        return try {
            ConfirmPlain.bundle(padded)
        } finally {
            padded.fill(0)
        }
    }

    companion object {
        const val PREFIX = "dsealed.v2."

        /** The longest bundle string. */
        const val MAX_LENGTH = 3072

        /** Bytes of the plaintext, a multiple of [PADDING]. */
        internal const val MAX_PLAIN = 2048
        internal const val PADDING = 256

        /**
         * `SealBundle`: seals [values] and the [bound] texts to the phone's own key agreement key [agreeKey] (65 bytes)
         * for [binding], and signs the bundle with its bundle key through [sign] (`r || s`). A form or a key that is no
         * field's, no value at all or a NUL in one is [ConfirmError.FORMAT], a plaintext above the limit
         * [ConfirmError.TOO_LARGE], before anything is signed; what [sign] throws passes through.
         */
        fun seal(
            values: Map<String, String>,
            bound: Map<String, String>,
            agreeKey: ByteArray,
            binding: BundleBinding,
            sign: (ByteArray) -> ByteArray,
        ): String {
            if (!isKey(binding.form)) throw ConfirmException(ConfirmError.FORMAT)
            val plain = ConfirmPlain.json(OpenedBundle(values, bound))
            val kid = ConfirmFormat.kid(agreeKey)
            val ciphertext = try {
                if (plain.size > MAX_PLAIN) throw ConfirmException(ConfirmError.TOO_LARGE)
                val padded = ConfirmPlain.pad(plain, PADDING)
                try {
                    Hpke.seal(agreeKey, info(binding, kid), padded)
                } finally {
                    padded.fill(0)
                }
            } finally {
                plain.fill(0)
            }
            val signature = sign(statement(binding, kid, ciphertext))
            return PREFIX + kid + "." + ConfirmFormat.encode(ciphertext) + "." + ConfirmFormat.encode(signature)
        }

        /** The key of a form or of a form's field: `^[a-z][a-z0-9_]{0,31}$`. */
        fun isKey(text: String): Boolean = ConfirmPlain.KEY.matches(text)

        /** `ParseBundle`: checks the form and the sizes only; anything else is [ConfirmError.FORMAT]. */
        fun parse(value: String): DeviceBundle {
            if (value.length > MAX_LENGTH) throw ConfirmException(ConfirmError.FORMAT)
            val dot = value.lastIndexOf('.')
            val signature = if (dot < 0) null else ConfirmFormat.decode(value.substring(dot + 1))
            if (signature == null || signature.size != ConfirmFormat.SIGNATURE_LENGTH) {
                throw ConfirmException(ConfirmError.FORMAT)
            }
            val cut = ConfirmFormat.cut(value.substring(0, dot), PREFIX, MAX_LENGTH)
            ConfirmFormat.checkCiphertext(cut.payload, PADDING, MAX_PLAIN)
            return DeviceBundle(cut.kid, cut.payload, signature)
        }

        /** `DeviceInfo`: the HPKE info of a bundle sealed to the key [kid]. */
        fun info(binding: BundleBinding, kid: String): ByteArray = ConfirmFormat.tuple(
            listOf(
                Label.DEVICE_SEAL, binding.hub, binding.module, binding.account, binding.person, binding.form, kid,
            ),
        )

        /** `BundleStatement`: what the signature signs: the binding, the key id and the ciphertext's SHA-256. */
        fun statement(binding: BundleBinding, kid: String, ciphertext: ByteArray): ByteArray = ConfirmFormat.tuple(
            utf8(Label.BUNDLE_SIG), utf8(binding.hub), utf8(binding.module), utf8(binding.account),
            utf8(binding.person), utf8(binding.form), utf8(kid), ConfirmFormat.sha256(ciphertext),
        )
    }
}

/** The plaintext of an opened bundle. The values are secrets: show or send them, never log or keep them. */
class OpenedBundle(
    /** Form field key to value, of the fields sealed to the device; at least one. */
    val values: Map<String, String>,
    /** The submission's text fields, key to value (empty ones left out). */
    val bound: Map<String, String>,
)

/**
 * What the phone hands a receiver after an approval (Go's `envelope.go`): the bundle's values with the module's
 * context. The phone makes one without [devicePub] and [sig] and calls [seal]; [open] gives one with both.
 */
class ConfirmEnvelope(
    /** The module's item id of the confirmation. */
    val confirm: String,
    /** The request hash, base64url. */
    val request: String,
    val context: String,
    val values: Map<String, String>,
    val bound: Map<String, String>,
    /** Unix milliseconds of the phone's clock. */
    val approvedAt: Long,
    /** The phone's device signing key, base64url of its 65 bytes. */
    val devicePub: String = "",
    /** That key's signature over [statement], base64url of `r || s`. */
    val sig: String = "",
    /**
     * Set by the phone only on a mint's envelope, never on one opened from a stored bundle. It is signed: a receiver tells
     * fresh values from stored ones by it, never by the module's [context].
     */
    val mint: Boolean = false,
) {
    /** `Envelope.Statement`: what the device signing key signs, for the receiver's short-lived key [keyKid]. */
    fun statement(hub: String, module: String, receiver: String, keyKid: String): ByteArray = ConfirmFormat.tuple(
        buildList {
            add(Label.ENVELOPE_SIG)
            add(hub)
            add(module)
            add(receiver)
            add(keyKid)
            add(confirm)
            add(request)
            add(context)
            addCounted(values)
            addCounted(bound)
            add(approvedAt.toString())
            if (mint) add("mint")
        },
    )

    /**
     * `SealEnvelope`: signs the envelope with the device signing key, whose public key is [signPub] (65 bytes) and
     * whose [sign] gives `r || s`, and seals it to the receiver's short-lived key [receiverKey] (65 bytes, checked by
     * [ConfirmCrypto.checkReceiverKey] before) for [receiver] of [module] on [hub]. [devicePub] and [sig] are set
     * here. A plaintext above the limit is [ConfirmError.TOO_LARGE] and [sign] is not called then, so a key that signs
     * once can still sign the refusal; what [sign] throws passes through.
     */
    fun seal(
        receiverKey: ByteArray,
        hub: String,
        module: String,
        receiver: String,
        signPub: ByteArray,
        sign: (ByteArray) -> ByteArray,
    ): String {
        val kid = ConfirmFormat.kid(receiverKey)
        fun signed(signature: ByteArray) = ConfirmPlain.json(
            ConfirmEnvelope(
                confirm, request, context, values, bound, approvedAt,
                devicePub = ConfirmFormat.encode(signPub), sig = ConfirmFormat.encode(signature), mint = mint,
            ),
        )
        // Every signature is as long as this one, so the size is known before there is one.
        val unsigned = signed(ByteArray(ConfirmFormat.SIGNATURE_LENGTH))
        unsigned.fill(0)
        if (unsigned.size > MAX_PLAIN) throw ConfirmException(ConfirmError.TOO_LARGE)
        val plain = signed(sign(statement(hub, module, receiver, kid)))
        try {
            val padded = ConfirmPlain.pad(plain, PADDING)
            val ciphertext = try {
                Hpke.seal(receiverKey, info(hub, module, receiver, kid, confirm), padded)
            } finally {
                padded.fill(0)
            }
            return PREFIX + kid + "." + ConfirmFormat.encode(ciphertext)
        } finally {
            plain.fill(0)
        }
    }

    companion object {
        const val PREFIX = "fhenv.v1."

        /** The longest envelope string. */
        const val MAX_LENGTH = 6144

        /** Bytes of the plaintext, a multiple of [PADDING]. */
        internal const val MAX_PLAIN = 4096
        internal const val PADDING = 256

        /** `EnvelopeInfo`: the HPKE info for the confirmation with the module's item id [confirm]. */
        fun info(hub: String, module: String, receiver: String, keyKid: String, confirm: String): ByteArray =
            ConfirmFormat.tuple(listOf(Label.ENVELOPE, hub, module, receiver, keyKid, confirm))

        /** `ParseEnvelope` for its key id: checks the form and the sizes only; else [ConfirmError.FORMAT]. */
        fun kid(value: String): String = parse(value).kid

        private fun parse(value: String): ConfirmFormat.Cut {
            val cut = ConfirmFormat.cut(value, PREFIX, MAX_LENGTH)
            ConfirmFormat.checkCiphertext(cut.payload, PADDING, MAX_PLAIN)
            return cut
        }

        /**
         * `OpenEnvelope`, what a receiver does (the phone never opens one; this is for tests and a fake receiver):
         * opens [value] with the short-lived key [key] as [receiver] of [module] on [hub], for the confirmation
         * [confirm], and checks that it names that confirmation and that its signature verifies with its own
         * [devicePub]. Another key is [ConfirmError.UNKNOWN_KEY], a bad signature [ConfirmError.SIGNATURE], anything
         * else [ConfirmError.OPEN]. A real receiver still checks [devicePub] against the keys it pinned.
         */
        fun open(
            value: String,
            key: AgreementKey,
            hub: String,
            module: String,
            receiver: String,
            confirm: String,
        ): ConfirmEnvelope {
            val cut = parse(value)
            if (cut.kid != ConfirmFormat.kid(key.publicKey)) throw ConfirmException(ConfirmError.UNKNOWN_KEY)
            val padded = Hpke.open(key, info(hub, module, receiver, cut.kid, confirm), cut.payload)
            val envelope = try {
                ConfirmPlain.envelope(padded)
            } finally {
                padded.fill(0)
            }
            if (envelope.confirm != confirm) throw ConfirmException(ConfirmError.OPEN)
            val devicePub = ConfirmFormat.decode(envelope.devicePub)
            val signature = ConfirmFormat.decode(envelope.sig)
            if (devicePub == null || signature == null) throw ConfirmException(ConfirmError.SIGNATURE)
            try {
                ConfirmFormat.verify(devicePub, envelope.statement(hub, module, receiver, cut.kid), signature)
            } catch (e: ConfirmException) {
                // A key that is none is a signature that does not hold, as in Go.
                throw ConfirmException(ConfirmError.SIGNATURE, e)
            }
            return envelope
        }
    }
}

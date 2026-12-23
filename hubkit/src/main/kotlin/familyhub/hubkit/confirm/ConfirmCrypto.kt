package familyhub.hubkit.confirm

import familyhub.hubkit.confirm.ConfirmFormat.Label
import familyhub.hubkit.confirm.ConfirmFormat.utf8
import java.time.Instant

// The statements and hashes of confirmations, as Go's pkg/contract/confirm makes them (the Go name of each is in its
// comment). No private key is made or kept here: signing and key agreement are the caller's keys. Sealing a form's
// bundle joins with the forms that need it (T8.5).
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ConfirmCrypto.swift (family-hub v1.11.0; the request tuple and opening
// and sealing as of v1.16.0).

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

    /**
     * Go's `cleanText` for a receiver's name: 1 to [MAX_RECEIVER_NAME] characters, not blank, without control
     * characters, line or paragraph separators and format characters (bidi controls, zero-width spaces) other than the
     * zero-width joiner and non-joiner.
     */
    private fun isCleanName(name: String): Boolean {
        val points = name.codePoints().toArray()
        return points.size <= MAX_RECEIVER_NAME && name.isNotBlank() && points.none {
            when (Character.getType(it).toByte()) {
                Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SURROGATE -> true
                Character.FORMAT -> it != ZERO_WIDTH_NON_JOINER && it != ZERO_WIDTH_JOINER
                else -> false
            }
        }
    }

    private const val ZERO_WIDTH_NON_JOINER = 0x200C
    private const val ZERO_WIDTH_JOINER = 0x200D

    /**
     * `RequestTuple`: the hub, the module and every field of the item exactly as written. An item with trust adds,
     * after the bundle's "0", "trust" and the trust's id, name and identity; an item without one adds nothing.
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
                return@buildList
            }
            add("1")
            add(bundle.form)
            add(bundle.value)
            addCounted(bundle.expect)
            add(bundle.context)
            add(bundle.show.toString())
            val receiver = bundle.receiver
            if (receiver == null) {
                add("0")
                return@buildList
            }
            add("1")
            add(receiver.id)
            add(receiver.name)
            add(receiver.identity)
            add(receiver.key)
            add(receiver.keyExp.toString())
            add(receiver.keyNonce)
            add(receiver.keySig)
        },
    )

    /** `RequestHash`: the SHA-256 of [requestTuple], what the phone signs. */
    fun requestHash(hub: String, module: String, item: ConfirmItem): ByteArray =
        ConfirmFormat.sha256(requestTuple(hub, module, item))

    /**
     * `Decision.Statement`: the request hash (32 bytes), the decision, its reason ("" without one), the signing key's
     * id, when (Unix milliseconds) and the SHA-256 of the envelope; without an envelope (null or "", as in Go) that
     * field is empty.
     */
    fun decisionStatement(
        request: ByteArray,
        decision: ConfirmDecision,
        reason: String,
        deviceKey: String,
        decidedAt: Long,
        envelope: String?,
    ): ByteArray = ConfirmFormat.tuple(
        utf8(Label.DECISION), request, utf8(decision.wire), utf8(reason), utf8(deviceKey), utf8(decidedAt.toString()),
        if (envelope.isNullOrEmpty()) ByteArray(0) else ConfirmFormat.sha256(utf8(envelope)),
    )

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
        },
    )

    /**
     * `SealEnvelope`: signs the envelope with the device signing key, whose public key is [signPub] (65 bytes) and
     * whose [sign] gives `r || s`, and seals it to the receiver's short-lived key [receiverKey] (65 bytes, checked by
     * [ConfirmCrypto.checkReceiverKey] before) for [receiver] of [module] on [hub]. [devicePub] and [sig] are set
     * here. A plaintext above the limit is [ConfirmError.TOO_LARGE]; what [sign] throws passes through.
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
        val signature = sign(statement(hub, module, receiver, kid))
        val signed = ConfirmEnvelope(
            confirm, request, context, values, bound, approvedAt,
            devicePub = ConfirmFormat.encode(signPub), sig = ConfirmFormat.encode(signature),
        )
        val plain = ConfirmPlain.json(signed)
        try {
            if (plain.size > MAX_PLAIN) throw ConfirmException(ConfirmError.TOO_LARGE)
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

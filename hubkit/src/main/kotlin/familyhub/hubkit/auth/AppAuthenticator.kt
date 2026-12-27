package familyhub.hubkit.auth

import familyhub.hubkit.models.WebAuthnOptions
import java.security.GeneralSecurityException
import java.time.Instant
import java.util.UUID

/**
 * The app as its own WebAuthn authenticator and client, the app's one way to sign in to any hub (`gk:docs/NATIVE.md`,
 * "The app authenticator", mcp-gatekeeper v0.9.0). One per hub: it signs only for that hub's RP ID and origin.
 *
 * Ported from `fh:ios/HubKit/Sources/HubKit/Auth/AppAuthenticator.swift` (family-hub v1.11.0), but for the key: iOS
 * makes a software key and gives its scalar to the store; here the store makes the key and signs ([AppKeyStore]), and
 * the prompt before a signature authorizes that very signature ([UserVerifier]).
 *
 * - One P-256 key per (origin, RP ID, user handle), kept by an [AppKeyStore] (`KeystoreAppKeyStore` in the app) with
 *   its credential id (`SHA-256(0x04 || X || Y)`), RP ID, origin and user handle.
 * - Registration answers `register/begin` and `me/passkeys/begin`; assertion answers `login/begin` (discoverable) and
 *   `stepup/begin` (`allowCredentials`). The options come in as the server sent them and the credential goes out as
 *   the JSON to send as `credential` to the matching finish.
 * - Before every ceremony the device owner authenticates ([UserVerifier]): the UV flag is set only after that.
 *   Attestation `none`, AAGUID [aaguid], BE = BS = 0 for the life of a key, sign count always 0. The one exception is
 *   the registration of the device link app connect made: it takes an [AppConnectToken], which only the exchange
 *   gives, so no other call can skip the prompt.
 *
 * A new key stays **pending** until the caller reports the finish's outcome (`fh:ios/FamilyHub/Model/
 * SignInCoordinator.swift:9-11,57-75`):
 *
 * 1. [register] keeps the new key (pending) before it hands out the credential, so a lost answer never loses a key the
 *    hub may have taken.
 * 2. The finish succeeded: [commit]. The key stops being pending and every other key of the same (origin, RP ID, user
 *    handle) is deleted: this is when a replaced key goes. Keys for another origin are never touched, even under the
 *    same RP ID.
 * 3. The finish was refused (an answer from the hub, such as `400`, `404` or `409`): [discard].
 * 4. No answer (offline, a timeout, a 5xx): neither. The key stays pending next to the old one, and sign-in prefers the
 *    newest key of a person. A sign-in with a pending key that the hub accepts ends with [commit]; one the hub refuses
 *    with `invalid` ends with [discard] and a new sign-in, which then uses the older key.
 *
 * A **lost** key (Android only: the Keystore invalidated it, [AppKeyStore.isLost]) never signs: an assertion whose only
 * keys are lost throws [PasskeyError.KEY_LOST] before asking anybody. Nor does it count as "already connected": the
 * device link that connects the device again lists it in `excludeCredentials`, and its registration's [commit]
 * deletes it.
 *
 * @property relyingParty the hub this authenticator signs for.
 */
class AppAuthenticator(
    val relyingParty: RelyingParty,
    private val store: AppKeyStore,
    private val verifier: UserVerifier,
    private val aaguid: UUID = WebAuthnWire.FAMILY_HUB_AAGUID,
    private val now: () -> Instant = Instant::now,
) {
    /** A registration: the credential for the finish, and the new key, pending until [commit] or [discard]. */
    class Registration(credential: ByteArray, val key: AppKey) {
        private val bytes = credential.copyOf()

        /** The JSON to send as `credential` to `register/finish` or `me/passkeys/finish`. */
        val credential: ByteArray get() = bytes.copyOf()
    }

    /** An assertion: the credential for the finish, and the key that signed it. */
    class Assertion(credential: ByteArray, val key: AppKey) {
        private val bytes = credential.copyOf()

        /**
         * The JSON to send as `credential` to `login/finish` or `stepup/finish`. When [key] is pending, report the
         * finish's outcome ([commit] or [discard]).
         */
        val credential: ByteArray get() = bytes.copyOf()
    }

    // Registration

    /**
     * Makes a key for the person the options name, after the device owner authenticated (strong biometrics or the
     * screen lock, a prompt without a crypto object: making a key needs no private key, and `fmt: none` signs nothing).
     *
     * Refuses, before asking anything: an `rp.id` other than the hub's ([PasskeyError.WRONG_RELYING_PARTY]), no ES256
     * ([PasskeyError.UNSUPPORTED_ALGORITHM]), an `excludeCredentials` entry this device holds for the hub and can still
     * use ([PasskeyError.ALREADY_REGISTERED]: the device is already connected), malformed options
     * ([PasskeyError.INVALID_OPTIONS]).
     *
     * @param options the `options` of `register/begin` or `me/passkeys/begin`, as the server sent them.
     * @param reason the localized reason shown with the prompt.
     */
    suspend fun register(options: WebAuthnOptions, reason: String): Registration {
        val request = checkedRegistration(options)
        verifier.verifyUser(reason) // UV below is true only because this returned
        return makeKey(request)
    }

    /**
     * Makes a key for the device link that app connect made, **without a prompt of its own**, and for nothing else
     * (`gk:docs/NATIVE.md`, "The app's key without a second prompt"). The UV flag stands on the person's passkey use on
     * the hub's own page, in the tab this app opened, within the step-up window before the approval; every later use of
     * the key asks for the device owner. The refusals are the other [register]'s.
     *
     * @param options the `options` of `register/begin`, which was called with [grant]'s token.
     * @param grant the exchange's answer. Holding it is the permission, so it is not read.
     */
    @Suppress("UNUSED_PARAMETER")
    fun register(options: WebAuthnOptions, grant: AppConnectToken): Registration = makeKey(checkedRegistration(options))

    private fun checkedRegistration(options: WebAuthnOptions): WebAuthnWire.CreationRequest {
        val request = WebAuthnWire.creationRequest(options, relyingParty.id)
        val excluded = request.excludedCredentialIds
        val connected = ownKeys().any { key -> excluded.any { key.hasCredentialId(it) } && !store.isLost(key) }
        if (connected) throw PasskeyException(PasskeyError.ALREADY_REGISTERED)
        return request
    }

    private fun makeKey(request: WebAuthnWire.CreationRequest): Registration {
        val made = store.create { credentialId -> // kept before the hub sees the credential
            AppKey(
                credentialId = credentialId,
                rpId = relyingParty.id,
                origin = relyingParty.origin,
                userHandle = request.userId,
                userName = request.userName,
                userDisplayName = request.userDisplayName,
                createdAt = now(),
                isPending = true,
            )
        }
        val credentialId = made.key.credentialId
        val clientData = WebAuthnWire.clientDataJson(WebAuthnWire.CeremonyType.CREATE, request.challenge, relyingParty)
        val authenticatorData = WebAuthnWire.registrationAuthenticatorData(relyingParty.id, aaguid, made.publicKey)
        val credential = WebAuthnWire.registrationCredential(
            credentialId,
            clientData,
            WebAuthnWire.attestationObject(authenticatorData),
        )
        return Registration(credential, made.key)
    }

    /**
     * The finish took the key: it stops being pending, and every other key of its (origin, RP ID, user handle) is
     * deleted. A key of the same person for another origin under the same RP ID is never touched.
     */
    fun commit(key: AppKey) {
        val held = heldKeys(matching = key)
        var current = held.firstOrNull { it.hasCredentialId(key.credentialId) }
            ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)
        if (current.isPending) {
            current = current.withPending(false)
            store.update(current)
        }
        for (other in held) {
            if (other.origin == current.origin && other.hasUserHandle(current.userHandle) &&
                !other.hasCredentialId(current.credentialId)
            ) {
                store.delete(other)
            }
        }
    }

    /** The hub refused the key: it is deleted. Only a pending key can be discarded. */
    fun discard(key: AppKey) {
        val current = heldKeys(matching = key).firstOrNull { it.hasCredentialId(key.credentialId) }
            ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)
        if (!current.isPending) throw PasskeyException(PasskeyError.KEY_NOT_PENDING)
        store.delete(current)
    }

    /**
     * Forgets every key of this hub's origin, pending and lost ones included. Keys of other hubs, even under the same
     * RP ID, stay. The hub is not told: its passkey list still names the app until the person removes it there.
     */
    fun forgetKeys() = store.deleteKeys(relyingParty.origin)

    /**
     * Forgets this hub's keys of one person, pending and lost ones included: they have no account there any more. A key's
     * user handle is the person id's bytes (`gk:docs/NATIVE.md`, "The app authenticator"). Other people's keys for the same
     * hub on this device stay.
     */
    fun forgetKeysOf(personId: String) {
        val handle = personId.encodeToByteArray()
        for (key in ownKeys()) if (key.hasUserHandle(handle)) store.delete(key)
    }

    /**
     * Forgets this hub's keys whose credential id is among [credentialIds], and no other: the person removed those
     * passkeys on the hub. Keys of other hubs, of other credentials and of other people stay. Ids this device holds no
     * key for are ignored.
     */
    fun forgetKeys(credentialIds: Collection<ByteArray>) {
        for (key in ownKeys()) if (credentialIds.any { key.hasCredentialId(it) }) store.delete(key)
    }

    /**
     * The credential ids a `stepup/begin` lists in `allowCredentials`: the keys the hub holds for the signed-in person.
     * Throws [PasskeyError.WRONG_RELYING_PARTY] and [PasskeyError.INVALID_OPTIONS] as [assert] does.
     */
    fun listedCredentialIds(options: WebAuthnOptions): List<ByteArray> =
        WebAuthnWire.assertionRequest(options, relyingParty.id).allowedCredentialIds

    /** This hub's keys: the store's keys of its RP ID that were made for its origin. */
    private fun heldKeys(matching: AppKey): List<AppKey> {
        if (matching.rpId != relyingParty.id || matching.origin != relyingParty.origin) {
            throw PasskeyException(PasskeyError.UNKNOWN_KEY)
        }
        return ownKeys()
    }

    private fun ownKeys(): List<AppKey> = store.keys(relyingParty.id).filter { it.origin == relyingParty.origin }

    // Assertion

    /**
     * The people who can sign in with these options: one key per user handle (the newest), sorted by name. More than
     * one means the caller asks which and passes that key to [assert].
     *
     * Throws as [assert] does for the options and the keys: [PasskeyError.WRONG_RELYING_PARTY],
     * [PasskeyError.INVALID_OPTIONS], [PasskeyError.NO_KEY_FOR_THIS_SERVER], [PasskeyError.ORIGIN_MISMATCH],
     * [PasskeyError.KEY_LOST].
     */
    fun signInCandidates(options: WebAuthnOptions): List<AppKey> {
        val request = WebAuthnWire.assertionRequest(options, relyingParty.id)
        return newestPerPerson(selection(request).usable)
    }

    /**
     * Signs the options' challenge with a key of this hub, through the device owner's prompt.
     *
     * Without `allowCredentials` (a discoverable sign-in) any key of the hub may sign; with it (a step-up) only a
     * listed one. Nothing is signed, and nobody is asked, when no key fits ([PasskeyError.NO_KEY_FOR_THIS_SERVER]),
     * when the keys were made for another origin ([PasskeyError.ORIGIN_MISMATCH]), when every fitting key is lost
     * ([PasskeyError.KEY_LOST]), when the options name another RP ID ([PasskeyError.WRONG_RELYING_PARTY]), or when
     * several people fit and [key] is null ([PasskeyError.ACCOUNT_CHOICE_REQUIRED]).
     *
     * @param options the `options` of `login/begin` or `stepup/begin`, as the server sent them.
     * @param key the person's key, chosen from [signInCandidates]; null when one person fits.
     * @param reason the localized reason shown with the prompt.
     */
    suspend fun assert(options: WebAuthnOptions, key: AppKey? = null, reason: String): Assertion {
        val request = WebAuthnWire.assertionRequest(options, relyingParty.id)
        val selection = selection(request)
        val chosen = if (key != null) {
            selection.usable.firstOrNull { it.hasCredentialId(key.credentialId) } ?: run {
                val credentialId = key.credentialId
                val error = when {
                    selection.lost.any { it.hasCredentialId(credentialId) } -> PasskeyError.KEY_LOST
                    selection.listed.any { it.hasCredentialId(credentialId) } -> PasskeyError.ORIGIN_MISMATCH
                    else -> PasskeyError.NO_KEY_FOR_THIS_SERVER
                }
                throw PasskeyException(error)
            }
        } else {
            newestPerPerson(selection.usable).singleOrNull()
                ?: throw PasskeyException(PasskeyError.ACCOUNT_CHOICE_REQUIRED)
        }
        // Never a signature for another RP ID or origin than the key's own.
        if (chosen.rpId != relyingParty.id || chosen.origin != relyingParty.origin) {
            throw PasskeyException(PasskeyError.ORIGIN_MISMATCH)
        }
        // The key must be the credential id's: a record that names another key never signs.
        if (!chosen.hasCredentialId(WebAuthnWire.credentialId(store.publicKey(chosen)))) {
            throw PasskeyException(PasskeyError.CORRUPT_KEY)
        }

        val clientData = WebAuthnWire.clientDataJson(WebAuthnWire.CeremonyType.GET, request.challenge, relyingParty)
        val authenticatorData = WebAuthnWire.assertionAuthenticatorData(relyingParty.id)
        val unlocked = verifier.verifyUser(reason, store.signature(chosen)) // UV below: only because this returned
        val signature = try {
            unlocked.update(WebAuthnWire.signedData(authenticatorData, clientData))
            unlocked.sign()
        } catch (e: GeneralSecurityException) {
            throw PasskeyException(PasskeyError.KEY_STORE, e)
        }
        val credential = WebAuthnWire.assertionCredential(
            chosen.credentialId,
            clientData,
            authenticatorData,
            signature,
            chosen.userHandle,
        )
        return Assertion(credential, chosen)
    }

    /**
     * The hub's keys the options list (all of them when `allowCredentials` is empty), those of them made for the
     * hub's origin that can still sign ([Selection.usable]), and those that are lost.
     */
    private fun selection(request: WebAuthnWire.AssertionRequest): Selection {
        val allowed = request.allowedCredentialIds
        val listed = store.keys(relyingParty.id).filter { key ->
            key.rpId == relyingParty.id && (allowed.isEmpty() || allowed.any { key.hasCredentialId(it) })
        }
        if (listed.isEmpty()) throw PasskeyException(PasskeyError.NO_KEY_FOR_THIS_SERVER)
        val own = listed.filter { it.origin == relyingParty.origin }
        if (own.isEmpty()) throw PasskeyException(PasskeyError.ORIGIN_MISMATCH)
        val (lost, usable) = own.partition { store.isLost(it) }
        if (usable.isEmpty()) throw PasskeyException(PasskeyError.KEY_LOST)
        return Selection(listed, usable, lost)
    }

    private class Selection(val listed: List<AppKey>, val usable: List<AppKey>, val lost: List<AppKey>)

    companion object {
        /**
         * Every key the store holds, for every hub (pending and lost ones included), newest first: the welcome
         * screen's «Your hubs» are the distinct origins of these. Reads the store only: no prompt.
         */
        fun allKeys(store: AppKeyStore): List<AppKey> = store.allKeys().sortedWith { lhs, rhs ->
            if (lhs.createdAt != rhs.createdAt) {
                rhs.createdAt.compareTo(lhs.createdAt)
            } else {
                compareUnsigned(lhs.credentialId, rhs.credentialId)
            }
        }

        /**
         * One key per user handle: the newest (a pending key is newer than the key it may replace; on a tie the
         * pending one, then the lower credential id). Sorted by the person's name, then user handle.
         */
        fun newestPerPerson(keys: List<AppKey>): List<AppKey> =
            keys.groupBy { WebAuthnWire.base64Url(it.userHandle) }.values
                .map { group -> group.reduce { best, next -> if (isNewer(next, best)) next else best } }
                .sortedWith { lhs, rhs ->
                    if (lhs.userName != rhs.userName) {
                        lhs.userName.compareTo(rhs.userName)
                    } else {
                        compareUnsigned(lhs.userHandle, rhs.userHandle)
                    }
                }

        private fun isNewer(lhs: AppKey, than: AppKey): Boolean {
            if (lhs.createdAt != than.createdAt) return lhs.createdAt > than.createdAt
            if (lhs.isPending != than.isPending) return lhs.isPending
            return compareUnsigned(lhs.credentialId, than.credentialId) < 0
        }

        /** Byte strings compared byte by byte as unsigned values, a shorter prefix first (`lexicographicallyPrecedes`). */
        private fun compareUnsigned(lhs: ByteArray, rhs: ByteArray): Int {
            for (i in 0 until minOf(lhs.size, rhs.size)) {
                val difference = (lhs[i].toInt() and 0xFF) - (rhs[i].toInt() and 0xFF)
                if (difference != 0) return difference
            }
            return lhs.size - rhs.size
        }
    }
}

package familyhub.app.model

import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Asks which person signs in when this device holds keys of several people for one hub; null: cancelled
 * (`AccountChooser` of `fh:ios/FamilyHub/Model/Ceremonies.swift`).
 */
typealias AccountChooser = suspend (List<AppKey>) -> AppKey?

/**
 * The glue between a hub's auth routes and the device owner's prompt (IA O4–O8, G5): begin, the ceremony, finish, and
 * the app key's pending state settled by the finish's outcome (`fh:ios/FamilyHub/Model/SignInCoordinator.swift`,
 * family-hub v1.11.0; `gk:docs/NATIVE.md` v0.9.0, "Registration").
 *
 * Errors pass through as they come: [PasskeyException] from the ceremony (nothing was sent), [HubError] from the hub.
 *
 * A new key is pending until the hub's answer. A finish that succeeded keeps it ([AppAuthenticator.commit], which drops
 * the person's older keys for the hub). A refused registration (a 4xx answer to `register/finish`: the hub did not take
 * it) deletes it ([AppAuthenticator.discard]). A sign-in deletes it only on `invalid` ([isUnknownKey]). No answer, a 5xx or a malformed answer leave it pending, and the next sign-in
 * prefers it.
 *
 * Unlike iOS, which deletes a pending key on any 4xx of `login/finish`: a `429`, `access_ended` or `not_found` there says
 * nothing about the key. The hub may hold it: a recovery the hub took, whose answer never arrived, left the pending key
 * the only one the hub knows. Deleting it on a `429` would lock this device out.
 *
 * The key work (the ceremony, commit, discard) runs in the given `keys` context ([AppEnvironment.keyContext]); the hub's
 * calls run where the caller is.
 */
object SignInCoordinator {
    /**
     * Redeems a one-time link (an invite, a device link, a recovery link): `register/begin` with the token, the
     * ceremony (the owner's prompt first), `register/finish` with the header transport. The client keeps the session.
     */
    suspend fun register(
        api: HubApi,
        authenticator: AppAuthenticator,
        token: String,
        name: String?,
        accountName: String?,
        reason: String,
        keys: CoroutineContext = EmptyCoroutineContext,
    ): SignedIn {
        val options = api.registerBegin(token, name, accountName)
        val registration = withContext(keys) { authenticator.register(options, reason) }
        return finish(authenticator, registration.key, keys, ::isRefusal) { api.registerFinish(registration.credential) }
    }

    /**
     * Redeems the device link app connect made ([grant]): `register/begin`, a key **without a prompt**,
     * `register/finish`. This is the one registration that skips the owner's prompt, and only the exchange's answer
     * reaches it.
     */
    suspend fun register(
        api: HubApi,
        authenticator: AppAuthenticator,
        grant: AppConnectToken,
        keys: CoroutineContext = EmptyCoroutineContext,
    ): SignedIn {
        val options = api.registerBegin(grant.token, name = null, accountName = null)
        val registration = withContext(keys) { authenticator.register(options, grant) }
        return finish(authenticator, registration.key, keys, ::isRefusal) { api.registerFinish(registration.credential) }
    }

    /**
     * Signs in (O7, and the one-prompt sign-in again of G5): `login/begin` (discoverable), the ceremony, `login/finish`.
     * When the hub refuses a pending key with `invalid` (its registration's answer was lost and the hub never took it),
     * the key is discarded and the sign-in runs once more with the older key.
     *
     * Keys of several people for the hub: [chooser] asks which person, before the prompt
     * (`AppKeyCeremony.assert` of `fh:ios/FamilyHub/Model/Ceremonies.swift`).
     */
    suspend fun signIn(
        api: HubApi,
        authenticator: AppAuthenticator,
        reason: String,
        keys: CoroutineContext = EmptyCoroutineContext,
        chooser: AccountChooser = { null },
    ): SignedIn {
        var retried = false
        while (true) {
            val options = api.loginBegin()
            val assertion = assert(authenticator, options, reason, keys, chooser)
            try {
                return finish(authenticator, assertion.key, keys, ::isUnknownKey) { api.loginFinish(assertion.credential) }
            } catch (e: HubError) {
                if (e.code != HubErrorCode.Invalid || !assertion.key.isPending || retried) throw e
                retried = true
            }
        }
    }

    /**
     * Steps up (G7): `stepup/begin` (its `allowCredentials` lists the person's keys), the ceremony, `stepup/finish`
     * (`gk:docs/NATIVE.md` v0.9.0, "What a native client must handle"). The session and its token stay.
     *
     * A step-up never deletes a key: its options list only keys the hub holds, so a refusal says nothing about the key.
     * A pending key the hub listed is one it took, and the finish's success keeps it.
     */
    suspend fun stepUp(
        api: HubApi,
        authenticator: AppAuthenticator,
        reason: String,
        keys: CoroutineContext = EmptyCoroutineContext,
        chooser: AccountChooser = { null },
    ) {
        val options = api.stepUpBegin()
        val assertion = assert(authenticator, options, reason, keys, chooser)
        finish(authenticator, assertion.key, keys, refused = { false }) { api.stepUpFinish(assertion.credential) }
    }

    /** Whether a finish may have reached the hub, for [addKey]: set by the caller's `send` around its call. */
    class FinishAttempt {
        @Volatile
        var mayHaveReachedHub = false
    }

    /**
     * Adds a passkey to the signed-in person (`me/passkeys/begin`'s [options]): the ceremony (the owner's prompt first),
     * then [send] with the credential, which calls `me/passkeys/finish` and tells [FinishAttempt] when a call may have
     * reached the hub. The new key is pending until the hub answers: a success keeps it, a refusal (a 4xx) deletes it,
     * and a finish that was dropped before the hub could have taken it (a cancelled step-up) deletes it too. Anything
     * else (no answer, a 5xx, a malformed answer) leaves it pending, as at a registration.
     */
    suspend fun <T> addKey(
        authenticator: AppAuthenticator,
        options: WebAuthnOptions,
        reason: String,
        keys: CoroutineContext = EmptyCoroutineContext,
        send: suspend (credential: ByteArray, attempt: FinishAttempt) -> T,
    ): T {
        val registration = withContext(keys) { authenticator.register(options, reason) }
        val attempt = FinishAttempt()
        try {
            return finish(authenticator, registration.key, keys, ::isRefusal) { send(registration.credential, attempt) }
        } catch (e: ActionDroppedException) {
            if (!attempt.mayHaveReachedHub) withContext(NonCancellable + keys) { settle(authenticator, registration.key, accepted = false) }
            throw e
        }
    }

    /**
     * The assertion of [options]. Keys of several people that fit ([PasskeyError.ACCOUNT_CHOICE_REQUIRED]): [chooser]
     * picks one of them, on the caller's thread and before the prompt; no choice is [PasskeyError.CANCELLED].
     */
    private suspend fun assert(
        authenticator: AppAuthenticator,
        options: WebAuthnOptions,
        reason: String,
        keys: CoroutineContext,
        chooser: AccountChooser,
    ): AppAuthenticator.Assertion {
        try {
            return withContext(keys) { authenticator.assert(options, key = null, reason = reason) }
        } catch (e: PasskeyException) {
            if (e.error != PasskeyError.ACCOUNT_CHOICE_REQUIRED) throw e
        }
        val candidates = withContext(keys) { authenticator.signInCandidates(options) }
        val key = chooser(candidates) ?: throw PasskeyException(PasskeyError.CANCELLED)
        return withContext(keys) { authenticator.assert(options, key = key, reason = reason) }
    }

    /** Runs a finish and settles the key by its outcome: kept on success, deleted when [refused] says the hub refused it. */
    private suspend fun <T> finish(
        authenticator: AppAuthenticator,
        key: AppKey,
        keys: CoroutineContext,
        refused: (HubError) -> Boolean,
        call: suspend () -> T,
    ): T {
        val value = try {
            call()
        } catch (e: HubError) {
            if (refused(e)) withContext(keys) { settle(authenticator, key, accepted = false) }
            throw e
        }
        withContext(keys) { settle(authenticator, key, accepted = true) }
        return value
    }

    /** A key that is not pending is left as it is; a store that refuses does not undo the sign-in (Swift's `try?`). */
    private fun settle(authenticator: AppAuthenticator, key: AppKey, accepted: Boolean) {
        if (!key.isPending) return
        try {
            if (accepted) authenticator.commit(key) else authenticator.discard(key)
        } catch (_: PasskeyException) {
        }
    }

    /**
     * The hub answered and did not take the credential: a 4xx. Connectivity, a 5xx and a malformed answer are not
     * refusals: the hub may have taken it.
     */
    fun isRefusal(error: HubError): Boolean = error.status in 400..499

    /**
     * Whether a `login/finish` answer deletes the pending key: only `invalid`. `gk:docs/NATIVE.md` v0.9.0 ("Errors") does
     * not say which code a credential the hub does not hold gets; `invalid` is the one iOS expects for it
     * (`SignInCoordinator.swift`) and its client action for a ceremony is "start it again". The contract also answers
     * `invalid` for a bad `session_transport`, a client bug; then the key is deleted too. Every other answer keeps it.
     */
    fun isUnknownKey(error: HubError): Boolean = error.code == HubErrorCode.Invalid
}

package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.WebAuthnOptions
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.time.Instant

/**
 * The app authenticator with software keys: registration, the pending, commit and discard rule, assertion, lost keys.
 * Ported from `fh:ios/HubKit/Tests/HubKitTests/Auth/AppAuthenticatorTests.swift` (family-hub v1.11.0); the relying
 * party's cases are in [WebAuthnWireTest]. The lost-key cases are Android's own.
 */
class AppAuthenticatorTest {
    private val bella = "per_bella33333333333".encodeToByteArray()
    private val siblingOrigin = HubOrigin.parse("https://app.hub.example.org")!!

    private fun authenticator(
        store: AppKeyStore,
        verifier: UserVerifier = AuthTestVerifier(),
        clock: AuthTestClock = AuthTestClock(),
        relyingParty: RelyingParty = AuthTestVector.relyingParty,
    ) = AppAuthenticator(relyingParty, store, verifier, now = clock::now)

    private fun otherHub(store: AppKeyStore, log: AuthTestLog? = null) = AppAuthenticator(
        RelyingParty.of("other.example", HubOrigin.parse("https://other.example")!!),
        store,
        AuthTestVerifier(log = log),
    )

    private fun sibling(store: AppKeyStore) =
        authenticator(store, relyingParty = RelyingParty.of(AuthTestVector.RP_ID, siblingOrigin))

    private fun options(user: ByteArray = AuthTestVector.userHandle, name: String = "Alice", exclude: List<ByteArray> = emptyList()) =
        AuthTestVector.creationOptions(user = user, name = name, exclude = exclude)

    private fun ids(keys: List<AppKey>): Set<String> = keys.map { WebAuthnWire.base64Url(it.credentialId) }.toSet()

    private fun id(key: AppKey): String = WebAuthnWire.base64Url(key.credentialId)

    private fun assertFails(expected: PasskeyError, what: String = expected.name, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("$what: no error")
        } catch (e: PasskeyException) {
            assertEquals(what, expected, e.error)
        }
    }

    /** Checks an assertion credential's signature with [publicKey] and returns its response. */
    private fun verifiedResponse(assertion: AppAuthenticator.Assertion, publicKey: ECPublicKey): JsonObject {
        val credential = credentialObject(assertion.credential)
        val response = credential.getValue("response").jsonObject
        val signed = response.bytes("authenticatorData") + AuthTestVector.sha256(response.bytes("clientDataJSON"))
        val valid = Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(signed)
            verify(response.bytes("signature"))
        }
        assertTrue("the signature verifies", valid)
        assertEquals(id(assertion.key), credential.getValue("id").jsonPrimitive.content)
        return response
    }

    // Registration

    @Test
    fun registrationAsksFirstThenKeepsAPendingKey() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val verifier = AuthTestVerifier(log = log)
        val registration = authenticator(store, verifier).register(options(), "Connect this phone")

        assertEquals(listOf("Connect this phone"), verifier.reasons)
        assertEquals(listOf("verify", "create"), log.all)
        val key = registration.key
        assertEquals(listOf(key), store.keys(AuthTestVector.RP_ID))
        assertTrue(key.isPending)
        assertEquals(AuthTestVector.RP_ID, key.rpId)
        assertEquals(AuthTestVector.ORIGIN, key.origin.string)
        assertArrayEquals(AuthTestVector.userHandle, key.userHandle)
        assertEquals("Alice", key.userName)
        assertEquals("Alice", key.userDisplayName)
        // The credential id is the hash of the kept key's public key, and the credential carries it.
        assertArrayEquals(WebAuthnWire.credentialId(store.publicKey(key)), key.credentialId)
        assertEquals(id(key), credentialObject(registration.credential).getValue("id").jsonPrimitive.content)
    }

    @Test
    fun registrationRefusesBeforeAsking() {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        assertFails(PasskeyError.WRONG_RELYING_PARTY) {
            authenticator.register(AuthTestVector.creationOptions(rpId = "evil.example"), "Connect")
        }
        assertFails(PasskeyError.INVALID_OPTIONS) {
            authenticator.register(WebAuthnOptions("<html>".encodeToByteArray()), "Connect")
        }
        assertEquals("nobody asked, nothing kept", emptyList<String>(), log.all)
    }

    @Test
    fun anExcludedKeyWeHoldMeansAlreadyConnected() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val log = AuthTestLog()
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val first = authenticator.register(options(), "Connect")
        authenticator.commit(first.key)

        val other = ByteArray(32) { 7 }
        assertFails(PasskeyError.ALREADY_REGISTERED) {
            authenticator.register(options(exclude = listOf(other, first.key.credentialId)), "Connect")
        }
        assertEquals("asked only for the first registration", listOf("verify"), log.all)
        assertEquals(1, store.keys(AuthTestVector.RP_ID).size)

        // Excluded ids that are not ours do not stop a registration.
        val second = authenticator.register(options(user = bella, name = "Bella", exclude = listOf(other)), "Connect")
        assertArrayEquals(bella, second.key.userHandle)
    }

    @Test
    fun aFailedGateKeepsNothing() {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val failures = listOf(
            PasskeyError.CANCELLED,
            PasskeyError.USER_VERIFICATION_FAILED,
            PasskeyError.NO_SCREEN_LOCK,
            PasskeyError.USER_VERIFICATION_UNAVAILABLE,
        )
        for (failure in failures) {
            val authenticator = authenticator(store, AuthTestVerifier(failure, log))
            assertFails(failure) { authenticator.register(options(), "Connect") }
        }
        assertEquals(List(failures.size) { "verify" }, log.all)
        assertTrue(store.keys(AuthTestVector.RP_ID).isEmpty())
    }

    // The key-replacement rule (`SignInCoordinator.swift:9-11,57-75`)

    @Test
    fun aNewKeyForThePersonReplacesTheOldOneOnlyOnCommit() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val clock = AuthTestClock()
        val authenticator = authenticator(store, clock = clock)
        val old = authenticator.register(options(), "Connect")
        authenticator.commit(old.key)
        clock.advance(60)

        // A recovery: the hub excludes nothing, so a new key is made next to the old one, pending.
        val new = authenticator.register(options(), "Restore access")
        var kept = store.keys(AuthTestVector.RP_ID)
        assertEquals(2, kept.size)
        assertFalse(kept.single { it.hasCredentialId(old.key.credentialId) }.isPending)
        assertTrue(kept.single { it.hasCredentialId(new.key.credentialId) }.isPending)

        // Until then sign-in prefers the newer key.
        val candidates = authenticator.signInCandidates(AuthTestVector.requestOptions())
        assertEquals(setOf(id(new.key)), ids(candidates))

        authenticator.commit(new.key)
        kept = store.keys(AuthTestVector.RP_ID)
        assertEquals(setOf(id(new.key)), ids(kept))
        assertFalse(kept.single().isPending)
    }

    @Test
    fun discardDeletesTheNewKeyAndKeepsTheOld() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val clock = AuthTestClock()
        val authenticator = authenticator(store, clock = clock)
        val old = authenticator.register(options(), "Connect")
        authenticator.commit(old.key)
        clock.advance(60)
        val new = authenticator.register(options(), "Connect")

        authenticator.discard(new.key)

        val kept = store.keys(AuthTestVector.RP_ID)
        assertEquals(setOf(id(old.key)), ids(kept))
        assertFalse(kept.single().isPending)
        val assertion = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        assertEquals(id(old.key), id(assertion.key))
    }

    @Test
    fun commitKeepsOtherPeoplesKeys() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val authenticator = authenticator(store)
        val alice = authenticator.register(options(), "Connect")
        val bellaKey = authenticator.register(options(user = bella, name = "Bella"), "Connect")
        authenticator.commit(alice.key)
        authenticator.commit(bellaKey.key)
        assertEquals(setOf(id(alice.key), id(bellaKey.key)), ids(store.keys(AuthTestVector.RP_ID)))
        assertTrue(store.keys(AuthTestVector.RP_ID).none { it.isPending })
    }

    @Test
    fun commitDeletesOnlyKeysOfItsOwnOrigin() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val real = authenticator(store)
        val first = real.register(options(), "Connect")
        real.commit(first.key)

        // Another origin under the same RP ID, with the same user handle in its options.
        val sibling = sibling(store)
        val other = sibling.register(options(), "Connect")
        sibling.commit(other.key)
        assertEquals("both origins keep their key", setOf(id(first.key), id(other.key)), ids(store.keys(AuthTestVector.RP_ID)))

        // The replacement rule still works inside one origin.
        val again = real.register(options(), "Connect")
        real.commit(again.key)
        assertEquals(setOf(id(again.key), id(other.key)), ids(store.keys(AuthTestVector.RP_ID)))

        // Neither authenticator can commit or discard the other origin's key.
        assertFails(PasskeyError.UNKNOWN_KEY) { real.commit(other.key) }
        assertFails(PasskeyError.UNKNOWN_KEY) { sibling.discard(again.key) }
    }

    @Test
    fun anExcludedKeyOfAnotherOriginDoesNotMeanAlreadyConnected() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val real = authenticator(store)
        val first = real.register(options(), "Connect")
        real.commit(first.key)
        val other = sibling(store).register(options(exclude = listOf(first.key.credentialId)), "Connect")
        assertNotEquals(id(first.key), id(other.key))
    }

    @Test
    fun commitAndDiscardRefuseKeysTheyDoNotHold() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val authenticator = authenticator(store)
        val registration = authenticator.register(options(), "Connect")
        authenticator.commit(registration.key)
        authenticator.commit(registration.key) // again: nothing changes

        assertFails(PasskeyError.KEY_NOT_PENDING) { authenticator.discard(registration.key) }
        val stranger = AppKey(
            ByteArray(32) { 1 }, AuthTestVector.RP_ID, registration.key.origin, bella, "Bella", "Bella",
            Instant.now(), isPending = true,
        )
        assertFails(PasskeyError.UNKNOWN_KEY) { authenticator.commit(stranger) }
        assertFails(PasskeyError.UNKNOWN_KEY) { authenticator.discard(stranger) }

        // A key of another hub is never touched through this one.
        val otherHub = otherHub(store)
        assertFails(PasskeyError.UNKNOWN_KEY) { otherHub.commit(registration.key) }
        assertFails(PasskeyError.UNKNOWN_KEY) { otherHub.discard(registration.key) }
        assertEquals(1, store.keys(AuthTestVector.RP_ID).size)
    }

    // Assertion

    @Test
    fun aDiscoverableSignInAsksThenSigns() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val verifier = AuthTestVerifier(log = log)
        val authenticator = authenticator(store, verifier)
        val registration = authenticator.register(options(), "Connect")
        authenticator.commit(registration.key)
        val publicKey = store.inner.publicKey(registration.key)

        for (options in listOf(AuthTestVector.requestOptions(), AuthTestVector.requestOptions(rpId = null))) {
            val assertion = authenticator.assert(options, reason = "Sign in to the hub")
            val response = verifiedResponse(assertion, publicKey)
            assertEquals(WebAuthnWire.base64Url(AuthTestVector.userHandle), response.getValue("userHandle").jsonPrimitive.content)
            assertEquals(0x05.toByte(), response.bytes("authenticatorData")[32])
            assertTrue(isCanonicalDer(response.bytes("signature")))
        }
        assertEquals(listOf("Connect", "Sign in to the hub", "Sign in to the hub"), verifier.reasons)
        // The signature is taken from the store before the prompt: the prompt authorizes that very object.
        assertEquals(
            listOf("verify", "create", "update", "signature", "verify-sign", "signature", "verify-sign"),
            log.all,
        )
    }

    @Test
    fun aStepUpSignsOnlyWithAListedKey() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val log = AuthTestLog()
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val alice = authenticator.register(options(), "Connect")
        val bellaKey = authenticator.register(options(user = bella, name = "Bella"), "Connect")
        authenticator.commit(alice.key)
        authenticator.commit(bellaKey.key)
        val other = ByteArray(32) { 9 }

        // Bella's passkeys are listed: her key signs, nobody is asked to choose.
        val listed = AuthTestVector.requestOptions(allow = listOf(other, bellaKey.key.credentialId))
        val assertion = authenticator.assert(listed, reason = "Confirm it is you")
        assertEquals(id(bellaKey.key), id(assertion.key))
        val response = verifiedResponse(assertion, store.publicKey(bellaKey.key))
        assertEquals(WebAuthnWire.base64Url(bella), response.getValue("userHandle").jsonPrimitive.content)

        // None of ours listed: no key of this server, and nobody is asked.
        val before = log.all.size
        val unlisted = AuthTestVector.requestOptions(allow = listOf(other))
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) { authenticator.assert(unlisted, reason = "Confirm it is you") }
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) { authenticator.signInCandidates(unlisted) }
        // A key passed by hand that the options do not list is refused the same way.
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) {
            authenticator.assert(listed, key = alice.key, reason = "Confirm it is you")
        }
        assertEquals(before, log.all.size)
    }

    @Test
    fun severalPeopleMeansTheCallerChooses() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val log = AuthTestLog()
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val bellaKey = authenticator.register(options(user = bella, name = "Bella"), "Connect")
        val alice = authenticator.register(options(), "Connect")
        authenticator.commit(alice.key)
        authenticator.commit(bellaKey.key)

        val asked = log.all.size
        val candidates = authenticator.signInCandidates(AuthTestVector.requestOptions())
        assertEquals(listOf("Alice", "Bella"), candidates.map { it.userName })
        assertFails(PasskeyError.ACCOUNT_CHOICE_REQUIRED) {
            authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        }
        assertEquals("nobody asked before the choice", asked, log.all.size)

        val assertion = authenticator.assert(AuthTestVector.requestOptions(), key = candidates[1], reason = "Sign in")
        assertArrayEquals(bella, assertion.key.userHandle)
        verifiedResponse(assertion, store.publicKey(bellaKey.key))
    }

    @Test
    fun noKeyOfThisServerAsksNobody() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) {
            authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        }

        // A key of another hub is not this hub's.
        val otherHub = otherHub(store, log)
        val registration = otherHub.register(AuthTestVector.creationOptions(rpId = "other.example"), "Connect")
        otherHub.commit(registration.key)
        val asked = log.all.count { it.startsWith("verify") }
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) {
            authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        }
        assertFails(PasskeyError.NO_KEY_FOR_THIS_SERVER) {
            authenticator.assert(AuthTestVector.requestOptions(), key = registration.key, reason = "Sign in")
        }
        assertEquals(asked, log.all.count { it.startsWith("verify") })
        assertFalse(log.all.contains("signature"))
    }

    @Test
    fun aKeyMadeForAnotherOriginNeverSigns() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val registration = authenticator.register(options(), "Connect")
        authenticator.commit(registration.key)

        // The same RP ID served from another origin (a subdomain): the key is not used there.
        val elsewhere = AppAuthenticator(
            RelyingParty.of(AuthTestVector.RP_ID, siblingOrigin),
            store,
            AuthTestVerifier(log = log),
        )
        val asked = log.all
        assertFails(PasskeyError.ORIGIN_MISMATCH) { elsewhere.assert(AuthTestVector.requestOptions(), reason = "Sign in") }
        assertFails(PasskeyError.ORIGIN_MISMATCH) {
            elsewhere.assert(AuthTestVector.requestOptions(), key = registration.key, reason = "Sign in")
        }
        val listed = AuthTestVector.requestOptions(allow = listOf(registration.key.credentialId))
        assertFails(PasskeyError.ORIGIN_MISMATCH) { elsewhere.assert(listed, reason = "Sign in") }
        assertFails(PasskeyError.ORIGIN_MISMATCH) { elsewhere.signInCandidates(listed) }
        assertEquals("nobody asked, nothing signed", asked, log.all)

        // Its own origin still signs.
        val assertion = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        assertEquals(id(registration.key), id(assertion.key))
    }

    @Test
    fun optionsForAnotherRpIdAreRefused() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        authenticator.commit(authenticator.register(options(), "Connect").key)
        val asked = log.all
        for (rpId in listOf("evil.example", "example.org", "app.hub.example.org", "HUB.EXAMPLE.ORG", "")) {
            assertFails(PasskeyError.WRONG_RELYING_PARTY, rpId) {
                authenticator.assert(AuthTestVector.requestOptions(rpId = rpId), reason = "Sign in")
            }
        }
        assertFails(PasskeyError.INVALID_OPTIONS) {
            authenticator.assert(AuthTestVector.requestOptions(challenge = "short"), reason = "Sign in")
        }
        assertEquals(asked, log.all)
    }

    @Test
    fun aFailedGateSignsNothing() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val registration = authenticator(store).register(options(), "Connect")
        authenticator(store).commit(registration.key)
        val before = log.all.size
        val refusing = authenticator(store, AuthTestVerifier(PasskeyError.CANCELLED, log))
        assertFails(PasskeyError.CANCELLED) { refusing.assert(AuthTestVector.requestOptions(), reason = "Sign in") }
        // The signature was taken for the prompt and never used: the prompt said no.
        assertEquals(listOf("signature", "verify-sign"), log.all.drop(before))
    }

    @Test
    fun aKeyThatDoesNotMatchItsCredentialIdNeverSigns() {
        val store = InMemoryAppKeyStore()
        runBlocking { authenticator(store).let { it.commit(it.register(options(), "Connect").key) } }
        // A store whose private key is not the one the record's credential id names.
        val log = AuthTestLog()
        val corrupt = object : AppKeyStore by store {
            override fun publicKey(key: AppKey): ECPublicKey = InMemoryAppKeyStore.randomP256().public as ECPublicKey

            override fun signature(key: AppKey): Signature {
                log.append("signature")
                return store.signature(key)
            }
        }
        val authenticator = authenticator(corrupt, AuthTestVerifier(log = log))
        assertFails(PasskeyError.CORRUPT_KEY) { authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in") }
        assertEquals("nobody asked, nothing signed", emptyList<String>(), log.all)
    }

    // A pending key at sign-in

    @Test
    fun aSignInWithAPendingKeyCanCommitIt() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val clock = AuthTestClock()
        val authenticator = authenticator(store, clock = clock)
        val old = authenticator.register(options(), "Connect")
        authenticator.commit(old.key)
        clock.advance(60)
        val new = authenticator.register(options(), "Restore access")

        // The finish's answer was lost: neither commit nor discard. The next sign-in uses the newer key.
        val assertion = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        assertEquals(id(new.key), id(assertion.key))
        assertTrue(assertion.key.isPending)

        // The hub took it: commit, and the old key goes.
        authenticator.commit(assertion.key)
        assertEquals(setOf(id(new.key)), ids(store.keys(AuthTestVector.RP_ID)))
    }

    @Test
    fun aRefusedPendingKeyIsDiscardedAndTheOldOneSignsAgain() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val clock = AuthTestClock()
        val authenticator = authenticator(store, clock = clock)
        val old = authenticator.register(options(), "Connect")
        authenticator.commit(old.key)
        clock.advance(60)
        authenticator.register(options(), "Connect")

        val first = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        authenticator.discard(first.key) // the hub answered `invalid`
        val second = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        assertEquals(id(old.key), id(second.key))
        assertFalse(second.key.isPending)
    }

    // A lost key (Android's own)

    @Test
    fun aLostKeyAsksNobodyAndSaysSo() = runBlocking<Unit> {
        val log = AuthTestLog()
        val store = AuthTestKeyStore(log = log)
        val authenticator = authenticator(store, AuthTestVerifier(log = log))
        val registration = authenticator.register(options(), "Connect")
        authenticator.commit(registration.key)
        store.lose(registration.key)

        val before = log.all
        assertFails(PasskeyError.KEY_LOST) { authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in") }
        assertFails(PasskeyError.KEY_LOST) {
            authenticator.assert(AuthTestVector.requestOptions(), key = registration.key, reason = "Sign in")
        }
        assertFails(PasskeyError.KEY_LOST) { authenticator.signInCandidates(AuthTestVector.requestOptions()) }
        assertEquals("nobody asked, nothing signed", before, log.all)
        // The record stays, so the hub is still listed: the app says the key is lost rather than forgetting the hub.
        assertEquals(setOf(id(registration.key)), ids(AppAuthenticator.allKeys(store)))
    }

    @Test
    fun aDeviceLinkReplacesALostKey() = runBlocking<Unit> {
        val store = AuthTestKeyStore()
        val clock = AuthTestClock()
        val authenticator = authenticator(store, clock = clock)
        val lost = authenticator.register(options(), "Connect")
        authenticator.commit(lost.key)
        store.lose(lost.key)
        clock.advance(60)

        // The hub still knows the lost key and lists it: that is not "already connected".
        val again = authenticator.register(options(exclude = listOf(lost.key.credentialId)), "Connect")
        authenticator.commit(again.key)
        assertEquals(setOf(id(again.key)), ids(store.keys(AuthTestVector.RP_ID)))
        val assertion = authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in")
        assertEquals(id(again.key), id(assertion.key))
    }

    @Test
    fun anotherPersonsUsableKeyStillSignsNextToALostOne() = runBlocking<Unit> {
        val store = AuthTestKeyStore()
        val authenticator = authenticator(store)
        val alice = authenticator.register(options(), "Connect")
        val bellaKey = authenticator.register(options(user = bella, name = "Bella"), "Connect")
        authenticator.commit(alice.key)
        authenticator.commit(bellaKey.key)
        store.lose(alice.key)

        assertEquals(listOf("Bella"), authenticator.signInCandidates(AuthTestVector.requestOptions()).map { it.userName })
        assertEquals(id(bellaKey.key), id(authenticator.assert(AuthTestVector.requestOptions(), reason = "Sign in").key))
        assertFails(PasskeyError.KEY_LOST) {
            authenticator.assert(AuthTestVector.requestOptions(), key = alice.key, reason = "Sign in")
        }
    }

    // Listing and forgetting

    @Test
    fun theKeysOfEveryHubAreListedNewestFirst() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val clock = AuthTestClock()
        assertTrue(AppAuthenticator.allKeys(store).isEmpty())
        val authenticator = authenticator(store, clock = clock)
        val first = authenticator.register(options(), "Connect")
        authenticator.commit(first.key)
        clock.advance(60)
        val other = AppAuthenticator(
            RelyingParty.of("other.example", HubOrigin.parse("https://other.example")!!),
            store,
            AuthTestVerifier(),
            now = clock::now,
        )
        val second = other.register(AuthTestVector.creationOptions(rpId = "other.example"), "Connect")

        val listed = AppAuthenticator.allKeys(store)
        assertEquals(listOf(id(second.key), id(first.key)), listed.map { id(it) })
        assertEquals(listOf("https://other.example", AuthTestVector.ORIGIN), listed.map { it.origin.string })
        assertTrue("pending ones are listed", listed.first().isPending)
    }

    @Test
    fun forgettingAHubKeepsTheOthers() = runBlocking<Unit> {
        val store = InMemoryAppKeyStore()
        val authenticator = authenticator(store)
        authenticator.commit(authenticator.register(options(), "Connect").key)
        authenticator.register(options(), "Connect") // a pending replacement
        val kept = otherHub(store).register(AuthTestVector.creationOptions(rpId = "other.example"), "Connect")
        assertEquals(3, store.allKeys().size)

        authenticator.forgetKeys()
        assertEquals(setOf(id(kept.key)), ids(store.allKeys()))
        authenticator.forgetKeys() // idempotent
        assertEquals(1, store.allKeys().size)
    }

    companion object {
        /** An ECDSA signature in canonical DER (`isCanonicalDERSignature` in the iOS tests). */
        fun isCanonicalDer(der: ByteArray): Boolean {
            val bytes = der.map { it.toInt() and 0xFF }
            if (bytes.size < 8 || bytes[0] != 0x30 || bytes[1] >= 0x80 || bytes[1] != bytes.size - 2) return false
            var index = 2
            repeat(2) {
                if (index + 2 > bytes.size || bytes[index] != 0x02) return false
                val length = bytes[index + 1]
                val start = index + 2
                if (length !in 1..33 || start + length > bytes.size) return false
                if (bytes[start] and 0x80 != 0) return false
                if (length > 1 && bytes[start] == 0 && bytes[start + 1] and 0x80 == 0) return false
                index = start + length
            }
            return index == bytes.size
        }
    }
}

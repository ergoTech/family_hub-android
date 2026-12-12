package familyhub.hubkit.client

import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SessionToken
import familyhub.hubkit.testing.SoftwareSessionCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/**
 * The sessions in sealed files: the cases of `fh:ios/HubKit/Tests/HubKitTests/Client/SessionStoreTests.swift`
 * (family-hub v1.11.0), with the Keychain's item in place of a file, and the file's own.
 */
class SessionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val origin = HubOrigin.parse("https://hub.example.org")!!
    private val alice = "per_alice22222222222"

    private fun session(token: String = tokenA, person: String = alice, at: HubOrigin = origin) =
        StoredSession(at, person, "ses_phone22222222222", token, Instant.ofEpochSecond(1_800_000_000))

    private val dir by lazy { File(folder.root, "sessions") }
    private val cipher = SoftwareSessionCipher()
    private fun store(c: SessionCipher = cipher) = FileSessionStore(dir, c)

    private fun files(): List<File> = dir.listFiles()?.toList().orEmpty()

    // `anItemIsAGenericPasswordOfThisDeviceOnlyPerOriginAndPerson`

    @Test
    fun aFileIsSealedPerOriginAndPerson() {
        val store = store()
        store.save(session())

        val file = files().single()
        // Named by the SHA-256 of `<origin> <person id>`: neither shows in the name.
        assertEquals(store.file(origin, alice), file)
        assertTrue(file.name, file.name.matches(Regex("[0-9a-f]{64}\\.session")))
        // The version byte, a 12-byte nonce, then the ciphertext and its 16-byte tag.
        val bytes = file.readBytes()
        assertEquals(1, bytes[0].toInt())
        assertEquals(1 + 12 + StoredSessionJson.encode(session()).size + 16, bytes.size)

        assertEquals(session(), store.session(origin, alice))
        assertNull(store.session(origin, "per_bob"))
        assertNull(store.session(HubOrigin.parse("https://demo.example.net")!!, alice))
        // A new store on the same directory and key reads it: the file is the session, not the object.
        assertEquals(session(), FileSessionStore(dir, cipher).session(origin, alice))
    }

    @Test
    fun theFileDoesNotHoldTheTokenInTheClear() {
        store().save(session())
        val bytes = files().single().readBytes()
        assertFalse(contains(bytes, tokenA.encodeToByteArray()))
        assertFalse(contains(bytes, "per_alice".encodeToByteArray()))
        assertFalse(contains(bytes, "hub.example.org".encodeToByteArray()))

        // The search itself works: a cipher that does not encrypt leaves the token for it to find.
        val clear = object : SessionCipher {
            override fun seal(plaintext: ByteArray, aad: ByteArray) =
                SessionCipher.Sealed(ByteArray(12), plaintext.copyOf() + ByteArray(16))

            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray) =
                sealed.ciphertext.copyOfRange(0, sealed.ciphertext.size - 16)
        }
        val other = File(folder.root, "clear")
        FileSessionStore(other, clear).save(session())
        assertTrue(contains(other.listFiles()!!.single().readBytes(), tokenA.encodeToByteArray()))
    }

    @Test
    fun everySaveHasANonceOfItsOwn() {
        val store = store()
        val nonces = (1..20).map {
            store.save(session())
            files().single().readBytes().copyOfRange(1, 13).toList()
        }
        assertEquals(nonces.size, nonces.toSet().size)
    }

    // `savingAgainReplacesAndDeleteRemoves`

    @Test
    fun savingAgainReplacesAndDeleteRemoves() {
        val store = store()
        store.save(session(tokenA))
        store.save(session(tokenB))
        assertEquals(1, files().size)
        assertEquals(tokenB, store.session(origin, alice)?.token)
        store.delete(origin, alice)
        store.delete(origin, alice) // no error when there is none
        assertEquals(emptyList<File>(), files())
    }

    @Test
    fun aSessionOfEachPersonAndHubIsItsOwnFile() {
        val store = store()
        val demo = HubOrigin.parse("https://demo.example.net:8443")!!
        store.save(session(tokenA))
        store.save(session(tokenB, person = "per_bob"))
        store.save(session(tokenA, at = demo))
        assertEquals(3, files().size)
        store.delete(origin, "per_bob")
        assertEquals(tokenA, store.session(origin, alice)?.token)
        assertEquals(tokenA, store.session(demo, alice)?.token)
        assertNull(store.session(origin, "per_bob"))
    }

    // `anUnreadableItemIsDropped`

    @Test
    fun anUnreadableFileIsDropped() {
        val store = store()
        val file = store.file(origin, "per_x")
        dir.mkdirs()
        file.writeBytes("garbage".encodeToByteArray())
        assertNull(store.session(origin, "per_x"))
        assertFalse(file.exists())
    }

    @Test
    fun aFileThatCanNeverBeReadIsDropped() {
        val cases: List<Pair<String, (File) -> Unit>> = listOf(
            "empty" to { f -> f.writeBytes(ByteArray(0)) },
            "cut short" to { f -> f.writeBytes(f.readBytes().copyOf(20)) },
            "another version" to { f -> f.writeBytes(f.readBytes().also { it[0] = 2 }) },
            "a byte of the ciphertext changed" to { f -> f.writeBytes(f.readBytes().also { it[20] = (it[20] + 1).toByte() }) },
            "a byte of the nonce changed" to { f -> f.writeBytes(f.readBytes().also { it[3] = (it[3] + 1).toByte() }) },
            "the tag cut off" to { f -> f.writeBytes(f.readBytes().let { it.copyOf(it.size - 16) }) },
            "the key changed" to { _ -> cipher.rotate() },
            "the key is gone" to { _ -> cipher.key = null },
            "Bob's file in Alice's place" to { f ->
                val bob = store().file(origin, "per_bob")
                store().save(session(tokenB, person = "per_bob"))
                bob.copyTo(f, overwrite = true)
                bob.delete()
            },
        )
        for ((name, damage) in cases) {
            dir.deleteRecursively()
            cipher.rotate()
            val store = store()
            store.save(session())
            val file = store.file(origin, alice)
            damage(file)
            assertNull(name, store.session(origin, alice))
            assertFalse(name, file.exists())
            // The person signs in again: a new session is kept and read as before.
            store.save(session(tokenB))
            assertEquals(name, tokenB, store.session(origin, alice)?.token)
        }
    }

    @Test
    fun aSealedFileThatIsNotThisSessionIsDropped() {
        val other = HubOrigin.parse("https://evil.example.net")!!
        val bodies = listOf(
            "not JSON" to "garbage",
            "an array" to "[]",
            "no token" to """{"origin":"${origin}","person_id":"$alice","session_id":"s","expires_at":"2027-01-15T08:00:00Z"}""",
            "a malformed token" to String(StoredSessionJson.encode(session(token = "short"))),
            "another person" to String(StoredSessionJson.encode(session(person = "per_bob"))),
            "another origin" to String(StoredSessionJson.encode(session(at = other))),
            "a bad time" to String(StoredSessionJson.encode(session())).replace("2027-01-15T08:00:00.000Z", "soon"),
        )
        for ((name, body) in bodies) {
            val store = store()
            val file = store.file(origin, alice)
            // Sealed with the right key and the right additional data, so only the content is wrong.
            val aad = byteArrayOf(1) + "${origin.string} $alice".encodeToByteArray()
            val sealed = cipher.seal(body.encodeToByteArray(), aad)
            dir.mkdirs()
            file.writeBytes(byteArrayOf(1) + sealed.nonce + sealed.ciphertext)
            assertNull(name, store.session(origin, alice))
            assertFalse(name, file.exists())
        }
    }

    @Test
    fun aFailureThatMayPassKeepsTheFile() {
        // The Keystore refuses the key while the device is locked (`setUnlockedDeviceRequired`): not the file's fault.
        store().save(session())
        val locked = object : SessionCipher by cipher {
            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray =
                throw java.security.InvalidKeyException("the device is locked")
        }
        try {
            store(locked).session(origin, alice)
            fail("a locked device's read must throw")
        } catch (_: java.security.InvalidKeyException) {
        }
        assertTrue(store().file(origin, alice).exists())
        assertEquals(session(), store().session(origin, alice))
    }

    @Test
    fun aClientReadsNoSessionWhileTheStoreCannotBeRead() {
        store().save(session())
        val locked = object : SessionCipher by cipher {
            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray =
                throw java.security.InvalidKeyException("the device is locked")
        }
        val client = HubClient(origin, "X-Family-Hub", testIdentity, store(locked), personId = alice)
        assertNull(client.currentSession())
        // And the session is still there once the device is unlocked.
        assertEquals(session(), store().session(origin, alice))
    }

    @Test
    fun noTemporaryFileStays() {
        val store = store()
        repeat(3) { store.save(session()) }
        assertEquals(listOf(store.file(origin, alice).name), files().map { it.name })
    }

    // `theSecretNeverPrints`

    @Test
    fun theSecretNeverPrints() {
        assertFalse(session().toString().contains(tokenA))
        val t = SessionToken(id = "ses_a", token = tokenA, kind = SessionKind.App, expiresAt = Instant.now(), idleTimeoutSeconds = 1)
        assertFalse(t.toString().contains(tokenA))
        assertFalse("$t".contains(tokenA))
    }

    // `tokenShape`

    @Test
    fun tokenShape() {
        assertTrue(SessionToken.isWellFormed(tokenA))
        assertFalse(SessionToken.isWellFormed(tokenA.dropLast(1)))
        assertFalse(SessionToken.isWellFormed(tokenA.dropLast(1) + "="))
        assertFalse(SessionToken.isWellFormed(tokenA.dropLast(1) + "é"))
    }

    @Test
    fun theJsonHasTheKeysOfTheKeychainItem() {
        val json = String(StoredSessionJson.encode(session()))
        assertEquals(
            """{"expires_at":"2027-01-15T08:00:00.000Z","origin":"https://hub.example.org",""" +
                """"person_id":"per_alice22222222222","session_id":"ses_phone22222222222","token":"$tokenA"}""",
            json,
        )
        assertEquals(session(), StoredSessionJson.decode(json.encodeToByteArray()))
    }

    // The in-memory store of tests and fakes.

    @Test
    fun theStoreInMemoryKeepsOnePerOriginAndPerson() {
        val store = InMemorySessionStore()
        store.save(session(tokenA))
        store.save(session(tokenB))
        store.save(session(tokenA, person = "per_bob"))
        assertEquals(2, store.all.size)
        assertEquals(tokenB, store.session(origin, alice)?.token)
        store.delete(origin, alice)
        assertNull(store.session(origin, alice))
        assertNotNull(store.session(origin, "per_bob"))
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { i ->
            needle.indices.all { haystack[i + it] == needle[it] }
        }
}

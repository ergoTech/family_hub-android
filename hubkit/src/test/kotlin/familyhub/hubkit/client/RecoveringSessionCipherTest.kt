package familyhub.hubkit.client

import familyhub.hubkit.testing.SoftwareSessionCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.InvalidKeyException
import java.time.Instant

/** A key that fails: broken while the device is unlocked, or only locked. The lock state is the test's. */
class RecoveringSessionCipherTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val origin = HubOrigin.parse("https://hub.example.org")!!
    private val alice = "per_alice22222222222"
    private fun session(token: String = tokenA) =
        StoredSession(origin, alice, "ses_phone22222222222", token, Instant.ofEpochSecond(1_800_000_000))

    /**
     * A key in a key store, in software. While [locked] every operation fails as the Android Keystore does for a key
     * that needs an unlocked device; while [broken] (a key the store still has, but that fails) or [invalidated] every
     * operation fails until [delete] makes way for a new key.
     */
    private class FakeKey : RecoveringSessionCipher.Key {
        val software = SoftwareSessionCipher()
        var locked = false
        var broken = false
        var invalidated = false
        var busy = false
        var deletes = 0

        /** The device's lock seen through `isDeviceLocked`; null follows [locked]. */
        var lockSeen: (() -> Boolean)? = null

        private fun check() {
            if (busy) throw TransientKeyException("busy")
            if (locked) throw InvalidKeyException("Keystore operation failed")
            if (invalidated) throw BrokenKeyException("invalidated")
            if (broken) throw InvalidKeyException("invalid key blob")
        }

        override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed {
            check()
            return software.seal(plaintext, aad)
        }

        override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray {
            check()
            return software.open(sealed, aad)
        }

        override fun delete() {
            deletes++
            broken = false
            invalidated = false
            software.key = null
        }
    }

    private val key = FakeKey()
    private val cipher = RecoveringSessionCipher(key) { key.lockSeen?.invoke() ?: key.locked }
    private val dir by lazy { File(folder.root, "sessions") }
    private val store by lazy { FileSessionStore(dir, cipher) }
    private val file get() = store.file(origin, alice)

    @Test
    fun aKeyThatFailsWhileUnlockedIsMadeAgainAndTheSessionIsGone() {
        store.save(session())
        key.broken = true

        assertNull(store.session(origin, alice))
        assertEquals(1, key.deletes)
        assertFalse(file.exists())
        // A new key: the next sign-in is kept and read back, with no data to clear.
        store.save(session(tokenB))
        assertEquals(tokenB, store.session(origin, alice)?.token)
    }

    @Test
    fun aKeyThatFailsWhileLockedIsLeftAndTheSessionSurvives() {
        store.save(session())
        key.locked = true

        try {
            store.session(origin, alice)
            fail("a locked device's read must throw")
        } catch (_: InvalidKeyException) {
        }
        assertEquals(0, key.deletes)
        assertTrue(file.exists())

        key.locked = false
        assertEquals(session(), store.session(origin, alice))
    }

    @Test
    fun aDeviceThatLocksOrUnlocksDuringTheOperationCountsAsLocked() {
        store.save(session())
        key.broken = true
        for (seen in listOf(listOf(false, true), listOf(true, false))) {
            val answers = ArrayDeque(seen)
            key.lockSeen = { answers.removeFirst() }
            try {
                store.session(origin, alice)
                fail("$seen: the failure must be thrown")
            } catch (_: InvalidKeyException) {
            }
            assertEquals("$seen", 0, key.deletes)
            assertTrue("$seen", file.exists())
        }
    }

    @Test
    fun anInvalidatedKeyIsBrokenEvenWhileLocked() {
        store.save(session())
        key.invalidated = true
        key.lockSeen = { true }

        assertNull(store.session(origin, alice))
        assertEquals(1, key.deletes)
        assertFalse(file.exists())
    }

    @Test
    fun aTagThatDoesNotMatchIsTheFilesFaultNotTheKeys() {
        store.save(session())
        file.writeBytes(file.readBytes().also { it[20] = (it[20] + 1).toByte() })

        assertNull(store.session(origin, alice))
        assertEquals(0, key.deletes)
        // The key still opens what it seals.
        store.save(session(tokenB))
        assertEquals(tokenB, store.session(origin, alice)?.token)
    }

    @Test
    fun aSaveWithABrokenKeyMakesANewOneWhileUnlocked() {
        store.save(session())
        key.broken = true

        store.save(session(tokenB))
        assertEquals(1, key.deletes)
        assertEquals(tokenB, store.session(origin, alice)?.token)
    }

    @Test
    fun aSaveWithAnInvalidatedKeyMakesANewOneEvenWhileLocked() {
        key.invalidated = true
        key.lockSeen = { true }

        store.save(session())
        assertEquals(1, key.deletes)
        key.lockSeen = null
        assertEquals(session(), store.session(origin, alice))
    }

    @Test
    fun aSaveWhileLockedThrowsAndKeepsTheKeyAndTheOldSession() {
        store.save(session())
        key.locked = true

        try {
            store.save(session(tokenB))
            fail("a locked device's save must throw")
        } catch (_: InvalidKeyException) {
        }
        assertEquals(0, key.deletes)
        key.locked = false
        assertEquals(tokenA, store.session(origin, alice)?.token)
    }

    @Test
    fun aKeyThatStillFailsWhenMadeAgainIsThrown() {
        val failing = object : RecoveringSessionCipher.Key {
            var deletes = 0
            override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed =
                throw InvalidKeyException("still broken")

            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray =
                throw InvalidKeyException("still broken")

            override fun delete() {
                deletes++
            }
        }
        try {
            RecoveringSessionCipher(failing) { false }.seal(ByteArray(1), ByteArray(0))
            fail("the second failure must be thrown")
        } catch (_: InvalidKeyException) {
        }
        assertEquals(1, failing.deletes)
    }

    @Test
    fun aTransientFailureLeavesTheKeyAndTheFileWhileUnlocked() {
        store.save(session())
        key.busy = true

        for (op in listOf("read", "save")) {
            try {
                if (op == "read") store.session(origin, alice) else store.save(session(tokenB))
                fail("$op: a transient failure must be thrown")
            } catch (_: TransientKeyException) {
            }
        }
        assertEquals(0, key.deletes)
        key.busy = false
        assertEquals(session(), store.session(origin, alice))
    }

    @Test
    fun aKeyThatIsGoneDropsTheFileButDeletesNoKey() {
        store.save(session())
        key.software.key = null

        assertNull(store.session(origin, alice))
        assertEquals(0, key.deletes)
        assertFalse(file.exists())
    }

    @Test
    fun aSaveWhileTheDeviceLocksOrUnlocksKeepsTheKey() {
        store.save(session())
        key.broken = true
        for (seen in listOf(listOf(false, true), listOf(true, false))) {
            val answers = ArrayDeque(seen)
            key.lockSeen = { answers.removeFirst() }
            try {
                store.save(session(tokenB))
                fail("$seen: the failure must be thrown")
            } catch (_: InvalidKeyException) {
            }
            assertEquals("$seen", 0, key.deletes)
        }
        key.lockSeen = null
        key.broken = false
        assertEquals(tokenA, store.session(origin, alice)?.token)
    }

    @Test
    fun aLockStateThatCannotBeReadTriesNothingAndDeletesNothing() {
        store.save(session())
        key.broken = true
        key.lockSeen = { throw IllegalStateException("no keyguard") }

        for (op in listOf("read", "save")) {
            try {
                if (op == "read") store.session(origin, alice) else store.save(session(tokenB))
                fail("$op must throw")
            } catch (_: IllegalStateException) {
            }
        }
        assertEquals(0, key.deletes)
        assertTrue(file.exists())
    }
}

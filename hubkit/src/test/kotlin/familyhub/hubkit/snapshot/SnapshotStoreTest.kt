package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryNotice
import familyhub.hubkit.snapshot.SnapshotFixtures.account
import familyhub.hubkit.snapshot.SnapshotFixtures.fullSnapshot
import familyhub.hubkit.snapshot.SnapshotFixtures.me
import familyhub.hubkit.snapshot.SnapshotFixtures.origin
import familyhub.hubkit.snapshot.SnapshotFixtures.other
import familyhub.hubkit.snapshot.SnapshotFixtures.tempStore
import familyhub.hubkit.testing.SoftwareSessionCipher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The snapshots on disk: write, read, wipe, the sealed file, the schema version, a damaged file and the bounds. The
 * cases of `fh:ios/HubKit/Tests/HubKitTests/Snapshot/SnapshotStoreTests.swift` (family-hub v1.11.0).
 *
 * Not ported, because the Android snapshot has no tab documents yet (they join with the module tab's screen):
 * `aTabGoesWhenItsModuleLeavesTheAccount`, and the tab half of `aTooLargeSnapshotLosesItsTabDocumentsFirst` (here a
 * snapshot over the cap is not written at all). `filesAreNeverBackedUp` is the folder's place (`noBackupFilesDir`),
 * checked in the app's `SnapshotPlaceTest`.
 */
class SnapshotStoreTest {
    private fun SnapshotStore.found(origin: HubOrigin, person: String): HubSnapshot? =
        (read(origin, person) as? SnapshotStore.Read.Found)?.snapshot

    @Test
    fun aSnapshotIsReadBackAsItWasWritten() {
        val snapshot = fullSnapshot()
        val store = tempStore()
        assertTrue(store.write(snapshot))
        assertEquals(snapshot, store.found(origin, "per_alice"))
        // Another person on the same hub has none.
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_other"))
    }

    /** A snapshot written before `tab_pages` and `form_fields` were kept. */
    @Test
    fun aSnapshotWithoutTabPagesAndFormFieldsOpens() {
        val old = fullSnapshot().withDocument(SnapshotFixtures.document.copy(tabPages = false, formFields = emptyList()))
        val written = SnapshotJson.encode(old, SnapshotStore.SCHEMA_VERSION).decodeToString()
        val added = ",\"tab_pages\":false,\"form_fields\":[]"
        assertTrue(added in written)

        val read = SnapshotJson.decode(written.replace(added, "").encodeToByteArray(), SnapshotStore.SCHEMA_VERSION)

        assertEquals(SnapshotJson.Decoded.Snapshot(old), read)
    }

    @Test
    fun theAdminListsAreKeptForTheSuperadminOnly() {
        val store = tempStore()
        assertTrue(store.write(fullSnapshot()))
        assertEquals(SnapshotFixtures.admin, store.found(origin, "per_alice")?.admin)
        // A person who is no longer the superadmin keeps no list: the snapshot is never read back with it.
        val demoted = fullSnapshot().withMe(me.copy(person = me.person.copy(superadmin = false)))
        assertEquals(AdminSnapshot(), demoted.admin)
        assertTrue(store.write(demoted))
        assertEquals(AdminSnapshot(), store.found(origin, "per_alice")?.admin)
    }

    @Test
    fun theRecoveryNoticeIsNeverKept() {
        val noticed = me.copy(recoveryNotice = RecoveryNotice(Instant.parse("2026-12-15T10:00:00Z"), PersonRef("per_dana", "Dana")))
        val s = HubSnapshot(origin, "per_alice").withMe(noticed)
        assertNull(s.me?.recoveryNotice)
        assertEquals(noticed.person, s.me?.person)
        // Not even its key, as `null`.
        val text = SnapshotJson.encode(s, SnapshotStore.SCHEMA_VERSION).decodeToString()
        assertFalse(text.contains("recovery_notice"))
    }

    @Test
    fun wipingDeletesOneOrEveryFileOfAHub() {
        val store = tempStore()
        store.write(HubSnapshot(origin, "per_alice"))
        store.write(HubSnapshot(origin, "per_bob"))
        store.write(HubSnapshot(other, "per_alice"))
        assertEquals(3, store.files().size)

        store.delete(origin, "per_bob")
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_bob"))
        assertTrue(store.read(origin, "per_alice") is SnapshotStore.Read.Found)

        store.write(HubSnapshot(origin, "per_bob"))
        store.deleteAll(origin)
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_alice"))
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_bob"))
        assertTrue(store.read(other, "per_alice") is SnapshotStore.Read.Found)

        store.deleteAll()
        assertTrue(store.files().isEmpty())
    }

    @Test
    fun theFileNameSaysNothingAboutTheHubOrThePerson() {
        val name = tempStore().file(origin, "per_alice").name
        assertFalse(name.contains("example"))
        assertFalse(name.contains("alice"))
        assertTrue(name, Regex("^[0-9a-f]{16}-[0-9a-f]{16}\\.snapshot$").matches(name))
    }

    /**
     * Android: the counterpart of `filesAreWrittenAtomicallyWithTheirProtectionClass`. A file is sealed (nothing of the
     * snapshot shows in its bytes, and another key cannot open it) and is moved into place whole: no temporary file
     * stays.
     */
    @Test
    fun filesAreSealedAndWrittenWhole() {
        val cipher = SoftwareSessionCipher()
        val store = tempStore(cipher = cipher)
        assertTrue(store.write(fullSnapshot()))
        val bytes = store.file(origin, "per_alice").readBytes()
        val latin = String(bytes, Charsets.ISO_8859_1)
        for (plain in listOf("per_alice", "Alice", "hub.example.org", "acc_family", "\"schema\"")) {
            assertFalse("$plain shows in the file", latin.contains(plain))
        }
        assertEquals(listOf(store.file(origin, "per_alice").name), store.directory.list()!!.toList())

        // Another key (the Keystore's key made again): the file is refused and deleted.
        cipher.rotate()
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_alice"))
        assertFalse(store.file(origin, "per_alice").exists())
    }

    @Test
    fun aFileOfAnotherSchemaIsDeletedAndIgnored() {
        val store = tempStore()
        val plaintext = SnapshotJson.encode(HubSnapshot(origin, "per_alice"), SnapshotStore.SCHEMA_VERSION + 1)
        assertTrue(store.writePlaintext(origin, "per_alice", plaintext))
        assertTrue(store.file(origin, "per_alice").exists())

        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_alice"))
        assertFalse(store.file(origin, "per_alice").exists())
    }

    @Test
    fun aDamagedFileIsDeletedAndIgnored() {
        for (content in listOf("{\"schema\":1,\"snapshot\":{\"origin\":", "not json at all", "{\"schema\":1}", "")) {
            // Sealed as a snapshot is, and as bytes the store never wrote.
            for (sealed in listOf(true, false)) {
                val store = tempStore()
                store.write(HubSnapshot(origin, "per_alice"))
                val file = store.file(origin, "per_alice")
                if (sealed) store.writePlaintext(origin, "per_alice", content.encodeToByteArray()) else file.writeText(content)

                assertEquals("'$content', sealed $sealed", SnapshotStore.Read.None, store.read(origin, "per_alice"))
                assertFalse("'$content', sealed $sealed", file.exists())
            }
        }
    }

    @Test
    fun aFileThatNamesAnotherPersonIsDeleted() {
        val store = tempStore()
        store.write(HubSnapshot(origin, "per_bob"))
        val bob = store.file(origin, "per_bob")
        val alice = store.file(origin, "per_alice")
        assertTrue(bob.renameTo(alice))
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_alice"))
        assertFalse(alice.exists())

        // Sealed for Alice's place, and naming Bob.
        val bobs = SnapshotJson.encode(HubSnapshot(origin, "per_bob"), SnapshotStore.SCHEMA_VERSION)
        store.writePlaintext(origin, "per_alice", bobs)
        assertEquals(SnapshotStore.Read.None, store.read(origin, "per_alice"))
        assertFalse(alice.exists())
    }

    @Test
    fun aMissingFileIsNoSnapshot() {
        assertEquals(SnapshotStore.Read.None, tempStore().read(origin, "per_alice"))
    }

    /** Android: without tab documents to drop, a snapshot over the cap is not written, and the old file goes. */
    @Test
    fun aTooLargeSnapshotIsNotWrittenAndTheOldFileGoes() {
        val store = tempStore()
        assertTrue(store.write(fullSnapshot()))
        val first = account.members.first()
        // About 5 MiB of people.
        val crowd = (0 until 5_000).map { first.copy(id = "per_$it", name = "x".repeat(1_000), you = false) }
        val big = fullSnapshot().withAccount(account.copy(members = account.members + crowd))
        assertFalse(store.write(big))
        assertFalse(store.file(origin, "per_alice").exists())
        assertTrue(store.files().isEmpty())
    }

    @Test
    fun atMostMaxFilesAreKept() {
        val store = tempStore()
        for (i in 0 until SnapshotStore.MAX_FILES + 3) store.write(HubSnapshot(origin, "per_$i"))
        assertEquals(SnapshotStore.MAX_FILES, store.files().size)
        // The newest is always kept.
        assertTrue(store.read(origin, "per_${SnapshotStore.MAX_FILES + 2}") is SnapshotStore.Read.Found)
    }

    @Test
    fun theLeastRecentlyWrittenGoFirst() {
        val store = tempStore()
        val people = (0 until SnapshotStore.MAX_FILES).map { "per_$it" }
        people.forEach { store.write(HubSnapshot(origin, it)) }
        // Write times out of the order above, all in the past: per_7, then per_2, then per_11 are the oldest.
        val oldest = listOf("per_7", "per_2", "per_11")
        val base = System.currentTimeMillis() - 3_600_000
        val order = oldest + (people - oldest.toSet())
        order.forEachIndexed { i, person -> assertTrue(store.file(origin, person).setLastModified(base + i * 1_000L)) }

        for (i in 0 until 3) store.write(HubSnapshot(origin, "per_new_$i"))

        assertEquals(SnapshotStore.MAX_FILES, store.files().size)
        oldest.forEach { assertEquals(it, SnapshotStore.Read.None, store.read(origin, it)) }
        (people - oldest.toSet()).forEach { assertTrue(it, store.read(origin, it) is SnapshotStore.Read.Found) }
    }
}

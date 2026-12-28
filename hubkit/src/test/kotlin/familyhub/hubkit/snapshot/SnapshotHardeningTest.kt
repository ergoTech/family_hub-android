package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SelfDelete
import familyhub.hubkit.snapshot.SnapshotFixtures.fullSnapshot
import familyhub.hubkit.snapshot.SnapshotFixtures.origin
import familyhub.hubkit.snapshot.SnapshotFixtures.other
import familyhub.hubkit.snapshot.SnapshotFixtures.tempStore
import familyhub.hubkit.snapshot.SnapshotFixtures.third
import familyhub.hubkit.testing.SoftwareSessionCipher
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.time.Instant

/**
 * The SR3 review's findings on the store and the snapshot: expiry, salted names, the sweep, a file that can't be read
 * now, and the keys a file may hold. The cases of `fh:ios/HubKit/Tests/HubKitTests/Snapshot/SnapshotHardeningTests.swift`
 * (family-hub v1.11.0), and the guard of `SnapshotKeysTests.swift`.
 *
 * Not ported, because the Android snapshot does not hold their parts yet (they join with the screens that read them):
 * `aPersonNoLongerSuperadminKeepsNoAdminList` (L4: the superadmin's lists), `rowLinksAreNeverKept` (L7: tab documents),
 * `theCapEncodesEachTabOnce` (H5: tab documents), and the sessions-list half of L5. H1 and H2 (the backup mark and the
 * data protection class) are the folder's place and the Keystore key's unlock rule on Android: the app's
 * `SnapshotPlaceTest`.
 */
class SnapshotHardeningTest {
    private val now: Instant = Instant.ofEpochSecond(1_796_000_000)

    // L5

    @Test
    fun aSnapshotPastTheAccessTermOrTheSessionsEndHasExpired() {
        var s = HubSnapshot(origin, "per_alice")
        assertFalse(s.hasExpired(now))
        // The session's own end.
        assertTrue(s.hasExpired(now, sessionEnd = now.minusSeconds(1)))
        assertTrue(s.hasExpired(now, sessionEnd = now))
        assertFalse(s.hasExpired(now, sessionEnd = now.plusSeconds(60)))
        // The person's own access term.
        val me = Member("per_alice", "Alice", Role.Member, now.minusSeconds(86_400), you = true, accessUntil = now.minusSeconds(60))
        s = s.withAccount(Account("acc", "Rivera", listOf(me), emptyList(), emptyList(), emptyList()))
        assertTrue(s.hasExpired(now))
        s = s.withAccount(Account("acc", "Rivera", listOf(me.copy(accessUntil = now.plusSeconds(60))), emptyList(), emptyList(), emptyList()))
        assertFalse(s.hasExpired(now))
        // Someone else's term is not the viewer's.
        val bob = me.copy(id = "per_bob", you = false, accessUntil = now.minusSeconds(60))
        s = s.withAccount(Account("acc", "Rivera", listOf(me.copy(accessUntil = null), bob), emptyList(), emptyList(), emptyList()))
        assertFalse(s.hasExpired(now))
    }

    // The family's colours, and whether the person may delete their account

    @Test
    fun theSnapshotKeepsTheColoursAndTheDeletionAndOneWithoutThemOpens() {
        val version = SnapshotStore.SCHEMA_VERSION
        val written = SnapshotJson.encode(SnapshotFixtures.fullSnapshot(), version)
        val kept = SnapshotJson.decode(written, version) as SnapshotJson.Decoded.Snapshot
        assertEquals(mapOf("per_alice" to 1, "per_bob" to 4, "per_cara" to 2), kept.snapshot.account?.peopleColors)
        assertEquals(SelfDelete.LastOwner, kept.snapshot.account?.selfDelete)
        // As the app without the field wrote it, under the same schema version.
        val old = """{"schema":1,"snapshot":{"origin":"https://hub.example.org","person_id":"per_alice",
            "account":{"id":"acc","name":"Rivera","members":[],"invites":[],"modules":[],"leaving":[]}}}"""
        val opened = SnapshotJson.decode(old.encodeToByteArray(), version) as SnapshotJson.Decoded.Snapshot
        assertEquals("Rivera", opened.snapshot.account?.name)
        assertNull(opened.snapshot.account?.peopleColors)
        assertNull(opened.snapshot.account?.selfDelete)
    }

    // H4

    @Test
    fun fileNamesAreKeyedWithTheInstallsSalt() {
        val folder = Files.createTempDirectory("snapshots-").toFile()
        val salt = HmacSnapshotNames.makeSalt()
        assertEquals(HmacSnapshotNames.SALT_BYTES, salt.size)
        val a = tempStore(folder, salt = salt).file(origin, "per_alice")
        val b = tempStore(folder, salt = salt).file(origin, "per_alice")
        val elsewhere = tempStore(folder).file(origin, "per_alice")
        assertEquals(a, b)
        assertNotEquals(a, elsewhere)
        // Not the plain hash of the origin that anyone could compute.
        val plain = MessageDigest.getInstance("SHA-256").digest(origin.string.encodeToByteArray()).copyOf(8)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        assertFalse(a.name.startsWith(plain))
    }

    // L3

    @Test
    fun theSweepDeletesFilesOfNoSavedHubAndOfOtherSchemas() {
        val store = tempStore()
        store.write(HubSnapshot(origin, "per_alice"))
        store.write(HubSnapshot(origin, "per_bob")) // a person no longer saved
        store.write(HubSnapshot(other, "per_dana")) // a hub no longer saved
        // A saved hub's file of another schema.
        store.writePlaintext(third, "per_carlos", "{\"schema\":0,\"snapshot\":{}}".encodeToByteArray())
        // What a write cut short left behind.
        File(store.directory, "abc.snapshot123.tmp").writeText("x")

        store.sweep(listOf(origin to "per_alice", third to "per_carlos"))
        assertEquals(listOf(store.file(origin, "per_alice").name), store.directory.list()!!.toList())
    }

    @Test
    fun theSweepKeepsAFileItCannotReadNow() {
        val store = tempStore()
        store.write(HubSnapshot(origin, "per_alice"))
        val file = store.file(origin, "per_alice")
        val path = file.toPath()
        assumeTrue("POSIX permissions", runCatching { Files.getPosixFilePermissions(path) }.isSuccess)
        Files.setPosixFilePermissions(path, emptySet())
        try {
            assumeTrue("the test runs as a user who honours permissions", !file.canRead())
            assertEquals(SnapshotStore.Read.Unavailable, store.read(origin, "per_alice"))
            store.sweep(listOf(origin to "per_alice"))
            assertTrue(file.exists())
        } finally {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
        assertTrue(store.read(origin, "per_alice") is SnapshotStore.Read.Found)
    }

    /** Android: the key fails for now (the device is locked): the file is neither read nor deleted, by a read or a sweep. */
    @Test
    fun aKeyThatFailsForNowKeepsTheFile() {
        val software = SoftwareSessionCipher()
        var locked = false
        val cipher = object : SessionCipher {
            override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed {
                if (locked) throw IllegalStateException("locked")
                return software.seal(plaintext, aad)
            }

            override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray {
                if (locked) throw IllegalStateException("locked")
                return software.open(sealed, aad)
            }
        }
        val store = SnapshotStore(Files.createTempDirectory("snapshots-").toFile(), cipher, HmacSnapshotNames(HmacSnapshotNames.makeSalt()))
        assertTrue(store.write(fullSnapshot()))
        val before = store.file(origin, "per_alice").readBytes()
        locked = true
        assertEquals(SnapshotStore.Read.Unavailable, store.read(origin, "per_alice"))
        store.sweep(listOf(origin to "per_alice"))
        assertFalse(store.write(fullSnapshot()))
        assertTrue(before.contentEquals(store.file(origin, "per_alice").readBytes()))
        locked = false
        assertEquals(fullSnapshot(), (store.read(origin, "per_alice") as SnapshotStore.Read.Found).snapshot)
    }

    // SnapshotKeysTests: the structural guard of "nothing secret on disk"

    @Test
    fun aFullSnapshotHoldsOnlyAllowedKeys() {
        val root = HubJson.parse(SnapshotJson.encode(fullSnapshot(), SnapshotStore.SCHEMA_VERSION))
        val keys = keys(root)
        assertTrue("banned keys: ${keys intersect BANNED}", (keys intersect BANNED).isEmpty())
        assertEquals("a new key must be reviewed and added", ALLOWED, keys)
    }

    /** Every key of [e], without the keys of maps (languages, error codes, people): their values' keys are not looked into. */
    private fun keys(e: JsonElement): Set<String> = when (e) {
        is JsonObject -> e.flatMap { (key, value) -> setOf(key) + if (key in MAPS) emptySet() else keys(value) }.toSet()
        is JsonArray -> e.flatMap(::keys).toSet()
        else -> emptySet()
    }

    private companion object {
        /** Keys whose value is a map keyed by data: a language tag, an error code, a person's id. */
        val MAPS = setOf("title", "note", "setup_errors", "people_colors")

        val ALLOWED = setOf(
            "schema", "snapshot", "origin", "person_id",
            "document", "name", "version", "api_level", "gatekeeper", "native_level", "public_url", "rp_id", "csrf_header",
            "session_scheme", "native_sessions", "device_links", "recovery", "app_connect", "app_attest", "android_key_attestation", "app", "scheme", "app_store_url",
            "push", "watch_alerts", "tab_pins", "confirm", "tab_pages", "form_fields", "live", "fcm",
            "me", "person", "id", "role", "superadmin", "account", "step_up_until", "pending_recovery", "created_by",
            "expires_at",
            "members", "joined_at", "you", "access_until", "created_at", "invites", "modules", "description", "enabled",
            "configured", "healthy", "mcp_url", "setup_scope", "setup_steps", "note", "setup_errors", "tab", "title", "icon",
            "pinned", "access", "mode", "people", "leaving", "hidden", "people_colors", "self_delete",
            "admin", "repo", "path", "commit", "tag", "state", "deployed_at", "visibility", "all", "accounts", "enabled_in",
            "secrets", "kept", "kept_in", "alerts", "module", "since", "allowlist", "patterns", "owners",
        )

        /** As `SnapshotKeysTests.banned`. */
        val BANNED = setOf(
            "token", "session", "session_token", "secret", "password", "code", "code_verifier", "verifier", "challenge",
            "attestation", "key_id", "seal_key", "voip_token", "alert_token", "chat_id", "values", "url", "invite_url",
            "recovery_code", "capability", "recovery_notice", "key",
        )
    }
}

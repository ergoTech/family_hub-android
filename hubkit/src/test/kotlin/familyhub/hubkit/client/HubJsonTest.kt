package familyhub.hubkit.client

import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionToken
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * `HubJSONTimeTests` (`fh:ios/HubKit/Tests/HubKitTests/Models/ModelDecodingTests.swift`, family-hub v1.11.0) and the
 * strictness of the reader against Foundation's `JSONDecoder`.
 */
class HubJsonTest {
    @Serializable
    private data class S(@SerialName("v") val v: String)

    @Serializable
    private data class B(@SerialName("v") @Serializable(with = StrictBoolean::class) val v: Boolean)

    @Serializable
    private data class I(@SerialName("v") @Serializable(with = StrictInt::class) val v: Int)

    private fun <T> read(s: KSerializer<T>, body: ByteArray): T? = try {
        HubJson.decode(s, body)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun <T> read(s: KSerializer<T>, text: String): T? = read(s, text.encodeToByteArray())

    @Test
    fun parsesTheHubsTimes() {
        val base = HubJson.parseTime("2026-12-08T16:40:00Z")!!
        listOf(
            "2026-12-08T16:40:00.000Z" to 0L,
            "2026-12-08T16:40:00Z" to 0L,
            "2026-12-08T16:40:00.5Z" to 500_000_000L,
            "2026-12-08T16:40:00.123456789Z" to 123_456_789L,
            "2026-12-08T17:40:00.000+01:00" to 0L,
            "2026-12-08T13:40:00-03:00" to 0L,
            "2026-12-08t16:40:00z" to 0L,
        ).forEach { (s, nanos) ->
            assertEquals(s, nanos, Duration.between(base, HubJson.parseTime(s)!!).toNanos())
        }
    }

    @Test
    fun refusesWhatIsNotRfc3339() {
        listOf(
            "", "2026-12-08", "2026-12-08T16:40:00", "2026-12-08 16:40:00Z", "2026-13-08T16:40:00Z",
            "2026-12-08T16:40:00.Z", "2026-12-08T16:40:00.000Zjunk", "0001-01-01T00:00:00+1:00",
        ).forEach { assertNull(it, HubJson.parseTime(it)) }
    }

    @Test
    fun formatsAsTheHub() {
        assertEquals("2026-12-08T16:40:00.123Z", HubJson.formatTime(HubJson.parseTime("2026-12-08T16:40:00.123456Z")!!))
        assertEquals("0001-01-01T00:00:00.000Z", HubJson.formatTime(HubJson.parseTime("0001-01-01T00:00:00Z")!!))
    }

    /** Foundation's `Calendar` rolls a day past the month's end and second 60 over (checked on macOS 26). */
    @Test
    fun aDayPastTheMonthsEndRollsOverAsInSwift() {
        assertEquals(Instant.parse("2026-03-03T00:00:00Z"), HubJson.parseTime("2026-02-31T00:00:00Z"))
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), HubJson.parseTime("2026-12-31T23:59:60Z"))
    }

    /**
     * The same bodies given to Foundation's `JSONDecoder` (Swift 6.3.3, macOS 26) for a field of each type. Where
     * the result differs from Swift, the comment says so; the PR lists those.
     */
    @Test
    fun readsAsStrictlyAsFoundationOrStricter() {
        // Refused by both.
        assertNull(read(B.serializer(), """{"v":TRUE}"""))
        assertNull(read(B.serializer(), """{"v":True}"""))
        assertNull(read(B.serializer(), """{"v":"true"}"""))
        assertNull(read(B.serializer(), """{"v":1}"""))
        assertNull(read(I.serializer(), """{"v":01}"""))
        assertNull(read(I.serializer(), """{"v":+1}"""))
        assertNull(read(I.serializer(), """{"v":"1"}"""))
        assertNull(read(I.serializer(), """{"v":1.5}"""))
        assertNull(read(I.serializer(), """{"v":99999999999999999999}"""))
        assertNull(read(I.serializer(), """{"v":NaN}"""))
        assertNull(read(I.serializer(), """{"v":0x10}"""))
        assertNull(read(S.serializer(), """{"v":5}"""))
        assertNull(read(S.serializer(), """{"v":abc}"""))
        assertNull(read(S.serializer(), """{"v":'a'}"""))
        assertNull(read(S.serializer(), """{v:"a"}"""))
        assertNull(read(S.serializer(), "{/*c*/\"v\":\"a\"}"))
        assertNull(read(S.serializer(), """{"v":"a"} x"""))
        assertNull(read(S.serializer(), "{\"v\":\"a\u0001b\"}"))
        assertNull(read(S.serializer(), """{"v":"\ud800"}"""))
        assertNull(read(S.serializer(), """{"v":"\udc00x"}"""))
        assertNull(read(S.serializer(), """{"v":null}"""))
        assertNull(read(S.serializer(), "{}"))
        assertNull(read(S.serializer(), "{\"v\":\"a".encodeToByteArray() + byteArrayOf(0xFF.toByte()) + "\"}".encodeToByteArray()))

        // Read by both.
        assertEquals(true, read(B.serializer(), """{"v":true}""")?.v)
        assertEquals(0, read(I.serializer(), """{"v":-0}""")?.v)
        assertEquals("a", read(S.serializer(), " \n{\"v\":\"a\"}\n ")?.v)
        assertEquals("a", read(S.serializer(), byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + """{"v":"a"}""".encodeToByteArray())?.v)
        assertEquals("\uD83D\uDE00", read(S.serializer(), """{"v":"\ud83d\ude00"}""")?.v)

        // Read by Swift, refused here.
        assertNull("a key twice: Swift keeps the first", read(S.serializer(), """{"v":"a","v":"b"}"""))
        assertNull("a key twice, escaped", read(S.serializer(), """{"v":"a","\u0076":"b"}"""))
        assertNull("a trailing comma", read(S.serializer(), """{"v":"a",}"""))
        assertNull("1.0 for an Int", read(I.serializer(), """{"v":1.0}"""))
        assertNull("1e2 for an Int", read(I.serializer(), """{"v":1e2}"""))
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + """{"v":"a"}""".toByteArray(Charsets.UTF_16LE)
        assertNull("UTF-16 with a byte order mark", read(S.serializer(), utf16))
    }

    @Test
    fun theModelsReadTheirBooleansAndIntsStrictly() {
        val person = """{"id":"p","name":"A","role":"owner","superadmin":"true"}"""
        assertNull(read(MePerson.serializer(), person))
        assertEquals(
            MePerson("p", "A", Role.Owner, true),
            read(MePerson.serializer(), person.replace("\"true\"", "true")),
        )
        val token = """{"id":"ses_a","token":"t","kind":"app","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":"43200"}"""
        assertNull(read(SessionToken.serializer(), token))
        assertEquals(43200, read(SessionToken.serializer(), token.replace("\"43200\"", "43200"))?.idleTimeoutSeconds)
    }

    /** Foundation's `JSONDecoder` reads 512 levels and refuses 513 (checked on macOS 26). */
    @Test
    fun nestingDeeperThan512IsRefused() {
        val deep = runCatching { HubJson.parse("[".repeat(512) + "]".repeat(512)) }
        assertTrue("${deep.exceptionOrNull()}", deep.isSuccess)
        try {
            HubJson.parse("[".repeat(513) + "]".repeat(513))
            fail("nesting of 513 was read")
        } catch (_: IllegalArgumentException) {
        }
    }
}

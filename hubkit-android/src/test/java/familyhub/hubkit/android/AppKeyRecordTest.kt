package familyhub.hubkit.android

import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** The record kept next to a Keystore key: iOS's members plus the Keystore alias, read back as written. */
class AppKeyRecordTest {
    private val key = AppKey(
        credentialId = ByteArray(32) { it.toByte() },
        rpId = "hub.example.org",
        origin = HubOrigin.parse("https://hub.example.org")!!,
        userHandle = "per_alice22222222222".encodeToByteArray(),
        userName = "Alice",
        userDisplayName = "Alice A.",
        createdAt = Instant.ofEpochMilli(1_800_000_000_123),
        isPending = true,
    )
    private val id = WebAuthnWire.base64Url(key.credentialId)

    @Test
    fun aRecordReadsBackAsWritten() {
        val read = AppKeyRecord.decode(AppKeyRecord.encode(key, "fh.appkey.v1.x"), id)
        assertNotNull(read)
        assertEquals(key, read!!.key)
        assertEquals("fh.appkey.v1.x", read.alias)
        assertEquals(key.withPending(false), AppKeyRecord.decode(AppKeyRecord.encode(key.withPending(false), "a"), id)!!.key)
    }

    @Test
    fun theRecordIsSortedJsonWithoutEscapedSlashes() {
        assertEquals(
            """{"created_at":1.800000000123E9,"credential_id":"$id","keystore_alias":"a","origin":"https://hub.example.org",""" +
                """"pending":true,"rp_id":"hub.example.org","user_display_name":"Alice A.",""" +
                """"user_handle":"cGVyX2FsaWNlMjIyMjIyMjIyMjI","user_name":"Alice","v":1}""",
            AppKeyRecord.encode(key, "a").decodeToString(),
        )
    }

    @Test
    fun aDamagedRecordIsSkipped() {
        val good = AppKeyRecord.encode(key, "a").decodeToString()
        val bad = listOf(
            "", "not json", "[]",
            good.replace("\"v\":1", "\"v\":2"),
            good.replace("\"v\":1", "\"v\":\"1\""),
            good.replace(id, WebAuthnWire.base64Url(ByteArray(31))), // not 32 bytes, and not the file's name
            good.replace("\"user_handle\":\"cGVyX2FsaWNlMjIyMjIyMjIyMjI\"", "\"user_handle\":\"\""),
            good.replace("https://hub.example.org", "http://hub.example.org"),
            good.replace("\"pending\":true", "\"pending\":\"true\""),
            good.replace("\"keystore_alias\":\"a\"", "\"keystore_alias\":\"\""),
            good.replace("\"rp_id\":\"hub.example.org\",", ""),
        )
        for (text in bad) assertNull(text, AppKeyRecord.decode(text.encodeToByteArray(), id))
        // A record under another credential id's name is not that key's.
        assertNull(AppKeyRecord.decode(good.encodeToByteArray(), WebAuthnWire.base64Url(ByteArray(32))))
    }
}

package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountJson
import familyhub.hubkit.models.Me
import familyhub.hubkit.testing.SoftwareSessionCipher
import java.io.File
import java.nio.file.Files

/** The hubs, the answers and the stores of the snapshot tests: the answers as the hub writes them, read by HubKit. */
internal object SnapshotFixtures {
    val origin: HubOrigin = HubOrigin.parse("https://hub.example.org")!!
    val other: HubOrigin = HubOrigin.parse("https://family.example.com")!!
    val third: HubOrigin = HubOrigin.parse("https://demo.example.net")!!

    /** A store in a new temporary folder, with a software key and a new salt. */
    fun tempStore(
        directory: File = Files.createTempDirectory("snapshots-").toFile(),
        cipher: SoftwareSessionCipher = SoftwareSessionCipher(),
        salt: ByteArray = HmacSnapshotNames.makeSalt(),
    ): SnapshotStore = SnapshotStore(directory, cipher, HmacSnapshotNames(salt))

    val document: DiscoveryDocument = Discovery.parse(
        """
        {"name":"Family Hub","version":"1.11.0","api_level":1,
         "gatekeeper":{"native_level":1,"public_url":"https://hub.example.org","rp_id":"hub.example.org",
           "csrf_header":"X-Family-Hub","session_scheme":"Session","native_sessions":true,"device_links":true,
           "recovery":true,"app_connect":true,"app_attest":false},
         "app":{"scheme":"familyhub","app_store_url":"https://apps.example.com/app/1"},"push":true,"watch_alerts":false,"tab_pins":true,"confirm":true}
        """,
    )!!

    /** Alice, owner and superadmin, with a recovery link someone made for her still live. */
    val me: Me = HubJson.decode(
        Me.serializer(),
        """
        {"person":{"id":"per_alice","name":"Alice","role":"owner","superadmin":true},
         "account":{"id":"acc_family","name":"The family"},
         "step_up_until":"2026-12-15T10:05:00.000Z",
         "pending_recovery":{"created_by":{"id":"per_bob","name":"Bob"},"expires_at":"2026-12-16T10:00:00.000Z"}}
        """.encodeToByteArray(),
    )

    /** Every shape the account's reader knows: recovery absent, `null` and live, a co-owner's invite, tabs, access. */
    val account: Account = HubJson.decode(
        AccountJson,
        """
        {"id":"acc_family","name":"The family",
         "members":[
           {"id":"per_alice","name":"Alice","role":"owner","joined_at":"2026-10-29T12:00:00.000Z","you":true},
           {"id":"per_bob","name":"Bob","role":"member","joined_at":"2026-10-30T12:00:00.000Z","you":false,
            "recovery":null,"access_until":"2027-01-01T00:00:00.000Z"},
           {"id":"per_cara","name":"Cara","role":"member","joined_at":"2026-10-31T12:00:00.250Z","you":false,
            "recovery":{"id":"inv_r","created_at":"2026-12-08T16:40:00.000Z","expires_at":"2026-12-09T16:40:00.000Z",
                        "created_by":{"id":"per_alice","name":"Alice"}}}],
         "invites":[{"id":"inv_grandma","name":"Grandma","expires_at":"2026-12-09T08:00:00.000Z"},
                    {"id":"inv_co","name":"Dana","expires_at":"2026-12-10T08:00:00.000Z","role":"owner"}],
         "modules":[
           {"id":"school","name":"School","description":"Homework","enabled":true,"configured":true,"healthy":true,
            "mcp_url":"https://hub.example.org/mcp/school",
            "tab":{"title":{"en":"School","uk":"Школа"},"icon":"graduationcap","pinned":true},
            "access":{"mode":"selected","people":["per_bob"]}},
           {"id":"notes","name":"Notes","description":"","enabled":true,"configured":false,"healthy":true,
            "mcp_url":"https://hub.example.org/mcp/notes","setup_scope":"person",
            "setup_steps":[{"id":"login","note":{"ru":"x","en":"Email"}},{"id":"code","note":"One text"}],
            "setup_errors":{"invalid_code":{"en":"That code didn't work."},"plain":"Plain"},
            "tab":{"title":{"en":"Notes"},"icon":"note"},"access":{"mode":"all"}},
           {"id":"photos","name":"Photos","description":"","enabled":false,"configured":true,"healthy":false,
            "mcp_url":"https://hub.example.org/mcp/photos"}],
         "leaving":[{"id":"old","name":"Old","hidden":true}]}
        """.encodeToByteArray(),
    )

    /** Every read the Android app keeps, for Alice. */
    fun fullSnapshot(): HubSnapshot =
        HubSnapshot(origin, "per_alice").withDocument(document).withMe(me).withAccount(account)
}

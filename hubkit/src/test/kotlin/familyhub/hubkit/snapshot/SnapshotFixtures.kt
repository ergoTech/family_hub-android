package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountJson
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.AdminOwner
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.testing.SoftwareSessionCipher
import java.io.File
import java.nio.file.Files
import java.time.Instant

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
         "app":{"scheme":"familyhub","app_store_url":"https://apps.example.com/app/1"},"push":true,"watch_alerts":false,"tab_pins":true,"confirm":true,
         "tab_pages":true,"form_fields":["textarea","hologram"]}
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
            "setup_steps":[{"id":"login","note":{"uk":"x","en":"Email"}},{"id":"code","note":"One text"}],
            "setup_errors":{"invalid_code":{"en":"That code didn't work."},"plain":"Plain"},
            "tab":{"title":{"en":"Notes"},"icon":"note"},"access":{"mode":"all"}},
           {"id":"photos","name":"Photos","description":"","enabled":false,"configured":true,"healthy":false,
            "mcp_url":"https://hub.example.org/mcp/photos"}],
         "leaving":[{"id":"old","name":"Old","hidden":true}],
         "people_colors":{"per_alice":1,"per_bob":4,"per_cara":2},"self_delete":"last_owner"}
        """.encodeToByteArray(),
    )

    /** The superadmin's lists: a module with every optional key, one without, a kept module, an alert, an account. */
    val admin: AdminSnapshot = AdminSnapshot(
        modules = listOf(
            AdminModule(
                id = "school", name = "School", version = "1.4.0", repo = "github.com/example/school-module", path = "app",
                commit = "0123456789abcdef0123456789abcdef01234567", tag = "v1.4.0", state = ModuleState.Running,
                deployedAt = Instant.parse("2026-12-10T10:00:00Z"), visibility = ModuleVisibility(all = false, accounts = listOf("acc_family")),
                enabledIn = 2, secrets = listOf("API_TOKEN"),
            ),
            AdminModule(
                id = "hello", name = "Hello", version = "0.1.0", repo = "github.com/example/hello", commit = "abc",
                state = ModuleState.Other("paused"), deployedAt = Instant.parse("2026-12-11T10:00:00Z"),
                visibility = ModuleVisibility(all = true), enabledIn = 0,
            ),
        ),
        kept = listOf(KeptModule("weather", 2)),
        alerts = listOf(ModuleAlert("school", "acc_family", Instant.parse("2026-12-15T09:00:00Z")), ModuleAlert("hello", null, Instant.parse("2026-12-15T09:30:00Z"))),
        accounts = listOf(
            AdminAccount(
                id = "acc_family", name = "The family", members = 3, modules = 2, createdAt = Instant.parse("2026-10-29T12:00:00Z"),
                owners = listOf(
                    AdminOwner("per_alice", "Alice", RecoveryState.NotAllowed),
                    AdminOwner(
                        "per_dana", "Dana",
                        RecoveryState.Allowed(
                            RecoveryLinkInfo(
                                "inv_r", Instant.parse("2026-12-08T16:40:00Z"), Instant.parse("2026-12-09T16:40:00Z"),
                                PersonRef("per_alice", "Alice"),
                            ),
                        ),
                    ),
                ),
            ),
            AdminAccount("acc_friends", "Friends", members = 1, modules = 0, createdAt = Instant.parse("2026-11-02T12:00:00Z")),
        ),
        allowlist = Allowlist(listOf("github.com/example/*@main", "github.com/example/hello")),
    )

    /** Every read the Android app keeps, for Alice. */
    fun fullSnapshot(): HubSnapshot =
        HubSnapshot(origin, "per_alice").withDocument(document).withMe(me).withAccount(account).withAdmin { admin }
}

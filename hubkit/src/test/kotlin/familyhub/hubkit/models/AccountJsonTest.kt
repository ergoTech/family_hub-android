package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `GET /api/account`: `anAccountWithModulesAsTheMocksAnswerIt`, `aMemberRowWithALiveRecoveryLink` and
 * `aRowsRecoveryKeyIsAbsentNullOrALink` (`fh:ios/HubKit/Tests/HubKitTests/Models/ModelDecodingTests.swift`,
 * family-hub v1.11.0), and the rules of `AccountJson`.
 */
class AccountJsonTest {
    private fun account(json: String): Account = HubJson.decode(AccountJson, json.encodeToByteArray())

    private fun refused(json: String): Boolean = runCatching { account(json) }.exceptionOrNull() is IllegalArgumentException

    private val head = """{"id":"per_b","name":"Bella","role":"member","joined_at":"2026-11-01T10:00:00.000Z","you":false"""
    private val link = """{"id":"inv_r","created_at":"2026-12-08T16:40:00.000Z","expires_at":"2026-12-09T16:40:00.000Z","created_by":{"id":"per_a","name":"Alice"}}"""

    private fun member(row: String): Member = account("""{"id":"a","name":"F","members":[$row]}""").members.single()

    private fun module(fields: String = ""): String =
        """{"id":"school","name":"School","enabled":true,"configured":true,"healthy":true$fields}"""

    @Test
    fun anAccountWithModulesAsTheMocksAnswerIt() {
        val a = account(
            """
            {"id":"acc_family","name":"The family",
             "members":[{"id":"per_alice","name":"Alice","role":"owner","joined_at":"2026-10-29T12:00:00.000Z","you":true},
                        {"id":"per_bob","name":"Bob","role":"member","joined_at":"2026-10-30T12:00:00.000Z","you":false}],
             "invites":[{"id":"inv_grandma","name":"Grandma","expires_at":"2026-12-09T08:00:00.000Z"}],
             "modules":[{"id":"school","name":"School","description":"...","enabled":true,"configured":true,"healthy":true,"mcp_url":"https://hub.example.org/mcp/school"},
                        {"id":"notes","name":"Notes","description":"...","enabled":true,"configured":false,"healthy":true,"mcp_url":"https://hub.example.org/mcp/notes",
                         "setup_scope":"person","setup_steps":[{"id":"login","note":{"ru":"x","en":"Email"}},{"id":"code"}],
                         "setup_errors":{"invalid_code":{"en":"That code didn't work."}}}],
             "leaving":[{"id":"notes","name":"Notes","hidden":true}]}
            """,
        )
        assertTrue(a.members.size == 2 && a.members[0].you)
        assertEquals("Grandma", a.invites.first().name)
        assertEquals(SetupScope.Account, a.modules[0].setupScope)
        assertFalse(a.modules[0].isPersonal)
        assertTrue(a.modules[1].isPersonal)
        assertEquals("https://hub.example.org/mcp/school", a.modules[0].mcpUrl)
        assertEquals(true, a.leaving.first().hidden)
        // Go's null lists, and missing ones.
        val bare = account("""{"id":"a","name":"F","members":null,"invites":null}""")
        assertTrue(bare.members.isEmpty() && bare.invites.isEmpty() && bare.modules.isEmpty() && bare.leaving.isEmpty())
    }

    @Test
    fun theFamilysColoursAreReadAndAnIndexOutsideThePaletteIsDropped() {
        val a = account("""{"id":"a","name":"F","people_colors":{"p1":1,"p2":4,"p3":8,"p4":-1,"p5":0}}""")
        assertEquals(mapOf("p1" to 1, "p2" to 4, "p5" to 0), a.peopleColors)
    }

    @Test
    fun coloursThatAreAbsentOrUnreadableAreNoneAndTheAccountStillReads() {
        assertNull(account("""{"id":"a","name":"F"}""").peopleColors)
        val bad = listOf("null", "[1]", "7", """{"p1":"1"}""", """{"p1":1.5}""", """{"p1":1,"p2":null}""")
        for (value in bad) {
            assertNull(value, account("""{"id":"a","name":"F","people_colors":$value}""").peopleColors)
        }
    }

    @Test
    fun whetherThePersonMayDeleteTheirAccountIsOneOfThreeWords() {
        fun read(value: String) = account("""{"id":"a","name":"F","self_delete":$value}""").selfDelete
        assertEquals(SelfDelete.Allowed, read("\"allowed\""))
        assertEquals(SelfDelete.LastOwner, read("\"last_owner\""))
        assertEquals(SelfDelete.Superadmin, read("\"superadmin\""))
        assertNull("an older hub does not offer it", account("""{"id":"a","name":"F"}""").selfDelete)
        // A word this app does not know, or another type, is not offered and never fails the account.
        for (value in listOf("\"later\"", "true", "null", "[]")) assertNull(value, read(value))
    }

    @Test
    fun aRowsRecoveryKeyIsAbsentNullOrALink() {
        assertEquals(RecoveryState.NotAllowed, member("$head}").recovery)
        assertEquals(RecoveryState.Allowed(null), member("""$head,"recovery":null}""").recovery)
        val live = member("""$head,"recovery":$link}""").recovery
        assertTrue(live.isAllowed)
        assertEquals("Alice", (live as RecoveryState.Allowed).link?.createdBy?.name)
        assertTrue(refused("""{"id":"a","name":"F","members":[$head,"recovery":"x"}]}"""))
    }

    @Test
    fun aTabOrAnAccessThisAppCannotReadIsNone() {
        val tab = account("""{"id":"a","name":"F","modules":[${module(""","tab":{"title":{"en":"School"},"icon":"book","pinned":true}""")}]}""")
            .modules.single().tab!!
        assertEquals("School", tab.label("en"))
        assertEquals(true, tab.pinned)
        listOf(""","tab":5""", ""","tab":{"title":{"en":5}}""", ""","tab":{"icon":7}""").forEach {
            assertNull(it, account("""{"id":"a","name":"F","modules":[${module(it)}]}""").modules.single().tab)
        }
        // A pin of another kind is "not said", the tab stays.
        val unsaid = account("""{"id":"a","name":"F","modules":[${module(""","tab":{"title":{"en":"S"},"pinned":"yes"}""")}]}""")
        assertNull(unsaid.modules.single().tab!!.pinned)

        val selected = account("""{"id":"a","name":"F","modules":[${module(""","access":{"mode":"selected","people":["per_b"]}""")}]}""")
        assertEquals(ModuleAccess.selected(listOf("per_b")), selected.modules.single().access)
        val all = account("""{"id":"a","name":"F","modules":[${module(""","access":{"mode":"all","people":["per_b"]}""")}]}""")
        assertEquals(ModuleAccess.All, all.modules.single().access)
        listOf(""","access":{"mode":"some"}""", ""","access":{"people":[]}""", ""","access":[]""").forEach {
            assertNull(it, account("""{"id":"a","name":"F","modules":[${module(it)}]}""").modules.single().access)
        }
    }

    @Test
    fun aModulesOptionalFieldsHaveTheirDefaults() {
        val m = account("""{"id":"a","name":"F","modules":[${module()}]}""").modules.single()
        assertEquals("", m.description)
        assertEquals("", m.mcpUrl)
        assertEquals(SetupScope.Account, m.setupScope)
        assertNull(m.tab)
        assertNull(m.access)
    }

    @Test
    fun aRequiredKeyThatIsMissingOrOfAnotherKindIsRefused() {
        listOf(
            """{"name":"F"}""",
            """{"id":"a","name":null}""",
            """{"id":"a","name":"F","members":{}}""",
            """{"id":"a","name":"F","members":[$head,"you":"no"}]}""",
            """{"id":"a","name":"F","members":[${head.replace("\"member\"", "\"admin\"")}}]}""",
            """{"id":"a","name":"F","members":[${head.replace("2026-11-01T10:00:00.000Z", "today")}}]}""",
            """{"id":"a","name":"F","modules":[${module().replace(""""healthy":true""", """"healthy":1""")}]}""",
            """{"id":"a","name":"F","modules":[${module(""","setup_scope":"family"""")}]}""",
            """{"id":"a","name":"F","invites":[{"id":"i","name":"G"}]}""",
            """{"id":"a","name":"F","leaving":[{"id":"n","name":"N"}]}""",
            """[]""",
        ).forEach { assertTrue(it, refused(it)) }
    }
}

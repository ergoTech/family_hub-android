package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The module models of `fh:ios/HubKit/Tests/HubKitTests/Models/ModuleAccessTests.swift` (decoding) and
 * `ModelDecodingTests.swift` (`anAccountWithModulesAsTheMocksAnswerIt`, `aStepSetupStateWithASealingKey`,
 * `labelsPickTheWebsWay`, `connectionsInEveryForm` for the status), family-hub v1.11.0.
 */
class ModuleModelsTest {
    private fun module(extra: String): String =
        """{"id":"school","name":"School","description":"","enabled":true,"configured":true,"healthy":true$extra}"""

    private fun account(modules: String): Account =
        HubJson.decode(AccountJson, """{"id":"acc_a","name":"F","members":[],"invites":[],"leaving":[],"modules":[$modules]}""".encodeToByteArray())

    private fun access(extra: String): ModuleAccess? = account(module(extra)).modules.single().access

    private fun <T> read(strategy: kotlinx.serialization.DeserializationStrategy<T>, json: String): T =
        HubJson.decode(strategy, json.encodeToByteArray())

    private fun refused(strategy: kotlinx.serialization.DeserializationStrategy<*>, json: String): Boolean =
        runCatching { read(strategy, json) }.exceptionOrNull() is IllegalArgumentException

    // ModuleAccessTests: decoding

    @Test
    fun aModuleWithoutAccessHasNone() {
        assertNull(access(""))
        assertNull(access(""","access":null"""))
    }

    @Test
    fun theTwoModesDecode() {
        assertEquals(ModuleAccess.All, access(""","access":{"mode":"all"}"""))
        assertEquals(
            ModuleAccess.selected(listOf("per_bob", "per_dana")),
            access(""","access":{"mode":"selected","people":["per_bob","per_dana"]}"""),
        )
        assertEquals(ModuleAccess.selected(emptyList()), access(""","access":{"mode":"selected"}"""))
        assertEquals(ModuleAccess.All, access(""","access":{"mode":"all","people":["per_bob"]}"""))
    }

    @Test
    fun anAccessThisAppCannotReadIsNoneAndNeverFailsTheAccount() {
        assertNull(access(""","access":{"mode":"owner_only"}"""))
        assertNull(access(""","access":{"mode":"selected","people":"per_bob"}"""))
        assertNull(access(""","access":"all""""))
        val both = account(
            module(""","access":{"mode":"later"}""") + "," + module(""","access":{"mode":"all"}""").replace("school", "photos"),
        )
        assertEquals(listOf(null, ModuleAccess.All), both.modules.map { it.access })
    }

    @Test
    fun theConstructorHasNoAccessByDefaultAndAllListsNobody() {
        assertNull(AccountModule("a", "A", "", enabled = true, configured = true, healthy = true, mcpUrl = "").access)
        assertTrue(runCatching { ModuleAccess(ModuleAccess.Mode.All, listOf("per_bob")) }.isFailure)
    }

    // The access body

    @Test
    fun theBodyPutsTheModeAndOnlySelectedSendsPeople() {
        fun body(a: ModuleAccess) = ModuleJson.accessBody(a).toString()
        assertEquals("""{"mode":"selected","people":["per_bob"]}""", body(ModuleAccess.selected(listOf("per_bob"))))
        assertEquals("""{"mode":"selected","people":[]}""", body(ModuleAccess.selected(emptyList())))
        assertEquals("""{"mode":"all"}""", body(ModuleAccess.All))
    }

    // The account's modules

    @Test
    fun aModuleWithSetupStepsAndErrorTexts() {
        val notes = account(
            """{"id":"notes","name":"Notes","description":"...","enabled":true,"configured":false,"healthy":true,
              "mcp_url":"https://hub.example.org/mcp/notes","setup_scope":"person",
              "setup_steps":[{"id":"login","note":{"uk":"Пошта","en":"Email"}},{"id":"code"}],
              "setup_errors":{"invalid_code":{"uk":"Код не підійшов.","en":"That code didn't work."}}}""",
        ).modules.single()
        assertTrue(notes.isPersonal)
        assertEquals(listOf("login", "code"), notes.setupSteps.map { it.id })
        assertEquals("Email", notes.setupSteps[0].note?.text("en"))
        assertNull(notes.setupSteps[1].note)
        assertEquals("That code didn't work.", notes.setupErrors["invalid_code"]?.text("en"))
        // Go's null lists and missing maps.
        val bare = account(module(""","setup_steps":null,"setup_errors":null""")).modules.single()
        assertTrue(bare.setupSteps.isEmpty() && bare.setupErrors.isEmpty())
    }

    @Test
    fun hasSetupIsReadAndKeptByTheSnapshotAndAnOlderHubSaysNothing() {
        val none = account(module(""","has_setup":false""")).modules.single()
        assertEquals(false, none.hasSetup)
        assertFalse(none.showsSetup)
        assertTrue(account(module(""","has_setup":true""")).modules.single().showsSetup)
        // A hub before v1.24.0 does not say: the module keeps its Setup row.
        val older = account(module("")).modules.single()
        assertNull(older.hasSetup)
        assertTrue(older.showsSetup)
        // Of another type, it is not said either, and the account still reads.
        assertNull(account(module(""","has_setup":"no"""")).modules.single().hasSetup)
        // The snapshot writes it back as the hub sent it, and leaves it out when the hub did.
        fun again(m: Account) = HubJson.decode(AccountJson, AccountJson.write(m).toString().encodeToByteArray()).modules.single().hasSetup
        assertEquals(false, again(account(module(""","has_setup":false"""))))
        assertNull(again(account(module(""))))
    }

    @Test
    fun aSetupStepOrErrorOfTheWrongShapeFailsTheAccount() {
        assertTrue(refused(AccountJson, """{"id":"a","name":"F","modules":[${module(""","setup_steps":[5]""")}]}"""))
        assertTrue(refused(AccountJson, """{"id":"a","name":"F","modules":[${module(""","setup_steps":[{"note":"x"}]""")}]}"""))
        assertTrue(refused(AccountJson, """{"id":"a","name":"F","modules":[${module(""","setup_errors":{"e":5}""")}]}"""))
        assertTrue(refused(AccountJson, """{"id":"a","name":"F","modules":[${module(""","setup_errors":[]""")}]}"""))
    }

    // SetupState

    @Test
    fun aStepSetupStateWithASealingKey() {
        val s = read(
            SetupStateJson,
            """{"fields":[{"key":"login","label":{"uk":"Пошта","en":"Email"},"type":"text","required":true,"set":true,"step":"login"},
                          {"key":"code","label":{"uk":"Код","en":"Code"},"type":"text","required":true,"set":false,"step":"code"},
                          {"key":"password","label":"Password","type":"sealed","required":false,"set":false,"step":"code",
                           "autocomplete":"current-password","seal":"module"},
                          {"key":"when","label":"When","type":"datetime","required":false,"set":false},
                          {"key":"x","label":"X","type":"hologram","required":false,"set":false}],
              "configured":false,"error":"invalid_code","step":"code",
              "key":{"kid":"test-only-key-1","alg":"RSA-OAEP-256","spki":"MIIB"},
              "note":{"uk":"Введіть код","en":"Enter the code"},"error_text":{"uk":"Код не підійшов.","en":"That code didn't work."}}""",
        )
        assertEquals(
            listOf(SetupFieldType.Text, SetupFieldType.Text, SetupFieldType.Sealed, SetupFieldType.Datetime, SetupFieldType.Other("hologram")),
            s.fields.map { it.type },
        )
        assertEquals("Password", s.fields[2].label.text("de"))
        assertEquals("current-password", s.fields[2].autocomplete)
        assertEquals("module", s.fields[2].seal)
        assertEquals("code", s.fields[1].step)
        assertTrue(s.fields[0].set && !s.fields[1].set && s.fields[0].required)
        assertEquals("test-only-key-1", s.key?.kid)
        assertEquals("RSA-OAEP-256", s.key?.alg)
        assertEquals("Введіть код", s.note?.text("uk"))
        assertEquals("That code didn't work.", s.errorText?.text("pl"))
        assertEquals("invalid_code", s.error)
        assertEquals("code", s.step)
        val simple = read(SetupStateJson, """{"fields":null,"configured":true}""")
        assertTrue(simple.fields.isEmpty() && simple.key == null && simple.step == null && simple.error == null)
    }

    @Test
    fun aWaitingStepCarriesItsCodesAndOnlyValidOnesAreShown() {
        val s = read(
            SetupStateJson,
            """{"fields":[{"key":"phone","label":"Phone","type":"text","required":true,"set":true,"step":"phone"},
                          {"key":"pairing_code","label":"Code","type":"code","required":false,"set":false,"step":"pair"}],
              "configured":false,"step":"pair","codes":{"pairing_code":"ABCD-1234","bad":"abc-1"}}""",
        )
        assertEquals(listOf(SetupFieldType.Text, SetupFieldType.Code), s.fields.map { it.type })
        assertEquals("code", SetupFieldType.Code.wire)
        assertEquals("ABCD-1234", s.code("pairing_code"))
        // A value that is not of the code form is left out.
        assertEquals(mapOf("pairing_code" to "ABCD-1234"), s.codes)
        assertNull("not of the code form", s.code("bad"))
        assertNull("no code for it", s.code("phone"))
        // Without codes (and from an older hub) there are none.
        assertTrue(read(SetupStateJson, """{"fields":[],"configured":false}""").codes.isEmpty())
        assertTrue(read(SetupStateJson, """{"fields":[],"configured":false,"codes":null}""").codes.isEmpty())
        // Codes this app cannot read are none (as in Swift), and the state still reads.
        assertTrue(read(SetupStateJson, """{"fields":[],"configured":false,"codes":["A"]}""").codes.isEmpty())
        assertTrue(read(SetupStateJson, """{"fields":[],"configured":false,"codes":{"a":5}}""").codes.isEmpty())
    }

    @Test
    fun aSetupCodeIsTheContractsForm() {
        for (good in listOf("A", "7", "ABCD-1234", "A-B-C", "X".repeat(SetupCode.MAX), "123456")) {
            assertTrue(good, SetupCode.isValid(good))
        }
        for (bad in listOf("", "-A", "A-", "-", "abcd", "AB CD", "AB_CD", "ÄB", "X".repeat(SetupCode.MAX + 1), "AB\n")) {
            assertFalse(bad, SetupCode.isValid(bad))
        }
        assertEquals(32, SetupCode.MAX)
        assertEquals(3, SetupCode.WAIT_SECONDS)
    }

    @Test
    fun aSetupStateThatIsMissingWhatItNeedsIsRefused() {
        listOf(
            """{"fields":[]}""",
            """{"fields":[],"configured":"yes"}""",
            """{"fields":[{"key":"a","label":"A","type":"text","required":true}],"configured":true}""",
            """{"fields":[{"label":"A","type":"text","required":true,"set":true}],"configured":true}""",
            """{"fields":[{"key":"a","type":"text","required":true,"set":true}],"configured":true}""",
            """{"fields":[],"configured":true,"key":{"kid":"k","alg":"RSA-OAEP-256"}}""",
            """{"fields":[],"configured":true,"step":5}""",
            """[]""",
        ).forEach { assertTrue(it, refused(SetupStateJson, it)) }
    }

    @Test
    fun aSetupFieldsHelpLineIsOptionalAndFallsBackByLanguage() {
        fun help(extra: String) = read(
            SetupStateJson,
            """{"fields":[{"key":"a","label":"A","type":"text","required":true,"set":false$extra}],"configured":false}""",
        ).fields.single().help

        val both = help(""","help":{"en":"Your login","uk":"help-uk"}""")
        assertEquals("help-uk", both?.text("uk"))
        // No text in the person's language: English, as Swift's `LocalizedText.text` picks it.
        assertEquals("Your login", both?.text("de"))
        assertEquals("Plain", help(""","help":"Plain"""")?.text("de"))
        assertNull(help(""))
        assertNull(help(""","help":null"""))
        // A line that does not decode leaves the field without one, and the state readable.
        assertNull(help(""","help":5"""))
        assertNull(help(""","help":{"en":5}"""))
    }

    @Test
    fun theSetupBodyCarriesTheValues() {
        assertEquals(
            """{"values":{"login":"a","password":""}}""",
            ModuleJson.setupBody(linkedMapOf("login" to "a", "password" to "")).toString(),
        )
        assertEquals("""{"values":{}}""", ModuleJson.setupBody(emptyMap()).toString())
    }

    // LocalizedText

    @Test
    fun aLabelFallsBackToEnglishThenToTheFirstByKey() {
        val l = LocalizedText(mapOf("uk" to "Пошта", "en" to "Email", "de" to "E-Mail"))
        assertEquals("E-Mail", l.text("de"))
        assertEquals("Email", l.text("fr"))
        assertEquals("Пошта", LocalizedText(mapOf("uk" to "Пошта")).text("fr"))
        assertEquals("Posta", LocalizedText(mapOf("pl" to "Poczta", "it" to "Posta")).text("en"))
        assertEquals("no language is preferred", "E-Mail", LocalizedText(mapOf("ru" to "x", "de" to "E-Mail")).text("fr"))
        assertEquals("Login", LocalizedText.plain("Login").text("uk"))
        assertEquals("", LocalizedText(emptyMap()).text("en"))
    }

    @Test
    fun aTextIsAStringOrAMapOfStrings() {
        assertEquals(LocalizedText.plain("x"), ModuleJson.localizedText(HubJson.parse("\"x\"")))
        assertEquals(LocalizedText(mapOf("en" to "x")), ModuleJson.localizedText(HubJson.parse("""{"en":"x"}""")))
        assertTrue(runCatching { ModuleJson.localizedText(HubJson.parse("5")) }.isFailure)
        assertTrue(runCatching { ModuleJson.localizedText(HubJson.parse("""{"en":5}""")) }.isFailure)
        assertTrue(runCatching { ModuleJson.localizedText(HubJson.parse("[]")) }.isFailure)
    }

    // ModuleStatus

    @Test
    fun theStatusOfAModule() {
        val s = read(ModuleStatusJson, """{"configured":true,"healthy":false,"detail":"The portal does not answer (HTTP 503)."}""")
        assertTrue(s.configured)
        assertFalse(s.healthy)
        assertEquals("The portal does not answer (HTTP 503).", s.detail)
        assertNull(read(ModuleStatusJson, """{"configured":true,"healthy":true}""").detail)
        assertNull(read(ModuleStatusJson, """{"configured":true,"healthy":true,"detail":null}""").detail)
        assertTrue(refused(ModuleStatusJson, """{"configured":true}"""))
        assertTrue(refused(ModuleStatusJson, """{"configured":"true","healthy":true}"""))
    }

    // The answer of the access PUT and the icon list

    @Test
    fun theAccessAnswerAndTheIconList() {
        assertEquals(ModuleAccess.selected(listOf("per_bob")), read(ModuleAccessJson, """{"mode":"selected","people":["per_bob"]}"""))
        // The answer of the route must be readable: an unknown mode is an error here, unlike in the account.
        assertTrue(refused(ModuleAccessJson, """{"mode":"owner_only"}"""))
        assertEquals(mapOf("school" to "98f7e2d3ca0c09d2"), read(IconHashesJson, """{"school":"98f7e2d3ca0c09d2"}"""))
        assertEquals(emptyMap<String, String>(), read(IconHashesJson, "null"))
        assertEquals(emptyMap<String, String>(), read(IconHashesJson, "{}"))
        assertTrue(refused(IconHashesJson, """{"school":5}"""))
        assertTrue(refused(IconHashesJson, "[]"))
    }
}

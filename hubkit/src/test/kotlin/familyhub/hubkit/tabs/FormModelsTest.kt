package familyhub.hubkit.tabs

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.FormPins
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupFieldType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Module forms on the wire: the cases of `FormModelsTests.swift` (family-hub v1.16.0), and of
 * `DeviceFormTests.swift` and `FormSealPinsTests.swift` (family-hub v1.23.0);
 * the client rule, autofill and datetime ones are in [FormRulesTest].
 */
class FormModelsTest {
    private fun form(json: String): ModuleForm = FormJson.form(Json.parseToJsonElement(json))

    private fun text(value: String) = LocalizedText(mapOf("en" to value))

    @Test
    fun aDocumentReadsItsOwnActionsAndAFormActionAndABlankFormIsNone() {
        val document = TabJson.document(
            Json.parseToJsonElement(
                """
                {"version":1,"title":"Reminders",
                 "actions":[{"id":"add","title":"Add","form":"new_reminder"},{"id":"clear","title":"Clear","confirm":"Clear all?","form":""}],
                 "sections":[{"id":"today","rows":[{"id":"r1","title":"Call the school",
                   "actions":[{"id":"edit","title":"Edit","form":"new_reminder"},
                              {"id":"delete","title":"Delete","style":"destructive","confirm":"Delete it?"}]}]}]}
                """,
            ),
        )
        assertEquals(
            listOf(TabAction("add", "Add", form = "new_reminder"), TabAction("clear", "Clear", confirm = "Clear all?")),
            document.actions,
        )
        assertEquals(listOf("new_reminder", null), document.sections[0].rows[0].actions.map { it.form })
    }

    /** DESIGN.md §8.9's answer of the hub, with a key of a newer contract. */
    private val hubsForm = """
        {"id":"site_login","title":{"en":"Add a login","pl":"Dodaj login"},"description":{"en":"For the portal."},
         "submit":{"en":"Add"},
         "fields":[{"key":"site","label":{"en":"Site"},"type":"text","required":true,"autocomplete":"url","value":"https://example.com"},
                   {"key":"login","label":{"en":"Login"},"type":"text","required":false,"autocomplete":"username"},
                   {"key":"password","label":{"en":"Password"},"type":"sealed","required":true,"autocomplete":"current-password"},
                   {"key":"when","label":{"en":"When"},"type":"datetime","value":"2026-12-12T09:00+01:00"}],
         "key":{"kid":"k1","alg":"RSA-OAEP-256","spki":"AAAA"},"notice":"Changes reach every device.","future":1}
    """

    @Test
    fun theHubsFormDecodes() {
        val form = form(hubsForm)
        assertEquals("site_login", form.id)
        assertEquals("Dodaj login", form.title.text("pl"))
        assertEquals("Add a login", form.title.text("de"))
        assertEquals("For the portal.", form.description?.text("en"))
        assertEquals("Add", form.submit?.text("en"))
        assertEquals(listOf("site", "login", "password", "when"), form.fields.map { it.key })
        assertEquals(
            listOf(SetupFieldType.Text, SetupFieldType.Text, SetupFieldType.Sealed, SetupFieldType.Datetime),
            form.fields.map { it.type },
        )
        assertEquals(listOf(true, false, true, false), form.fields.map { it.required })
        assertEquals(listOf("url", "username", "current-password", null), form.fields.map { it.autocomplete })
        assertEquals(listOf("https://example.com", null, null, "2026-12-12T09:00+01:00"), form.fields.map { it.value })
        assertEquals(SealKey("k1", "RSA-OAEP-256", "AAAA"), form.key)
        assertEquals("Changes reach every device.", form.notice)
        assertTrue(form.isDrawable)

        val bare = form("""{"id":"f","title":{"en":"F"},"fields":[{"key":"a","label":{"en":"A"},"type":"text"}]}""")
        assertTrue(bare.description == null && bare.submit == null && bare.key == null && bare.notice == null)
        assertTrue(!bare.fields[0].required && bare.fields[0].autocomplete == null && bare.fields[0].value == null)

        val empty = form("""{"id":"f","fields":null,"notice":""}""")
        assertTrue(empty.fields.isEmpty() && empty.notice == null && empty.title.values.isEmpty())
    }

    @Test
    fun aTextFieldMayScanAndPinAReceiver() {
        val form = form(
            """
            {"id":"pair","title":{"en":"Pair"},"fields":[
              {"key":"code","label":{"en":"Code from the Mac"},"type":"text","required":true,"scan":"qr","pins":"receiver"},
              {"key":"note","label":{"en":"Note"},"type":"text","scan":"barcode","pins":"other"},
              {"key":"secret","label":{"en":"Secret"},"type":"secret","scan":"qr","pins":"receiver"}]}
            """,
        )
        assertTrue("scan and pins never make a form undrawable", form.isDrawable)
        assertEquals(listOf(true, false, false), form.fields.map { it.scansQR })
        assertEquals(listOf(true, false, false), form.fields.map { it.pinsReceiver })
        assertEquals("code", form.pinsField?.key)
    }

    @Test
    fun theNewTypesCarryTheirOptionsAndHelp() {
        val form = form(
            """
            {"id":"f","title":{"en":"F"},"fields":[
              {"key":"icon","label":{"en":"Icon"},"type":"emoji","help":{"en":"One emoji."}},
              {"key":"body","label":{"en":"Body"},"type":"textarea","help":7},
              {"key":"kind","label":{"en":"Kind"},"type":"choice","options":[{"id":"a","label":"A","emoji":"🅰️"},{"id":"b","label":"B"}]},
              {"key":"who","label":{"en":"Who"},"type":"people","options":[{"id":"p1","label":"Alice","initial":"A","me":true,"color":3}]}]}
            """,
        )
        assertTrue(form.isDrawable)
        assertEquals("One emoji.", form.fields[0].help?.text("en"))
        assertNull("a help this app cannot read is none", form.fields[1].help)
        assertEquals(listOf(FormOption("a", "A", emoji = "🅰️"), FormOption("b", "B")), form.fields[2].options)
        assertEquals(listOf(FormOption("p1", "Alice", initial = "A", me = true, color = 3)), form.fields[3].options)
    }

    @Test
    fun aFormDrawsOnlyWhatItKnowsAndKeysThatAreUnique() {
        fun one(type: SetupFieldType, seal: String? = null, key: String = "x") =
            ModuleForm("f", text("F"), fields = listOf(FormField(key, text("X"), type, seal = seal)))
        assertTrue(one(SetupFieldType.Sealed, "module").isDrawable)
        assertTrue(one(SetupFieldType.Sealed, "device").isDrawable)
        assertTrue(one(SetupFieldType.Sealed, "device").sealsToDevice)
        assertFalse(one(SetupFieldType.Sealed, "elsewhere").isDrawable)
        assertFalse(one(SetupFieldType.Other("color")).isDrawable)
        assertFalse(one(SetupFieldType.Text, key = "Bad").isDrawable)
        val twin = one(SetupFieldType.Text).fields
        assertFalse(ModuleForm("f", text("F"), fields = twin + twin).isDrawable)
        // The types of the tab redesign are a form's only, never a setup step's.
        for (type in listOf(SetupFieldType.Textarea, SetupFieldType.Emoji, SetupFieldType.Choice, SetupFieldType.People)) {
            assertTrue(FieldRule.isDrawableInForm(type, null))
            assertFalse(FieldRule.isDrawable(type, null))
        }
    }

    @Test
    fun theRequestCarriesTheValuesAndTheOpener() {
        val request = FormRequest(
            mapOf("site" to "https://example.com", "password" to "sealed.v1.k1.x"),
            TabActionRequest("today", "r1", "edit"),
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"values":{"site":"https://example.com","password":"sealed.v1.k1.x"},"section":"today","row":"r1","action":"edit"}""",
            ),
            FormJson.requestBody(request),
        )
    }

    @Test
    fun formRefusalsCarryTheirFieldAndCode() {
        fun details(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })
        val refused = HubError(
            HubErrorCode.FormRefused, 422, "The form expired. Send it again.",
            details = details("field" to "password", "code" to "key_expired"),
        )
        assertEquals("The form expired. Send it again.", refused.refusal)
        assertEquals("password", refused.refusalField)
        assertEquals("key_expired", refused.refusalCode)
        val plain = HubError(HubErrorCode.FormRefused, 422, "No.")
        assertTrue(plain.refusalField == null && plain.refusalCode == null)
        val other = HubError(HubErrorCode.Invalid, 400, "x", details = details("field" to "a"))
        assertTrue("only a module's refusal is its words", other.refusal == null && other.refusalField == null)
        assertEquals(HubErrorCode.FormRefused, HubErrorCode.fromWire("form_refused"))
    }

    @Test
    fun anEmojiFieldTakesOneEmoji() {
        for (ok in listOf("", "🥛", "👩‍🚀", "🇵🇱", "❤️", "👍🏽")) assertTrue(ok, FormEmoji.isValid(ok))
        for (bad in listOf("a", "ж", "1️⃣", "🥛 ", "\u202E🥛", "👨‍👩‍👧")) assertFalse(bad, FormEmoji.isValid(bad))
        assertEquals("🍎", FormEmoji.pick("", "🍎"))
        assertEquals("the new emoji replaces the old", "🍎", FormEmoji.pick("🥛", "🥛🍎"))
        assertEquals("also typed before it", "🍎", FormEmoji.pick("🥛", "🍎🥛"))
        assertEquals("a joined sequence is one emoji", "👩‍🚀", FormEmoji.pick("🥛", "🥛👩‍🚀"))
        assertEquals("letters are not taken", "🥛", FormEmoji.pick("🥛", "🥛a"))
        assertEquals("", FormEmoji.pick("", "abc"))
        assertEquals("erased", "", FormEmoji.pick("🥛", ""))
    }

    @Test
    fun onlyAFormThatIsOneRequiredScanFieldHasTheScanLayout() {
        fun field(
            key: String = "code",
            required: Boolean = true,
            scan: String? = "qr",
            pins: String? = null,
            type: SetupFieldType = SetupFieldType.Text,
        ) = FormField(key, LocalizedText(mapOf("en" to "Code")), type, required = required, scan = scan, pins = pins)
        fun layout(vararg fields: FormField) =
            ModuleForm("pair", LocalizedText(mapOf("en" to "Pair")), fields = fields.toList()).scanLayoutField?.key

        assertEquals("code", layout(field()))
        assertEquals("a receiver's code too", "code", layout(field(pins = "receiver")))
        assertNull("an optional code", layout(field(required = false)))
        assertNull("no scan", layout(field(scan = null)))
        assertNull("not a text field", layout(field(type = SetupFieldType.Secret)))
        assertNull("another field beside it", layout(field(), field(key = "name", scan = null)))
        assertNull(layout())
    }

    // Fields sealed to the device

    private fun sealedForm(extra: String = "", fields: String = "") = form(
        """
        {"id":"add","title":{"en":"Add a login"},
         "fields":[{"key":"site","label":{"en":"Site"},"type":"text","required":true,"autocomplete":"url"},
                   {"key":"login","label":{"en":"Login"},"type":"text","required":false,"autocomplete":"username"},
                   {"key":"password","label":{"en":"Password"},"type":"sealed","required":true,"seal":"device",
                    "autocomplete":"current-password"}$fields],
         "notice":"Only your phone opens it."$extra}
        """,
    )

    @Test
    fun theFormReadsTheKeyIdsTheHubTakesAndTheStoredBundle() {
        val form = sealedForm(""","device":{"agree":["mJ0v3iO1h0Qmfq0bS7m0vA"]},"bundle":{"form":"add","value":"dsealed.v2.a.b.c"}""")
        assertEquals(FormDevice(listOf("mJ0v3iO1h0Qmfq0bS7m0vA")), form.device)
        assertEquals(FormBundle("add", "dsealed.v2.a.b.c"), form.bundle)
        assertTrue(form.sealsToDevice && form.isDrawable)
        assertEquals(setOf("password"), form.deviceFieldKeys)
        assertEquals(FormDevice(emptyList()), sealedForm(""","device":{"agree":null}""").device)
        assertNull("a hub that predates such forms", sealedForm().device)
        assertNull(sealedForm().bundle)
        assertNull("a bundle that does not read is none", sealedForm(""","bundle":{"form":"add","value":1}""").bundle)
    }

    @Test
    fun theBundlePartsAreTheDeviceValuesAndTheBoundText() {
        val values = mapOf("site" to "https://login.example.com", "login" to "", "password" to "hunter2", "stray" to "x")
        val parts = sealedForm().bundleParts(values)
        assertEquals(mapOf("password" to "hunter2"), parts.values)
        assertEquals("no empty text, no unknown key", mapOf("site" to "https://login.example.com"), parts.bound)
        assertTrue(sealedForm().bundleParts(values - "password").values.isEmpty())
    }

    @Test
    fun aKeyTwoFieldsShareIsNeverDrawnPrefilledOrBound() {
        val after = sealedForm(fields = """,{"key":"password","label":{"en":"Again"},"type":"text"}""")
        for (form in listOf(after, after.copy(fields = after.fields.reversed()))) {
            assertFalse(form.isDrawable)
            assertFalse(SealedPrefill.takesPrefill(form))
            val parts = form.bundleParts(mapOf("site" to "https://a.example", "password" to "hunter2"))
            assertEquals(mapOf("password" to "hunter2"), parts.values)
            assertEquals(mapOf("site" to "https://a.example"), parts.bound)
        }
    }

    @Test
    fun everyWayAFieldStopsBeingSealedToTheDeviceIsCaught() {
        val origin = HubOrigin.parse("https://hub.example.org")!!
        fun form(type: SetupFieldType, seal: String?, key: String = "password") =
            ModuleForm("add", text("Add"), fields = listOf(FormField(key, text("Password"), type, seal = seal)))
        val seals = FormPins()
        fun missing(form: ModuleForm) = seals.missing(form.deviceFieldKeys, origin, "vault", "add")
        repeat(2) { assertEquals(emptyList<String>(), missing(form(SetupFieldType.Sealed, "device"))) }
        val weaker = listOf(
            form(SetupFieldType.Secret, null), form(SetupFieldType.Text, null), form(SetupFieldType.Sealed, null),
            form(SetupFieldType.Sealed, "module"), form(SetupFieldType.Sealed, "elsewhere"),
            form(SetupFieldType.Sealed, "device", key = "pass"),
        )
        for (form in weaker) assertEquals("$form", listOf("password"), missing(form))
    }

    @Test
    fun theRequestCarriesTheBundleOnlyWhenThereIsOne() {
        fun body(bundle: String?) =
            FormJson.requestBody(FormRequest(mapOf("site" to "x"), TabActionRequest.document("add"), bundle))
        assertEquals(JsonPrimitive("dsealed.v2.k.c.s"), body("dsealed.v2.k.c.s")["bundle"])
        for (none in listOf(null, "")) assertEquals(setOf("values", "section", "row", "action"), body(none).keys)
    }
}

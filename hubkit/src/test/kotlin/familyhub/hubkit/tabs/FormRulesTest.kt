package familyhub.hubkit.tabs

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The rules of a form's fields: what is drawn, how a field is entered, the scheme an address gets and the `datetime`
 * value (`AutocompleteRulesTests` and `FormModelsTests` of `fh:ios/HubKit/Tests/HubKitTests/Tabs/`, family-hub v1.11.0).
 */
class FormRulesTest {
    private val types = listOf(SetupFieldType.Text, SetupFieldType.Secret, SetupFieldType.Sealed)

    private fun field(type: SetupFieldType, seal: String? = null) =
        SetupField("x", LocalizedText.plain("X"), type, required = false, set = false, seal = seal)

    // The client rule

    @Test
    fun anUnknownTypeOrSealIsNotDrawn() {
        for (type in listOf("text", "secret", "sealed", "datetime")) {
            assertTrue(type, FieldRule.isDrawable(SetupFieldType.fromWire(type), null))
        }
        val color = SetupFieldType.fromWire("color")
        assertEquals(SetupFieldType.Other("color"), color)
        assertFalse(FieldRule.isDrawable(color, null))
        assertTrue("module is today's sealing", FieldRule.isDrawable(SetupFieldType.Sealed, "module"))
        for (seal in listOf("device", "", "Module", "module ")) {
            assertFalse(seal, FieldRule.isDrawable(SetupFieldType.Sealed, seal))
        }
        // A setup step follows the same rule.
        val known = field(SetupFieldType.Text)
        val newer = field(SetupFieldType.fromWire("fingerprint"))
        assertFalse(FieldRule.isDrawable(listOf(known, newer)))
        assertTrue(FieldRule.isDrawable(listOf(known)))
        assertFalse(FieldRule.isDrawable(listOf(field(SetupFieldType.Sealed, "device"))))
    }

    @Test
    fun keysMustBeUniqueAndOfTheKeyForm() {
        assertTrue(FieldRule.validKeys(listOf("login", "password", "a1_b", "x".repeat(32))))
        assertTrue(FieldRule.validKeys(emptyList()))
        assertFalse("a repeated key", FieldRule.validKeys(listOf("login", "login")))
        for (bad in listOf("", "Login", "1login", "_login", "log-in", "log in", "x".repeat(33), "логін", "login\n")) {
            assertFalse("'$bad'", FieldRule.validKeys(listOf(bad)))
        }
        fun named(key: String) = SetupField(key, LocalizedText.plain("X"), SetupFieldType.Text, required = false, set = false)
        assertTrue(FieldRule.isDrawable(listOf(named("a"), named("b"))))
        assertFalse(FieldRule.isDrawable(listOf(named("a"), named("a"))))
        assertFalse(FieldRule.isDrawable(listOf(named("A"))))
    }

    @Test
    fun aFormDrawsAFieldSealedToTheDeviceAndASetupDoesNot() {
        assertTrue(FieldRule.isDrawableInForm(SetupFieldType.Sealed, "device"))
        assertFalse(FieldRule.isDrawable(SetupFieldType.Sealed, "device"))
        assertFalse(FieldRule.isDrawableInForm(SetupFieldType.Text, "device"))
        assertFalse(FieldRule.isDrawableInForm(SetupFieldType.Other("color"), null))
    }

    @Test
    fun aCodeIsDrawnInASetupStepAndNeverInAForm() {
        assertEquals(SetupFieldType.Code, SetupFieldType.fromWire("code"))
        assertTrue(FieldRule.isDrawable(SetupFieldType.Code, null))
        assertTrue(FieldRule.isDrawable(listOf(field(SetupFieldType.Code))))
        assertFalse(FieldRule.isDrawableInForm(SetupFieldType.Code, null))
    }

    // Secure entry, prompts, addresses

    @Test
    fun onlyPasswordsAndPlainSecretsAreEnteredAsDots() {
        for (token in listOf("current-password", "new-password", "one-time-code")) {
            for (type in types) assertTrue("$token as $type", Autocomplete.isSecureEntry(type, token))
        }
        assertTrue(Autocomplete.isSecureEntry(SetupFieldType.Secret, null))
        assertTrue(Autocomplete.isSecureEntry(SetupFieldType.Sealed, null))
        assertTrue("an unknown token is no token", Autocomplete.isSecureEntry(SetupFieldType.Sealed, "cc-number"))
        for (token in listOf("username", "email", "tel", "url", "name", "given-name", "postal-code", "bday")) {
            assertFalse("a sealed $token is visible", Autocomplete.isSecureEntry(SetupFieldType.Sealed, token))
            assertFalse(Autocomplete.isSecureEntry(SetupFieldType.Secret, token))
        }
        assertFalse(Autocomplete.isSecureEntry(SetupFieldType.Text, null))
        assertFalse(Autocomplete.isSecureEntry(SetupFieldType.Text, "username"))
        assertFalse(Autocomplete.isSecureEntry(SetupFieldType.Datetime, null))
    }

    @Test
    fun anEmptyFieldPromptsByItsToken() {
        for (token in listOf("username", "email", "tel", "current-password", "new-password")) {
            assertEquals(token, Autocomplete.Prompt.PASSWORDS, Autocomplete.prompt(token))
        }
        assertEquals(Autocomplete.Prompt.URL, Autocomplete.prompt("url"))
        assertNull(Autocomplete.prompt(null))
        for (token in listOf("name", "one-time-code", "postal-code", "nonsense")) assertNull(token, Autocomplete.prompt(token))
    }

    @Test
    fun theTokensAreTheContractsSixteen() {
        assertEquals(16, Autocomplete.tokens.size)
        assertTrue("current-password" in Autocomplete.tokens && "username" in Autocomplete.tokens)
    }

    @Test
    fun anAddressWithoutASchemeGetsHttps() {
        fun url(value: String, type: SetupFieldType = SetupFieldType.Text) = Autocomplete.normalized(value, type, "url")
        assertEquals("https://ipko.pl", url("ipko.pl"))
        assertEquals("trimmed", "https://ipko.pl/login", url("  ipko.pl/login "))
        assertEquals("https://localhost:8080", url("localhost:8080"))
        assertEquals("a :// later is no scheme", "https://www.example.com?a=b://c", url("www.example.com?a=b://c"))
        assertEquals("https://ipko.pl", url("https://ipko.pl"))
        assertEquals("the module judges the scheme", "http://example.com", url(" http://example.com "))
        assertEquals("ftp://example.com", url("ftp://example.com"))
        assertEquals("git+ssh://example.com", url("git+ssh://example.com"))
        assertEquals("a scheme starts with a letter", "https://1http://example.com", url("1http://example.com"))
        assertEquals("nothing typed stays nothing", "", url(""))
        assertEquals("nothing typed stays nothing", "   ", url("   "))
        assertEquals("a sealed address too, before it is sealed", "https://ipko.pl", url("ipko.pl", SetupFieldType.Sealed))
    }

    @Test
    fun otherFieldsAreLeftAlone() {
        assertEquals("ipko.pl", Autocomplete.normalized("ipko.pl", SetupFieldType.Text, null))
        assertEquals("ipko.pl", Autocomplete.normalized("ipko.pl", SetupFieldType.Text, "name"))
        assertEquals(" bella ", Autocomplete.normalized(" bella ", SetupFieldType.Sealed, "username"))
        assertEquals(
            "2026-12-12T09:00:00+01:00",
            Autocomplete.normalized("2026-12-12T09:00:00+01:00", SetupFieldType.Datetime, "url"),
        )
    }

    // datetime

    @Test
    fun aDatetimeParsesAsTheContractDoes() {
        val good = listOf(
            "2026-12-12T09:00:00+01:00" to "2026-12-12T08:00:00Z",
            "2026-12-12T09:00+01:00" to "2026-12-12T08:00:00Z",
            "2026-12-12T08:00:30Z" to "2026-12-12T08:00:30Z",
            "2026-12-12T08:00Z" to "2026-12-12T08:00:00Z",
            "2026-03-29T01:59:59-09:30" to "2026-03-29T11:29:59Z",
            "2028-02-29T23:59+14:00" to "2028-02-29T09:59:00Z",
        )
        for ((raw, moment) in good) assertEquals(raw, Instant.parse(moment), FormDatetime.parse(raw))
        val bad = listOf(
            "", " ", "2026-12-12", "09:00", "2026-12-12T09:00", "2026-12-12T09:00:00", "2026-12-12 09:00:00+01:00",
            "2026-12-12t09:00:00+01:00", "2026-12-12T09:00:00z", "2026-12-12T09:00:00.5+01:00",
            "2026-12-12T09:00:00+0100", "2026-12-12T09:00:00+01", "2026-12-12T9:00:00+01:00",
            "2026-13-12T09:00:00+01:00", "2026-02-30T09:00:00+01:00", "2027-02-29T09:00:00+01:00",
            "2026-12-12T24:00:00+01:00", "2026-12-12T09:60:00+01:00", "2026-12-12T09:00:60+01:00",
            "2026-12-12T09:00:00+25:00", "2026-12-12T09:00:00+01:00\n", "+2026-12-12T09:00:00+01:00",
            "２０２６-12-12T09:00:00+01:00", "2026-12-12T09:00:00+01:00[CET]", "2026-00-12T09:00Z",
        )
        for (raw in bad) assertNull(raw, FormDatetime.parse(raw))
    }

    @Test
    fun aPickedMomentIsWrittenWithItsZonesOffsetThatDay() {
        val winter = Instant.parse("2026-12-12T08:00:00Z")
        val warsaw = ZoneId.of("Europe/Warsaw")
        assertEquals("2026-12-12T09:00:00+01:00", FormDatetime.format(winter, warsaw))
        assertEquals("summer time", "2026-07-01T09:30:00+02:00", FormDatetime.format(Instant.parse("2026-07-01T07:30:00Z"), warsaw))
        assertEquals("2026-12-12T03:00:00-05:00", FormDatetime.format(winter, ZoneId.of("America/New_York")))
        assertEquals("2026-12-12T13:45:00+05:45", FormDatetime.format(winter, ZoneId.of("Asia/Kathmandu")))
        assertEquals("2026-12-12T08:00:00+00:00", FormDatetime.format(winter, ZoneId.of("UTC")))
        assertEquals("2026-12-12T22:00:00+14:00", FormDatetime.format(winter, ZoneId.of("Pacific/Kiritimati")))
        // A moment with a fraction of a second.
        assertEquals("2026-12-12T09:00:00+01:00", FormDatetime.format(winter.plusMillis(750), warsaw))
    }

    @Test
    fun whatIsWrittenParsesBackToTheSameMomentInEveryZone() {
        // The night Europe leaves summer time.
        val moment = Instant.parse("2026-10-25T00:30:00Z")
        for (id in listOf("Europe/Warsaw", "Europe/Kyiv", "America/Los_Angeles", "Asia/Kolkata", "Australia/Lord_Howe", "UTC")) {
            val zone = ZoneId.of(id)
            for (step in 0 until 6) {
                val date = moment.plusSeconds(step * 1800L)
                val text = FormDatetime.format(date, zone)
                assertNotNull("$id $text", FormDatetime.parse(text))
                assertEquals("$id $text", date, FormDatetime.parse(text))
            }
        }
    }
}

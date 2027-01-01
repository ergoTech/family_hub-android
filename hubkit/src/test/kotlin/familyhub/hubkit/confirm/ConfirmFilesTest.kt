package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What this phone remembers of forms, in files: [FormLabels], [FormPins] and [FormMasks]. */
class ConfirmFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home = HubOrigin.parse("https://hub.example.org")!!
    private val other = HubOrigin.parse("https://second.example.org")!!
    private val file: File get() = folder.root.resolve("confirm/kept.json")

    @Test
    fun theLabelsOfAFormOutliveTheProcessUntilItsHubIsLeft() {
        FormLabels(file).keep(mapOf("site" to "Website", "empty" to ""), home, "vault", "add")
        FormLabels(file).keep(mapOf("site" to "Site"), other, "vault", "add")
        assertEquals(mapOf("site" to "Website"), FormLabels(file).labels(home, "vault", "add"))
        assertEquals(emptyMap<String, String>(), FormLabels(file).labels(home, "vault", "edit"))

        FormLabels(file).deleteAll(home)
        assertEquals(emptyMap<String, String>(), FormLabels(file).labels(home, "vault", "add"))
        assertEquals(mapOf("site" to "Site"), FormLabels(file).labels(other, "vault", "add"))
    }

    @Test
    fun onlyTheLastFormsKeepTheirLabels() {
        val labels = FormLabels()
        repeat(101) { labels.keep(mapOf("a" to "$it"), home, "vault", "form_$it") }
        assertEquals(emptyMap<String, String>(), labels.labels(home, "vault", "form_0"))
        assertEquals(mapOf("a" to "100"), labels.labels(home, "vault", "form_100"))
    }

    @Test
    fun labelsThatDoNotReadCountAsNone() {
        file.parentFile!!.mkdirs()
        file.writeText("not json")
        assertEquals(emptyMap<String, String>(), FormLabels(file).labels(home, "vault", "add"))
    }

    @Test
    fun aFormThatLosesItsReceiverFieldIsNoticedAlsoInAnotherProcess() {
        assertTrue("never had one", FormPins(file).check(emptySet(), home, "vault", "pair"))
        assertTrue(FormPins(file).check(setOf("code"), home, "vault", "pair"))
        assertFalse(FormPins(file).check(emptySet(), home, "vault", "pair"))
        assertFalse("another field is not it", FormPins(file).check(setOf("code2"), home, "vault", "pair"))
        assertTrue("another form", FormPins(file).check(emptySet(), home, "vault", "add"))
        assertTrue("another hub", FormPins(file).check(emptySet(), other, "vault", "pair"))
        assertTrue(FormPins(file).check(setOf("code"), home, "vault", "pair"))

        FormPins(file).deleteAll(home)
        assertTrue("the hub was left", FormPins(file).check(emptySet(), home, "vault", "pair"))
    }

    /** Never "none seen": the form is not drawn. Leaving the hub starts over. */
    @Test
    fun seenFieldsThatDoNotReadAreAFailure() {
        file.parentFile!!.mkdirs()
        file.writeText("not json")
        try {
            FormPins(file).check(setOf("code"), home, "vault", "pair")
            fail("no FormPinsException")
        } catch (_: FormPinsException) {
        }
        FormPins(file).deleteAll(home)
        assertTrue(FormPins(file).check(setOf("code"), home, "vault", "pair"))
    }

    // `FormSealPinsTests.swift` (family-hub v1.23.0); the ways a field stops being sealed are in FormModelsTest.

    @Test
    fun theFieldsSealedToTheDeviceAreRememberedPerHubModuleAndForm() {
        fun missing(now: Set<String>, origin: HubOrigin = home, module: String = "vault", form: String = "add") =
            FormPins(file).missing(now, origin, module, form)
        assertEquals(emptyList<String>(), missing(setOf("password")))
        assertEquals("a new one is remembered too", emptyList<String>(), missing(setOf("pin", "password")))
        assertEquals(emptyList<String>(), missing(setOf("other"), form = "add2"))
        assertEquals(emptyList<String>(), missing(setOf("elsewhere"), origin = other))
        assertEquals(setOf("password", "pin"), FormPins(file).fields(home, "vault", "add"))
        assertEquals(setOf("other"), FormPins(file).fields(home, "vault", "add2"))
        assertEquals(emptySet<String>(), FormPins(file).fields(home, "notes", "add"))

        assertEquals(listOf("password", "pin"), missing(setOf("new")))
        assertEquals("a refused read teaches nothing", setOf("password", "pin"), FormPins(file).fields(home, "vault", "add"))

        FormPins(file).deleteAll(home)
        assertEquals(emptySet<String>(), FormPins(file).fields(home, "vault", "add"))
        assertEquals(setOf("elsewhere"), FormPins(file).fields(other, "vault", "add"))
    }

    // The masking rule of the sealed prefill

    @Test
    fun aFieldOnceDrawnMaskedStaysMasked() {
        val both = setOf("login", "password")
        fun read(masked: Set<String>) = FormMasks(file).read(both, masked, home, "vault")
        assertEquals("no record: masked", both, read(setOf("password")))
        assertEquals("the login was drawn in clear every time", setOf("password"), read(setOf("password")))
        assertEquals("the form asks for a clear password", setOf("password"), read(emptySet()))
        assertEquals(both, read(both))
        assertEquals("the login was masked once", both, read(emptySet()))
        assertEquals("another module", both, FormMasks(file).read(both, emptySet(), home, "notes"))

        FormMasks(file).deleteAll(home)
        assertEquals(both, read(emptySet()))
        assertEquals(emptySet<String>(), read(emptySet()))
    }

    @Test
    fun aMaskRecordThatCannotBeReadOrWrittenMasks() {
        file.parentFile!!.mkdirs()
        file.writeText("not json")
        repeat(2) { assertEquals(setOf("login"), FormMasks(file).read(setOf("login"), emptySet(), home, "vault")) }

        // Its folder is a file: nothing is written, so the key is never seen.
        val nowhere = folder.newFile("plain").resolve("kept.json")
        assertEquals(setOf("login"), FormMasks(nowhere).read(setOf("login"), setOf("login"), home, "vault"))
        assertEquals(setOf("login"), FormMasks(nowhere).read(setOf("login"), emptySet(), home, "vault"))
    }
}

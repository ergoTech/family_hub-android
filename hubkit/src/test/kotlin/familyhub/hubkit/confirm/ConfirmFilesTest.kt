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

/** What this phone remembers of forms for its confirmations, in files: [FormLabels] and [FormPins]. */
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
}

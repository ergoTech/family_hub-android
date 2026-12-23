package familyhub.hubkit.client

import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** The two calls of a module's form against a hub on MockWebServer (`FormsClientTests.swift`, family-hub v1.16.0). */
class HubClientFormsTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    @Test
    fun aFormIsReadWithTheActionThatOpensIt() = runBlocking {
        hub.enqueue(json(200, """{"id":"note","title":{"en":"New note"},"fields":[]}"""))
        val form = client().form("school", "note", "pt-BR", TabActionRequest.document("add_note"))
        assertEquals("note", form.id)
        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("/api/account/modules/school/forms/note", r.url.encodedPath)
        // A document action sends `section` and `row` empty, not left out.
        assertEquals("lang=pt-BR&section=&row=&action=add_note", r.url.query)
        assertEquals(null, r.headers["X-Family-Hub"])
    }

    @Test
    fun aSubmitSendsTheValuesAndReadsTheAnswer() = runBlocking {
        hub.enqueue(json(200, """{"toast":"Saved","confirm":{"id":"c1"}}"""))
        val result = client().submitForm(
            "school", "note", "en", FormRequest(mapOf("text" to "x"), TabActionRequest("notes", "n1", "edit")),
        )
        // `confirm` is a later task's: the toast is what this app shows.
        assertEquals("Saved", result.toast)
        val r = hub.last
        assertEquals("POST", r.method)
        assertEquals("/api/account/modules/school/forms/note", r.url.encodedPath)
        assertEquals("lang=en", r.url.query)
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals(
            Json.parseToJsonElement("""{"values":{"text":"x"},"section":"notes","row":"n1","action":"edit"}"""),
            Json.parseToJsonElement(r.body!!.utf8()),
        )
    }

    @Test
    fun aRefusalCarriesItsSentenceFieldAndCode() = runBlocking {
        hub.enqueue(json(422, """{"error":"form_refused","message":"Pick a time.","field":"when","code":"key_expired"}"""))
        try {
            client().submitForm("school", "note", "en", FormRequest(emptyMap(), TabActionRequest.document("add_note")))
            fail("no error")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.FormRefused, e.code)
            assertEquals("Pick a time.", e.refusal)
            assertEquals("when", e.refusalField)
            assertEquals("key_expired", e.refusalCode)
        }
    }
}

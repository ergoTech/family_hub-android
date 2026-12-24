package familyhub.hubkit.client

import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.ResourceRef
import familyhub.hubkit.models.isBundle
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "all in one" card against a hub on MockWebServer: reading it, and the two calls (`BundleTests` of
 * `fh:ios/HubKit/Tests/HubKitTests/Models/BundleTests.swift`, family-hub v1.17.1).
 */
class HubClientBundleTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private val card = """
        {"name":"Family Hub","mcp_url":"https://hub.example.com/mcp/all","saved":true,"modules":[
          {"id":"notes","name":"Notes","icon":"3f9a1c2b7d4e5f60","selected":true,"new":false,"needs_setup":false},
          {"id":"photos","name":"Photos","selected":false,"new":true,"needs_setup":false},
          {"id":"calendar","name":"Calendar","selected":true,"new":false,"needs_setup":true}]}
    """.trimIndent()

    @Test
    fun theCardIsReadFromTheAccountRoute() = runBlocking {
        hub.enqueue(json(200, card))
        val read = client().bundle()
        assertEquals("GET", hub.last.method)
        assertEquals("/api/account/bundle", hub.last.url.encodedPath)
        assertEquals("Family Hub", read.name)
        assertEquals("https://hub.example.com/mcp/all", read.mcpUrl)
        assertTrue(read.saved)
        assertEquals(listOf("notes", "photos", "calendar"), read.modules.map { it.id })
        assertEquals(listOf("3f9a1c2b7d4e5f60", null, null), read.modules.map { it.icon })
        assertEquals(listOf("photos"), read.modules.filter { it.new && !it.selected }.map { it.id })
        assertEquals(listOf("calendar"), read.modules.filter { it.needsSetup }.map { it.id })
        assertEquals(listOf("notes", "calendar"), read.selectedIds)
    }

    @Test
    fun aCardThatWasNeverSavedMayLeaveOutItsListAndTheMark() = runBlocking {
        val bare = """{"name":"Family Hub","mcp_url":"https://hub.example.com/mcp/all"}"""
        for (answer in listOf(bare, bare.dropLast(1) + ""","saved":false,"modules":null}""", bare.dropLast(1) + ""","modules":[]}""")) {
            hub.enqueue(json(200, answer))
            val read = client().bundle()
            assertFalse(answer, read.saved)
            assertTrue(answer, read.modules.isEmpty())
        }
    }

    @Test
    fun aCardWithoutItsAddressOrWithARowThatDoesNotSayIsABadAnswer() {
        hub.enqueue(json(200, """{"name":"Family Hub","modules":[]}"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().bundle() }.code)
        hub.enqueue(json(200, card.replace(""","new":true""", "")))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().bundle() }.code)
    }

    @Test
    fun theCompleteListIsWrittenAndTheCardComesBack() = runBlocking {
        hub.enqueue(json(200, card))
        val client = client()
        val written = client.setBundle(listOf("notes", "photos"))
        assertEquals("PUT", hub.last.method)
        assertEquals("/api/account/bundle", hub.last.url.encodedPath)
        assertEquals("1", hub.last.headers["X-Family-Hub"])
        assertEquals("""{"modules":["notes","photos"]}""", hub.last.body!!.utf8())
        assertEquals(3, written.modules.size)

        hub.enqueue(json(200, card))
        client.setBundle(emptyList())
        assertEquals("an empty list unticks everything", """{"modules":[]}""", hub.last.body!!.utf8())
    }

    @Test
    fun anOlderHubAnswersNotFoundAndAStepUpIsItsOwnCode() {
        hub.enqueue(json(404, """{"error":"not_found","message":"no such route"}"""))
        assertEquals(HubErrorCode.NotFound, hubError { client().bundle() }.code)
        hub.enqueue(json(403, """{"error":"step_up_required","message":"confirm with your passkey first"}"""))
        assertEquals(HubErrorCode.StepUpRequired, hubError { client().setBundle(listOf("notes")) }.code)
    }

    @Test
    fun aConnectionToTheBundleIsNotAServices() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                [{"grant_id":"grt_1","resource":{"id":"all"},"assistant":"claude","client_name":"Claude",
                  "person":{"id":"per_alice","name":"Alice"}}]
                """.trimIndent(),
            ),
        )
        val resource = client().connections().single().resource
        assertTrue(resource.isBundle)
        assertNull(resource.name)
        assertFalse(ResourceRef("notes").isBundle)
        assertEquals("all", BundleCard.RESOURCE_ID)
    }
}

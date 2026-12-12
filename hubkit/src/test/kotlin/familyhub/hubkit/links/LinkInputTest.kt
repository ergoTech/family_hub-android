package familyhub.hubkit.links

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Scanned and pasted text.
 *
 * `aScannedSetupLinkGoesToSafariUnparsed` is ported from `ios/FamilyHubTests/LinkRoutingTests.swift`
 * (family-hub v1.11.0); the rest of that file drives the app's screens. The other tests are not in the Swift suite:
 * they pin [LinkInput.read]'s outcomes, which Swift covers only through `AppModel.paste`.
 */
class LinkInputTest {
    private val token = "A".repeat(43)

    private fun read(text: String, expected: HubOrigin? = null) = LinkInput.read(text, "familyhub", expected)

    private fun origin(text: String): HubOrigin = HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text")

    @Test
    fun aScannedSetupLinkGoesToTheBrowserUnparsed() {
        val text = "https://hub.example.org/setup#t=${"B".repeat(43)}"
        assertEquals(LinkInput.Outcome.Setup(text), read(text))
        assertEquals(LinkInput.Outcome.NotLink, read("nonsense"))
    }

    @Test
    fun aJoinLinkIsALinkAndAnotherHubsIsRefused() {
        val text = "https://hub.example.org/join#t=$token"
        val link = HubLink.parse(text, "familyhub")
        assertEquals(LinkInput.Outcome.Link(link), read(text))
        assertEquals(LinkInput.Outcome.Link(link), read(text, expected = origin("https://hub.example.org")))
        assertEquals(
            LinkInput.Outcome.OtherHub(origin("https://hub.example.org")),
            read(text, expected = origin("https://other.example.org")),
        )
    }

    /** The inputs of Swift's `aPasteThatIsNotAJoinLinkIsRefused` (LinkRoutingTests): none is a link. */
    @Test
    fun anythingButAJoinLinkIsNotALink() {
        assertEquals(LinkInput.Outcome.NotLink, read("hello"))
        assertEquals(LinkInput.Outcome.NotLink, read("familyhub://open?hub=https://hub.example.org&kind=invite"))
        assertEquals(LinkInput.Outcome.NotLink, read("http://hub.example.org/join#t=$token"))
        val setup = "https://hub.example.org/setup#t=$token"
        assertEquals(LinkInput.Outcome.Setup(setup), read(setup))
    }

    @Test
    fun aSetupLinkIsHttpsWithAHostAndTheSetupPath() {
        assertEquals("https://hub.example.org/setup", LinkInput.setupUrl("  https://hub.example.org/setup\n"))
        assertEquals("HTTPS://hub.example.org/set%75p#t=x", LinkInput.setupUrl("HTTPS://hub.example.org/set%75p#t=x"))
        assertNull(LinkInput.setupUrl("http://hub.example.org/setup"))
        assertNull(LinkInput.setupUrl("https:///setup"))
        assertNull(LinkInput.setupUrl("https://hub.example.org/setup/"))
        assertNull(LinkInput.setupUrl("https://hub.example.org/join#t=$token"))
    }
}

package familyhub.app.model

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import familyhub.hubkit.client.SavedHub as StoredHub

/** What the live environment gives the shell of a saved hub's record. */
class LiveAppEnvironmentTest {
    @Test
    fun aSavedHubGivesTheShellItsOriginNameAndPerson() {
        val stored = StoredHub(
            origin = HubOrigin.parse("https://Hub.Example.org:443/")!!,
            name = "Our family",
            personId = "per_a",
            personName = "Alice",
            lastUsedAt = Instant.ofEpochSecond(1),
        )
        assertEquals(
            SavedHub("https://hub.example.org", "Our family", personId = "per_a", personName = "Alice"),
            stored.forShell(),
        )
    }
}

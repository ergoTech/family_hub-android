package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import java.util.Locale

/**
 * Fake hubs in memory, for the debug launch, previews and tests (`fh:ios/FamilyHub/Model/FakeEnvironment.swift`). A
 * hub it does not hold does not answer. Debug builds only.
 *
 * Only a hub with somebody signed in is a saved hub, as on iOS (`seedFake`): a `signed-out` hub leaves the app with no
 * hub, on the onboarding.
 */
class FakeAppEnvironment(
    val hubs: List<FakeHub>,
    /** The hubs this fake device holds a key for (`knownHubs`). */
    private val known: List<HubOrigin> = emptyList(),
    /** Those of [known] whose key is lost (`lostKeyHubs`). */
    private val lost: Set<HubOrigin> = emptySet(),
    language: () -> String = { Locale.getDefault().toLanguageTag() },
) : AppEnvironment {
    constructor(vararg hubs: FakeHub) : this(hubs.toList())

    override fun knownHubs(): List<HubOrigin> = known

    override fun lostKeyHubs(): Set<HubOrigin> = lost

    override fun savedHubs(): List<SavedHub> = hubs.mapNotNull { hub ->
        hub.viewerFamilyName()?.let { SavedHub(origin = hub.origin, name = it) }
    }

    override val connector: HubConnector = ApiHubConnector(
        access = DirectHubAccess { origin -> hubs.firstOrNull { it.origin == origin.string } },
        language = language,
    )
}

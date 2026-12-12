package familyhub.app.model

import familyhub.hubkit.client.HubOrigin

/**
 * The real environment. There is no hub client and no saved-hubs store yet, so no hub is saved and the app shows its
 * no-hub screen; the connector is never reached.
 */
object LiveAppEnvironment : AppEnvironment {
    override fun savedHubs(): List<SavedHub> = emptyList()

    // The Keystore's keys come with the key store (T1.5, T1.6): none is held yet.
    override fun knownHubs(): List<HubOrigin> = emptyList()

    override val connector: HubConnector = object : HubConnector {
        override suspend fun connect(hub: SavedHub): Connection =
            error("No hub client yet: the live environment saves no hub to connect to")
    }
}

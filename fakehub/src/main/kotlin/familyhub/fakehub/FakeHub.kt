package familyhub.fakehub

import familyhub.hubkit.HubKit

/** In-memory hub for debug builds, previews and tests. Never part of a release build. */
class FakeHub {
    val version: String = HubKit.REFERENCE_VERSION
}

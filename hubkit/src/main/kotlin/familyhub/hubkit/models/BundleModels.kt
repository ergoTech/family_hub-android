package familyhub.hubkit.models

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One service on the bundle's card (`modules` of `GET /api/account/bundle`,
 * `fh:ios/HubKit/Sources/HubKit/Models/BundleModels.swift`, family-hub v1.17.1).
 */
data class BundleModule(
    val id: String,
    val name: String,
    /** The icon's hash (`GET /api/account/icons`), when the module has one. */
    val icon: String? = null,
    /** The person ticked it in. */
    val selected: Boolean,
    /** It appeared after the person last saved the card: unticked until they tick it in. */
    val new: Boolean = false,
    /** It is ticked but the person's setup of it is not finished. */
    val needsSetup: Boolean = false,
)

/**
 * `GET /api/account/bundle` and the answer of `PUT /api/account/bundle`: the person's "all in one" connector, its
 * address, and the services they can tick into it. A hub without the route answers `404`: the app draws no card.
 */
data class BundleCard(
    /** The connector's name in the assistants. */
    val name: String,
    val mcpUrl: String,
    /** The person saved their ticks at least once. */
    val saved: Boolean,
    val modules: List<BundleModule>,
) {
    /** The ids ticked in, in the card's order. */
    val selectedIds: List<String> get() = modules.filter { it.selected }.map { it.id }

    companion object {
        /** The id a connection to the bundle carries as its `resource`; no module may have it. */
        const val RESOURCE_ID = "all"

        /** What the connector is called in the assistants, where there is no card to say it (a list of connections). */
        const val FALLBACK_NAME = "Family Hub"
    }
}

/** The connection is to the bundle, not to one service. */
val ResourceRef.isBundle: Boolean get() = id == BundleCard.RESOURCE_ID

/**
 * Reads the bundle's card by the rules of its Swift `Codable`: a card that leaves `saved` out was never saved, and a
 * missing or `null` list of services is empty; any other key that is missing or of another type makes the answer
 * unreadable.
 */
internal object BundleJson : WireStrategy<BundleCard>("familyhub.BundleCard") {
    override fun read(root: JsonElement): BundleCard {
        val o = root.obj()
        return BundleCard(
            name = o.string("name"),
            mcpUrl = o.string("mcp_url"),
            saved = o.optional("saved")?.bool() ?: false,
            modules = o.list("modules", ::module),
        )
    }

    private fun module(e: JsonElement): BundleModule {
        val o = e.obj()
        return BundleModule(
            id = o.string("id"),
            name = o.string("name"),
            icon = o.optional("icon")?.str(),
            selected = o.required("selected").bool(),
            new = o.required("new").bool(),
            needsSetup = o.required("needs_setup").bool(),
        )
    }

    /** The body of `PUT /api/account/bundle`: the complete list of the services in the bundle. */
    fun body(modules: List<String>): JsonObject = JsonObject(mapOf("modules" to JsonArray(modules.map(::JsonPrimitive))))
}

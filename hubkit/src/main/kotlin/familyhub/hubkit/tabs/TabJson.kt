package familyhub.hubkit.tabs

import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.arr
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.required
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Reads the models of a module's tab by the rules of the Swift `Codable` models (`TabModels.swift`): a list Go may send
 * as `null` reads as empty, an empty optional text is none, an unknown tone or style falls back to the first, a
 * required key that is missing or of another type is an error.
 */
internal object TabJson {
    private fun JsonObject.text(key: String): String? = optional(key)?.str()?.takeIf { it.isNotEmpty() }

    private fun JsonElement.int(): Int {
        val p = this as? JsonPrimitive
        return if (p == null || p.isString) throw SerializationException("not a number") else p.intOrNull
            ?: throw SerializationException("not an integer")
    }

    fun document(e: JsonElement): TabDocument {
        val o = e.obj()
        return TabDocument(
            version = o.required("version").int(),
            title = o.text("title"),
            sections = o.list("sections", ::section),
            empty = o.optional("empty")?.let(::empty),
            refreshAfter = o.optional("refresh_after")?.int() ?: 0,
            actions = o.list("actions", ::action),
        )
    }

    private fun section(e: JsonElement): TabSection {
        val o = e.obj()
        return TabSection(
            id = o.string("id"),
            title = o.text("title"),
            footer = o.text("footer"),
            rows = o.list("rows", ::row),
        )
    }

    private fun row(e: JsonElement): TabRow {
        val o = e.obj()
        return TabRow(
            id = o.string("id"),
            title = o.string("title"),
            subtitle = o.text("subtitle"),
            detail = o.text("detail"),
            emoji = o.text("emoji"),
            badge = o.optional("badge")?.let(::badge),
            url = o.text("url"),
            actions = o.list("actions", ::action),
        )
    }

    private fun badge(e: JsonElement): TabBadge {
        val o = e.obj()
        return TabBadge(text = o.string("text"), tone = o.optional("tone")?.let { TabTone.fromWire(it.str()) } ?: TabTone.Neutral)
    }

    private fun action(e: JsonElement): TabAction {
        val o = e.obj()
        return TabAction(
            id = o.string("id"),
            title = o.string("title"),
            style = o.optional("style")?.let { TabActionStyle.fromWire(it.str()) } ?: TabActionStyle.Default,
            confirm = o.text("confirm"),
            form = o.text("form"),
        )
    }

    private fun empty(e: JsonElement): TabEmpty {
        val o = e.obj()
        return TabEmpty(title = o.string("title"), text = o.optional("text")?.str())
    }

    fun pin(e: JsonElement): TabPin {
        val o = e.obj()
        return TabPin(
            id = o.string("id"),
            name = o.optional("name")?.str() ?: "",
            pinned = o.optional("pinned")?.bool() ?: false,
        )
    }

    /** The body of `POST .../tab/action`. */
    fun requestBody(r: TabActionRequest): JsonObject = JsonObject(
        mapOf(
            "section" to JsonPrimitive(r.section),
            "row" to JsonPrimitive(r.row),
            "action" to JsonPrimitive(r.action),
        ),
    )

    /** [document] written back, as the hub writes it (for tests and a fake hub). */
    fun write(d: TabDocument): JsonObject = JsonObject(
        buildMap {
            put("version", JsonPrimitive(d.version))
            d.title?.let { put("title", JsonPrimitive(it)) }
            put("sections", JsonArray(d.sections.map(::write)))
            d.empty?.let { put("empty", JsonObject(buildMap { put("title", JsonPrimitive(it.title)); it.text?.let { t -> put("text", JsonPrimitive(t)) } })) }
            if (d.refreshAfter != 0) put("refresh_after", JsonPrimitive(d.refreshAfter))
            if (d.actions.isNotEmpty()) put("actions", JsonArray(d.actions.map(::write)))
        },
    )

    private fun write(s: TabSection): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(s.id))
            s.title?.let { put("title", JsonPrimitive(it)) }
            s.footer?.let { put("footer", JsonPrimitive(it)) }
            put("rows", JsonArray(s.rows.map(::write)))
        },
    )

    private fun write(r: TabRow): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(r.id))
            put("title", JsonPrimitive(r.title))
            r.subtitle?.let { put("subtitle", JsonPrimitive(it)) }
            r.detail?.let { put("detail", JsonPrimitive(it)) }
            r.emoji?.let { put("emoji", JsonPrimitive(it)) }
            r.badge?.let { put("badge", JsonObject(mapOf("text" to JsonPrimitive(it.text), "tone" to JsonPrimitive(it.tone.wire)))) }
            r.url?.let { put("url", JsonPrimitive(it)) }
            if (r.actions.isNotEmpty()) put("actions", JsonArray(r.actions.map(::write)))
        },
    )

    private fun write(a: TabAction): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(a.id))
            put("title", JsonPrimitive(a.title))
            put("style", JsonPrimitive(a.style.wire))
            a.confirm?.let { put("confirm", JsonPrimitive(it)) }
            a.form?.let { put("form", JsonPrimitive(it)) }
        },
    )
}

/** `GET /api/account/modules/{id}/tab`. */
internal object TabDocumentJson : WireStrategy<TabDocument>("familyhub.TabDocument") {
    override fun read(root: JsonElement): TabDocument = TabJson.document(root)
}

/** `POST /api/account/modules/{id}/tab/action`. */
internal object TabActionResultJson : WireStrategy<TabActionResult>("familyhub.TabActionResult") {
    override fun read(root: JsonElement): TabActionResult {
        val o = root.obj()
        return TabActionResult(
            document = o.optional("document")?.let(TabJson::document),
            toast = o.optional("toast")?.str()?.takeIf { it.isNotEmpty() },
        )
    }
}

/** `GET /api/me/tabs`: `{"modules": [...]}`. */
internal object TabPinsJson : WireStrategy<List<TabPin>>("familyhub.TabPins") {
    override fun read(root: JsonElement): List<TabPin> = root.obj().required("modules").arr().map(TabJson::pin)
}

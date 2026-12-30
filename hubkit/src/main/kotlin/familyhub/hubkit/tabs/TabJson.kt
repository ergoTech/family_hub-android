package familyhub.hubkit.tabs

import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.arr
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.orNull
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
 * as `null` reads as empty, an empty optional text is none, an unknown tone or style falls back to the first, a `lead`,
 * a `preview`, a `search`, an attention card or a person's `color` this app cannot read is none, a required key that is
 * missing or of another type is an error.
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
            // A card this app cannot read is left out, never the whole tab.
            attention = orNull { o.optional("attention")?.let(::attention) },
        )
    }

    private fun attention(e: JsonElement): TabAttention {
        val o = e.obj()
        return TabAttention(
            title = o.string("title"),
            subtitle = o.lenient("subtitle"),
            tone = if (o.lenient("tone") == TabTone.Danger.wire) TabTone.Danger else TabTone.Warning,
            action = action(o.required("action")),
        )
    }

    /** [text], and none for a value of another type: a key that a tab reads as well without. */
    private fun JsonObject.lenient(key: String): String? = orNull { text(key) }

    /** `true` is the app's own word, a text the module's; `false`, an empty text and any other value are no search. */
    private fun JsonObject.search(): TabSearch? = orNull {
        val value = optional("search") as? JsonPrimitive
        when {
            value == null -> null
            value.isString -> value.content.takeIf { it.isNotEmpty() }?.let(::TabSearch)
            else -> if (value.bool()) TabSearch() else null
        }
    }

    private fun section(e: JsonElement): TabSection {
        val o = e.obj()
        return TabSection(
            id = o.string("id"),
            title = o.text("title"),
            footer = o.text("footer"),
            rows = o.list("rows", ::row),
            preview = orNull { o.optional("preview")?.int() }?.coerceAtLeast(0) ?: 0,
            search = o.search(),
            phoneFooter = orNull { o.optional("phone")?.obj()?.text("footer") },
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
            people = o.list("people", ::person),
            page = o.optional("page")?.bool() ?: false,
            lead = o.lead(),
            tap = o.text("tap"),
        )
    }

    private fun JsonObject.lead(): TabLead? = orNull { optional("lead")?.let(::lead) }

    private fun lead(e: JsonElement): TabLead {
        val o = e.obj()
        return TabLead(
            symbol = o.lenient("symbol"),
            tone = o.lenient("tone")?.let(TabTone::fromWire) ?: TabTone.Neutral,
            monogram = o.lenient("monogram"),
            key = o.lenient("key"),
        )
    }

    private fun person(e: JsonElement): TabPerson {
        val o = e.obj()
        return TabPerson(
            id = o.string("id"),
            name = o.optional("name")?.str().orEmpty(),
            initial = o.text("initial"),
            me = o.optional("me")?.bool() ?: false,
            color = orNull { o.optional("color")?.int() },
        )
    }

    fun page(e: JsonElement): TabPage {
        val o = e.obj()
        return TabPage(
            version = o.optional("version")?.int() ?: TabDocument.CURRENT_VERSION,
            emoji = o.text("emoji"),
            title = o.string("title"),
            subtitle = o.text("subtitle"),
            badge = o.optional("badge")?.let(::badge),
            blocks = o.list("blocks", ::block),
            actions = o.list("actions", ::action),
            edit = o.optional("edit")?.let(::action),
            lead = o.lead(),
        )
    }

    /** A block of a newer type keeps only what every block has: its other keys may mean something else there. */
    private fun block(e: JsonElement): TabBlock {
        val o = e.obj()
        val bare = TabBlock(type = o.string("type"), title = o.text("title"))
        if (bare.kind == null) return bare
        return bare.copy(
            text = o.optional("text")?.str(), facts = o.list("facts", ::fact), people = o.list("people", ::person),
            caption = o.lenient("caption"), steps = o.steps(), phoneSteps = orNull { o.optional("phone")?.obj()?.steps() }.orEmpty(),
        )
    }

    private fun JsonObject.steps(): List<String> = orNull { list("steps") { it.str() } }.orEmpty()

    private fun fact(e: JsonElement): TabFact {
        val o = e.obj()
        return TabFact(
            label = o.optional("label")?.str().orEmpty(),
            value = o.optional("value")?.str().orEmpty(),
            mono = orNull { o.optional("mono")?.bool() } ?: false,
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
            icon = o.text("icon"),
            copy = o.lenient("copy"),
            url = o.lenient("url"),
            live = o.lenient("live"),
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
            d.attention?.let { put("attention", write(it)) }
        },
    )

    private fun write(a: TabAttention): JsonObject = JsonObject(
        buildMap {
            put("title", JsonPrimitive(a.title))
            a.subtitle?.let { put("subtitle", JsonPrimitive(it)) }
            put("tone", JsonPrimitive(a.tone.wire))
            put("action", write(a.action))
        },
    )

    private fun write(s: TabSection): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(s.id))
            s.title?.let { put("title", JsonPrimitive(it)) }
            s.footer?.let { put("footer", JsonPrimitive(it)) }
            put("rows", JsonArray(s.rows.map(::write)))
            if (s.preview > 0) put("preview", JsonPrimitive(s.preview))
            s.search?.let { put("search", it.placeholder?.let(::JsonPrimitive) ?: JsonPrimitive(true)) }
            s.phoneFooter?.let { put("phone", JsonObject(mapOf("footer" to JsonPrimitive(it)))) }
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
            if (r.people.isNotEmpty()) put("people", JsonArray(r.people.map(::write)))
            if (r.page) put("page", JsonPrimitive(true))
            r.lead?.let { put("lead", write(it)) }
            r.tap?.let { put("tap", JsonPrimitive(it)) }
        },
    )

    private fun write(l: TabLead): JsonObject = JsonObject(
        buildMap {
            l.symbol?.let { put("symbol", JsonPrimitive(it)) }
            if (l.tone != TabTone.Neutral) put("tone", JsonPrimitive(l.tone.wire))
            l.monogram?.let { put("monogram", JsonPrimitive(it)) }
            l.key?.let { put("key", JsonPrimitive(it)) }
        },
    )

    private fun write(p: TabPerson): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(p.id))
            put("name", JsonPrimitive(p.name))
            p.initial?.let { put("initial", JsonPrimitive(it)) }
            if (p.me) put("me", JsonPrimitive(true))
            p.color?.let { put("color", JsonPrimitive(it)) }
        },
    )

    private fun write(a: TabAction): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(a.id))
            put("title", JsonPrimitive(a.title))
            put("style", JsonPrimitive(a.style.wire))
            a.confirm?.let { put("confirm", JsonPrimitive(it)) }
            a.form?.let { put("form", JsonPrimitive(it)) }
            a.icon?.let { put("icon", JsonPrimitive(it)) }
            a.copy?.let { put("copy", JsonPrimitive(it)) }
            a.url?.let { put("url", JsonPrimitive(it)) }
            a.live?.let { put("live", JsonPrimitive(it)) }
        },
    )
}

/** `GET /api/account/modules/{id}/tab`. */
internal object TabDocumentJson : WireStrategy<TabDocument>("familyhub.TabDocument") {
    override fun read(root: JsonElement): TabDocument = TabJson.document(root)
}

/** `GET /api/account/modules/{id}/tab/page`. */
internal object TabPageJson : WireStrategy<TabPage>("familyhub.TabPage") {
    override fun read(root: JsonElement): TabPage = TabJson.page(root)
}

/** `POST /api/account/modules/{id}/tab/action`. */
internal object TabActionResultJson : WireStrategy<TabActionResult>("familyhub.TabActionResult") {
    override fun read(root: JsonElement): TabActionResult {
        val o = root.obj()
        return TabActionResult(
            document = o.optional("document")?.let(TabJson::document),
            toast = o.optional("toast")?.str()?.takeIf { it.isNotEmpty() },
            live = orNull { o.optional("live")?.str() }?.takeIf(TabAction::isLiveSession),
            confirm = orNull { o.optional("confirm")?.str() }?.takeIf(confirmId::matches),
        )
    }

    /** The shape the contract gives a confirmation's id. */
    private val confirmId = Regex("[A-Za-z0-9._:-]{1,128}")
}

/** `GET /api/me/tabs`: `{"modules": [...]}`. */
internal object TabPinsJson : WireStrategy<List<TabPin>>("familyhub.TabPins") {
    override fun read(root: JsonElement): List<TabPin> = root.obj().required("modules").arr().map(TabJson::pin)
}

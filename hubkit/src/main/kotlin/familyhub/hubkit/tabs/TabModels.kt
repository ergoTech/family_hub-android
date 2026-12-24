package familyhub.hubkit.tabs

import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.links.UrlParts
import java.util.Locale

// A module's tab (`fh:docs/CONTRACT.md`, "Tabs"; `pkg/contract/tab.go`): the document the module writes for the person
// who opens it, which the app draws with its own components. Every text is plain text: never interpret markup in it. The
// hub has checked the document's rules; reading it here is lenient where the contract lets a newer module say more
// (unknown fields, tones, styles, symbols and block types). Ported from
// `fh:ios/HubKit/Sources/HubKit/Tabs/TabModels.swift` and `TabPeople.swift` (family-hub v1.17.1). [ModuleTab] (the
// manifest's label and icon) is in its own file.

/** One module in the viewer's tab pins (`GET /api/me/tabs`): a module that declares a tab, and whether it is in the bar. */
data class TabPin(val id: String, val name: String, val pinned: Boolean)

/**
 * The icons a tab may name (`contract.TabIcons`, `fh:docs/snippets/tab-icons.json`; a test keeps them equal). The iPhone
 * draws the SF Symbol of each, the web and this app the lucide icon.
 */
object TabIcons {
    /** Name → the lucide icon the web draws. */
    val lucide: Map<String, String> = mapOf(
        "airplane" to "Plane",
        "alarm" to "AlarmClock",
        "attention" to "TriangleAlert",
        "banknote" to "Banknote",
        "bell" to "Bell",
        "bolt" to "Zap",
        "book" to "BookOpen",
        "calendar" to "Calendar",
        "car" to "Car",
        "cart" to "ShoppingCart",
        "chart" to "ChartColumn",
        "checklist" to "ListChecks",
        "checkmark" to "Check",
        "clock" to "Clock",
        "creditcard" to "CreditCard",
        "disconnect" to "CircleX",
        "doc" to "FileText",
        "done" to "CircleCheck",
        "dumbbell" to "Dumbbell",
        "eye" to "Eye",
        "faceid" to "ScanFace",
        "failed" to "CircleX",
        "folder" to "Folder",
        "fork" to "Utensils",
        "gear" to "Settings",
        "heart" to "Heart",
        "house" to "House",
        "key" to "KeyRound",
        "laptop" to "Laptop",
        "leaf" to "Leaf",
        "link" to "Link",
        "list" to "List",
        "mail" to "Mail",
        "map" to "Map",
        "message" to "MessageSquare",
        "pause" to "Pause",
        "pawprint" to "PawPrint",
        "pencil" to "Pencil",
        "people" to "Users",
        "person" to "User",
        "phone" to "Phone",
        "photo" to "Image",
        "pill" to "Pill",
        "pin" to "Pin",
        "play" to "Play",
        "plus" to "Plus",
        "qrcode" to "ScanQrCode",
        "reset" to "RotateCcw",
        "school" to "GraduationCap",
        "server" to "Server",
        "skipped" to "CircleMinus",
        "star" to "Star",
        "trash" to "Trash2",
        "waiting" to "Hourglass",
        "wallet" to "Wallet",
    )

    /** Every name, sorted. */
    val names: List<String> get() = lucide.keys.sorted()

    /** The lucide icon of a name; null for one this app does not know (a newer hub's): draw a neutral icon then. */
    fun lucide(name: String): String? = lucide[name]

    /** The names marked `status: true` in the contract: a row's lead draws them bare (no tile), filled, in their tone. */
    val statusNames: Set<String> = setOf("done", "failed", "skipped", "attention", "waiting")

    /** The name is a status symbol. */
    fun isStatus(name: String): Boolean = name in statusNames
}

/** The contract's limits that the app keeps to when it draws. */
object TabLimits {
    /** `contract.TabMaxPeople`: people on a row and in a people block. */
    const val MAX_PEOPLE = 8

    /** `contract.TabMaxBlocks`. */
    const val MAX_BLOCKS = 12
}

/**
 * What the leading slot of a row or a page draws in place of an emoji (`contract.TabLead`): a [TabIcons] symbol in a tone,
 * or a monogram in a colour of the people palette. The hub allows exactly one of [symbol] and [monogram].
 */
data class TabLead(
    val symbol: String? = null,
    val tone: TabTone = TabTone.Neutral,
    /** One or two letters or digits; the app upper-cases them. */
    val monogram: String? = null,
    /** The monogram's colour key ([PeoplePalette.index]); null: the row's id. */
    val key: String? = null,
) {
    /** A lead as drawn. */
    sealed interface Drawable {
        /** The letters, and the palette key (null: the row's id). */
        data class Monogram(val text: String, val key: String?) : Drawable

        /** A [TabIcons] name this app knows, its tone, and whether it is a status (bare, no tile). */
        data class Symbol(val name: String, val tone: TabTone, val status: Boolean) : Drawable
    }

    /**
     * What the app draws: the monogram (its first two characters, upper-cased) or a symbol this app knows; null for a
     * lead it cannot draw (neither, or a symbol of a newer hub), where the emoji, if any, is drawn instead.
     */
    val drawable: Drawable?
        get() {
            if (monogram != null) {
                val text = graphemes(monogram).take(MONOGRAM_CHARS).joinToString("").uppercase(Locale.ROOT)
                return if (text.isEmpty()) null else Drawable.Monogram(text, key)
            }
            return symbol?.takeIf { TabIcons.lucide(it) != null }?.let { Drawable.Symbol(it, tone, TabIcons.isStatus(it)) }
        }

    companion object {
        private const val MONOGRAM_CHARS = 2

        fun symbol(name: String, tone: TabTone = TabTone.Neutral) = TabLead(symbol = name, tone = tone)

        fun monogram(text: String, key: String? = null) = TabLead(monogram = text, key = key)
    }
}

/** A person a row (or a page) is about, e.g. whom a reminder is for (`fh:docs/CONTRACT.md`, "People on a row"). */
data class TabPerson(
    val id: String,
    /** "Alice", or the viewer's own word such as "You". */
    val name: String,
    /** One character; null: the first of [name], upper-cased ([displayInitial]). */
    val initial: String? = null,
    /** The viewer. */
    val me: Boolean = false,
    /** The palette index the hub gives a person of the family; null: by the hash of [id] ([colorIndex]). */
    val color: Int? = null,
) {
    /** The letter in the circle. */
    val displayInitial: String get() = PeoplePalette.initial(initial, name)

    /** The index into [PeoplePalette.entries]. */
    val colorIndex: Int get() = PeoplePalette.index(id, color)
}

/** `GET /api/account/modules/{id}/tab`: what the tab shows to the viewer, in the language asked for. */
data class TabDocument(
    val version: Int = CURRENT_VERSION,
    /** The page's large title; null: the tab's label. */
    val title: String? = null,
    val sections: List<TabSection>,
    /** Shown when no section has a row; null: the app's own empty state. */
    val empty: TabEmpty? = null,
    /** Load the tab again after this many seconds while it is on screen (15..3600); 0: only on open and pull. */
    val refreshAfter: Int = 0,
    /**
     * The document's own actions (at most [MAX_ACTIONS]), buttons in the screen's header. One is posted with an empty
     * `section` and `row`; one with `form` opens that form instead.
     */
    val actions: List<TabAction> = emptyList(),
) {
    /** No section has a row: show [empty], else the app's own empty state. */
    val isEmpty: Boolean get() = sections.all { it.rows.isEmpty() }

    companion object {
        /** The only version this app knows. */
        const val CURRENT_VERSION = 1

        /** The most document actions the contract allows (`contract.TabMaxDocActions`); the app draws no more. */
        const val MAX_ACTIONS = 2
    }
}

/** A group of rows: a card of a grouped list. */
data class TabSection(
    val id: String,
    val title: String? = null,
    val footer: String? = null,
    val rows: List<TabRow>,
    /**
     * Show only the first [preview] rows and then «Show all (N)», which opens the section's own page, when the section has
     * more than `preview + 1` rows; 0: every row.
     */
    val preview: Int = 0,
)

/** One row of a section. */
data class TabRow(
    val id: String,
    val title: String,
    /** A second line. */
    val subtitle: String? = null,
    /** Short trailing text ("in 2 h"). */
    val detail: String? = null,
    /** One emoji before the title. */
    val emoji: String? = null,
    val badge: TabBadge? = null,
    /** https only: a tap shows its host and opens it once the person confirms. */
    val url: String? = null,
    /** What the person can do with the row: swipe actions and a menu. */
    val actions: List<TabAction> = emptyList(),
    /** Whom the row is about (at most [TabLimits.MAX_PEOPLE]). */
    val people: List<TabPerson> = emptyList(),
    /** The row has a page of its own (`GET …/tab/page`): a tap opens it. With a [url] too, the page wins. */
    val page: Boolean = false,
    /** A symbol or a monogram in the leading slot; an app that draws it ignores [emoji] (kept for older apps). */
    val lead: TabLead? = null,
    /** The id of one of [actions] that a tap on the row runs (never with [page] or [url]). */
    val tap: String? = null,
) {
    /**
     * [url] when it is an https URL whose host shows in ASCII ([LinkHost]); null for anything else (the hub refuses
     * those, so this is a guard).
     */
    val httpsUrl: String?
        get() = url?.takeIf { UrlParts.parse(it)?.scheme?.lowercase() == "https" && LinkHost.ascii(it) != null }
}

/** The tone of a badge. */
enum class TabTone(val wire: String) {
    Neutral("neutral"),
    Accent("accent"),
    Success("success"),
    Warning("warning"),
    Danger("danger"),
    ;

    companion object {
        /** An unknown or empty tone is [Neutral]. */
        fun fromWire(wire: String): TabTone = entries.firstOrNull { it.wire == wire } ?: Neutral
    }
}

/** A short label in a tone, after the row's title. */
data class TabBadge(val text: String, val tone: TabTone = TabTone.Neutral)

/** The style of an action's button. */
enum class TabActionStyle(val wire: String) {
    Default("default"),
    Destructive("destructive"),
    ;

    companion object {
        /** An unknown or empty style is [Default]. */
        fun fromWire(wire: String): TabActionStyle = entries.firstOrNull { it.wire == wire } ?: Default
    }
}

/**
 * An action of a row or of the whole document. When [confirm] is set, ask it first. When [form] is set, the action
 * opens that form of the module's manifest instead of being posted; such an action has no [confirm].
 */
data class TabAction(
    val id: String,
    val title: String,
    val style: TabActionStyle = TabActionStyle.Default,
    val confirm: String? = null,
    /** The id of the form the action opens. */
    val form: String? = null,
    /** A name of [TabIcons], drawn in menus, swipes, a page's buttons and the header. */
    val icon: String? = null,
)

/** The tab's empty state. */
data class TabEmpty(val title: String, val text: String? = null)

/**
 * The body of `POST /api/account/modules/{id}/tab/action`: an action of a row of the document the viewer was shown, or of
 * the document itself ([section] and [row] both ""). It also names the action that opened a form.
 */
data class TabActionRequest(val section: String, val row: String, val action: String) {
    companion object {
        /** A document action: no section, no row. */
        fun document(action: String) = TabActionRequest(section = "", row = "", action = action)
    }
}

/** The answer of a tab action: the tab as it is now (null: load it again) and an optional short confirmation. */
data class TabActionResult(val document: TabDocument? = null, val toast: String? = null)

/** `GET /api/account/modules/{id}/tab/page?section=&row=`: one row's own screen (`fh:docs/CONTRACT.md`, "Row pages"). */
data class TabPage(
    val version: Int = TabDocument.CURRENT_VERSION,
    /** On a tile beside the title. */
    val emoji: String? = null,
    val title: String,
    /** Under the title, e.g. "today, 21:15". */
    val subtitle: String? = null,
    val badge: TabBadge? = null,
    /** Drawn in order, each a titled card (at most [TabLimits.MAX_BLOCKS]). */
    val blocks: List<TabBlock> = emptyList(),
    /** Full-width buttons; a destructive one is a red row of its own at the bottom. */
    val actions: List<TabAction> = emptyList(),
    /** "Edit" at the top right; has a `form`. */
    val edit: TabAction? = null,
    /** A symbol or a monogram on the tile, in place of [emoji]. */
    val lead: TabLead? = null,
) {
    /**
     * The first button is the filled one only when the page's first action is a plain one: not destructive and with no
     * question. After a careful first action every button is neutral, so a reset never looks like the main thing to do.
     */
    val tintsFirstAction: Boolean
        get() = actions.firstOrNull()?.let { it.style != TabActionStyle.Destructive && it.confirm == null } ?: false
}

/** One card of a page. A [type] this app does not know is kept as it is and not drawn ([kind] is null). */
data class TabBlock(
    val type: String,
    /** The card's header. */
    val title: String? = null,
    /** `text`: line breaks kept, selectable. */
    val text: String? = null,
    /** `facts`. */
    val facts: List<TabFact> = emptyList(),
    /** `people`: larger chips. */
    val people: List<TabPerson> = emptyList(),
) {
    enum class Kind(val wire: String) { Text("text"), Facts("facts"), People("people") }

    /** Null for a type of a newer contract. */
    val kind: Kind? get() = Kind.entries.firstOrNull { it.wire == type }

    /** The card has what its kind draws. */
    val isDrawable: Boolean
        get() = when (kind) {
            Kind.Text -> !text.isNullOrEmpty()
            Kind.Facts -> facts.isNotEmpty()
            Kind.People -> people.isNotEmpty()
            null -> false
        }
}

/** A label and its value, one line of a facts card. */
data class TabFact(val label: String, val value: String)

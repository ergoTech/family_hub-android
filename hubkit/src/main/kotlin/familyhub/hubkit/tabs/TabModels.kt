package familyhub.hubkit.tabs

import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.links.UrlParts

// A module's tab (`fh:docs/CONTRACT.md`, "Tabs"; `pkg/contract/tab.go`): the document the module writes for the person
// who opens it, which the app draws with its own components. Every text is plain text: never interpret markup in it. The
// hub has checked the document's rules; reading it here is lenient where the contract lets a newer module say more
// (unknown fields, tones and styles). Ported from `fh:ios/HubKit/Sources/HubKit/Tabs/TabModels.swift` (family-hub
// v1.11.0). [ModuleTab] (the manifest's label and icon) is in its own file.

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

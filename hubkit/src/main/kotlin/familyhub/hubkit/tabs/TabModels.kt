package familyhub.hubkit.tabs

import familyhub.hubkit.icons.PeoplePalette
import java.util.Locale

// A module's tab (`fh:docs/CONTRACT.md`, "Tabs"; `pkg/contract/tab.go`): the document the module writes for the person
// who opens it, which the app draws with its own components. Every text is plain text: never interpret markup in it. The
// hub has checked the document's rules; reading it here is lenient where the contract lets a newer module say more
// (unknown fields, tones, styles, symbols and block types). Ported from
// `fh:ios/HubKit/Sources/HubKit/Tabs/TabModels.swift` and `TabPeople.swift` (family-hub v1.22.0). [ModuleTab] (the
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
        "copy" to "Copy",
        "creditcard" to "CreditCard",
        "disconnect" to "CircleX",
        "doc" to "FileText",
        "done" to "CircleCheck",
        "download" to "Download",
        "dumbbell" to "Dumbbell",
        "eye" to "Eye",
        "faceid" to "ScanFace",
        "failed" to "CircleX",
        "file" to "File",
        "file-archive" to "FileArchive",
        "file-audio" to "FileAudio",
        "file-doc" to "FileText",
        "file-image" to "FileImage",
        "file-pdf" to "FileText",
        "file-sheet" to "FileSpreadsheet",
        "file-text" to "FileText",
        "file-video" to "FileVideo",
        "folder" to "Folder",
        "fork" to "Utensils",
        "gear" to "Settings",
        "globe" to "Globe",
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
        "moon" to "Moon",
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
        "power" to "Power",
        "qrcode" to "ScanQrCode",
        "reset" to "RotateCcw",
        "school" to "GraduationCap",
        "screen" to "Monitor",
        "server" to "Server",
        "share" to "Share",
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

    /**
     * The names with a colour of their own (`contract.TabIcon.Tint`), the file types: as a lead the symbol is drawn in it
     * on the neutral tile, whatever the lead's tone; in menus and on buttons it takes their colour, as every icon does.
     */
    val tints: Map<String, TabTint> = mapOf(
        "file" to TabTint(0x8E8E93, 0x8E8E93),
        "file-archive" to TabTint(0xA2845E, 0xAC8E68),
        "file-audio" to TabTint(0xFF375F, 0xFF375F),
        "file-doc" to TabTint(0x0A84FF, 0x0A84FF),
        "file-image" to TabTint(0xBF5AF2, 0xBF5AF2),
        "file-pdf" to TabTint(0xFF3B30, 0xFF453A),
        "file-sheet" to TabTint(0x30D158, 0x30D158),
        "file-text" to TabTint(0x8E8E93, 0x8E8E93),
        "file-video" to TabTint(0x5E5CE6, 0x5E5CE6),
    )
}

/** A symbol's own colour in the light and the dark theme, 0xRRGGBB (`contract.TabTint`). */
data class TabTint(val light: Int, val dark: Int)

/** The contract's limits that the app keeps to when it draws. */
object TabLimits {
    /** `contract.TabMaxPeople`: people on a row and in a people block. */
    const val MAX_PEOPLE = 8

    /** `contract.TabMaxBlocks`. */
    const val MAX_BLOCKS = 12

    /** `contract.TabMaxSteps`. */
    const val MAX_STEPS = 10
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

        /** A [TabIcons] name with a colour of its own (a file type), whatever the lead's tone. */
        data class Tinted(val name: String, val tint: TabTint) : Drawable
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
            val name = symbol?.takeIf { TabIcons.lucide(it) != null } ?: return null
            return TabIcons.tints[name]?.let { Drawable.Tinted(name, it) } ?: Drawable.Symbol(name, tone, TabIcons.isStatus(name))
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
    /** What waits for the person, a card above the sections; null: nothing (and from a hub that predates it). */
    val attention: TabAttention? = null,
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

/**
 * The attention card of a document (`contract.TabAttention`): the module's words, never the hub's own ([subtitle] says
 * whose they are), and one button.
 */
data class TabAttention(
    val title: String,
    val subtitle: String? = null,
    /** [TabTone.Warning] or [TabTone.Danger]. */
    val tone: TabTone = TabTone.Warning,
    /** An action of any kind; one that is posted goes as a document action (no section, no row). */
    val action: TabAction,
)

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
    /** A magnifier in the header opens the section's own page with its search focused; null: no search. */
    val search: TabSearch? = null,
    /** The footer a phone shows in place of [footer] (`phone.footer`); null: [footer]. */
    val phoneFooter: String? = null,
) {
    /** The footer this app draws. It takes the phone's words on a tablet too: neither can scan its own screen. */
    val shownFooter: String? get() = phoneFooter ?: footer
}

/** A section's search; [placeholder] is the module's word for its field, null for the app's own. */
data class TabSearch(val placeholder: String? = null)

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
        get() = url?.takeIf(TabLinks::isHttps)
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
    /** A text the app copies. */
    val copy: String? = null,
    /** An https link the app opens, by the rules of a row's. */
    val url: String? = null,
    /** A live session of the module. */
    val live: String? = null,
) {
    /**
     * What the app does itself on a tap, with no request to the module (`fh:docs/CONTRACT.md`, "Actions the apps run");
     * null: the action opens its [form] or is posted. The contract allows one of `form`, `copy`, `url` and `live`; of
     * more the form wins, then the first. A link the app would not open, or a session id of another shape, is no kind
     * (the hub refuses both: a guard).
     */
    val kind: Kind?
        get() = when {
            form != null -> null
            copy != null -> Kind.Copy(copy)
            url != null -> if (TabLinks.isHttps(url)) Kind.Link(url) else null
            live != null -> if (isLiveSession(live)) Kind.Live(live) else null
            else -> null
        }

    /** The kinds of [kind]. */
    sealed interface Kind {
        data class Copy(val text: String) : Kind

        data class Link(val url: String) : Kind

        data class Live(val session: String) : Kind
    }

    companion object {
        private val LIVE_SESSION = Regex("l-[0-9a-f]{16}")

        /** The shape of a live session's id (`contract.LiveSessionPattern`). */
        fun isLiveSession(id: String): Boolean = LIVE_SESSION.matches(id)
    }
}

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
data class TabActionResult(
    val document: TabDocument? = null,
    val toast: String? = null,
    /** A live session of the module the action just made, to open instead of showing [toast]. */
    val live: String? = null,
    /**
     * The hub's id of a confirmation the module just asked for, to open instead of showing [toast] once the phone's own
     * rules allow it (`fh:docs/CONTRACT.md`, "A confirmation in place").
     */
    val confirm: String? = null,
)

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
    /** `qr`: the code as a person reads and types it; null: [text], what the QR encodes, is drawn. */
    val caption: String? = null,
    /** `steps`, in order. */
    val steps: List<String> = emptyList(),
    /** `steps`: what a phone shows in their place (`phone.steps`); empty: [steps]. */
    val phoneSteps: List<String> = emptyList(),
) {
    enum class Kind(val wire: String) { Text("text"), Facts("facts"), People("people"), Qr("qr"), Steps("steps") }

    /** The steps this app draws, at most [TabLimits.MAX_STEPS]. */
    val shownSteps: List<String> get() = phoneSteps.ifEmpty { steps }.take(TabLimits.MAX_STEPS)

    /** Null for a type of a newer contract. */
    val kind: Kind? get() = Kind.entries.firstOrNull { it.wire == type }

    /** The card has what its kind draws. */
    val isDrawable: Boolean
        get() = when (kind) {
            Kind.Text -> !text.isNullOrEmpty()
            Kind.Facts -> facts.isNotEmpty()
            Kind.People -> people.isNotEmpty()
            Kind.Qr -> !text.isNullOrEmpty()
            Kind.Steps -> shownSteps.isNotEmpty()
            null -> false
        }
}

/** A label and its value, one line of a facts card. */
data class TabFact(
    val label: String,
    val value: String,
    /** A key or a code: the value in the monospaced face, under its label, and selectable. */
    val mono: Boolean = false,
)

package familyhub.app.model

import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabIcons
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabLimits
import familyhub.hubkit.tabs.TabPerson
import familyhub.hubkit.tabs.TabSearch
import familyhub.hubkit.tabs.TabTone
import java.text.Normalizer
import java.util.Locale

/**
 * What a tab's screen draws, mapped from a module's [TabDocument] (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabScreen.swift`,
 * family-hub v1.22.0; `fh:docs/CONTRACT.md`, "Tabs"). Every text is plain text and is drawn as it is: nothing here is ever
 * markup.
 *
 * @property title the large title: the document's, else the tab's label.
 * @property empty shown when no section has a row; null: the app's own words.
 * @property actions the document's own actions, buttons in the screen's header (at most [TabDocument.MAX_ACTIONS]).
 * @property attention what waits for the person, a card above the sections; null: nothing.
 */
data class TabScreen(
    val title: String,
    val sections: List<Section>,
    val empty: Empty?,
    val actions: List<Action> = emptyList(),
    val attention: Attention? = null,
) {
    data class Empty(val title: String, val text: String?)

    /** The attention card: the module's words, never the hub's own, and one button. */
    data class Attention(
        val title: String,
        val subtitle: String?,
        /** [TabTone.Warning] or [TabTone.Danger]. */
        val tone: TabTone,
        val action: Action,
    )

    data class Section(
        val id: String,
        val header: String?,
        val footer: String?,
        val rows: List<Row>,
        /** The first rows the tab shows before «Show all (N)»; 0: every row. */
        val preview: Int = 0,
        /** A magnifier in the header opens the section's page with its search focused; null: none. */
        val search: TabSearch? = null,
    ) {
        /** The tab shows «Show all (N)» under [shownRows]: folding hides more than the row it takes. */
        val foldsRows: Boolean get() = preview > 0 && rows.size > preview + 1

        val shownRows: List<Row> get() = if (foldsRows) rows.take(preview) else rows

        /** The rows whose title, subtitle or detail holds [query], whatever its case and accents; all for a blank one. */
        fun rowsMatching(query: String): List<Row> {
            val wanted = query.trim().folded()
            if (wanted.isEmpty()) return rows
            return rows.filter { row -> listOfNotNull(row.title, row.subtitle, row.detail).any { wanted in it.folded() } }
        }

        private fun String.folded(): String =
            Normalizer.normalize(lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(MARKS, "")

        private companion object {
            val MARKS = Regex("\\p{Mn}+")
        }
    }

    data class Row(
        /** The row's id, unique within its section. */
        val id: String,
        val section: String,
        val emoji: String? = null,
        val title: String,
        val subtitle: String? = null,
        val detail: String? = null,
        val badge: Badge? = null,
        /** The https address a tap opens once the person has seen its host; null for a row without one. */
        val url: String? = null,
        val actions: List<Action> = emptyList(),
        /** Whom the row is about (at most [TabLimits.MAX_PEOPLE]). */
        val people: List<TabPerson> = emptyList(),
        /** The row has a page and the hub serves it. */
        val page: Boolean = false,
        /** What the leading slot draws in place of the emoji; null: the emoji, if any. */
        val lead: TabLead.Drawable? = null,
        /** The one of [actions] a tap on the row runs; null with a page or a link. */
        val tap: Action? = null,
    ) {
        /** What a tap on the row does. */
        sealed interface Routing {
            /** Opens the row's page. */
            data object Page : Routing

            /** Shows the link's host, then opens it. */
            data object Link : Routing

            /** Runs the row's own action: its form, its question, or sends it. */
            data class Tap(val action: Action) : Routing

            /** Opens the menu of the row's actions, as its «More actions» does. */
            data object Menu : Routing

            data object None : Routing
        }

        val routing: Routing
            get() = when {
                page -> Routing.Page
                url != null -> Routing.Link
                tap != null -> Routing.Tap(tap)
                actions.isNotEmpty() -> Routing.Menu
                else -> Routing.None
            }

        /** The row keeps a visible «More actions»: it has actions, no page or link, and more than its [tap]. */
        val showsMore: Boolean get() = !page && url == null && actions.isNotEmpty() && !(actions.size == 1 && tap != null)

        /** An action row ("Add…"): its tap's lead is in the accent, so its title is too. */
        val isCallToAction: Boolean get() = tap != null && (lead as? TabLead.Drawable.Symbol)?.tone == TabTone.Accent

        /** The red twin of [isCallToAction] ("Reset…"): its tap's lead is in the danger tone, so its title is red. */
        val isDangerAction: Boolean get() = tap != null && (lead as? TabLead.Drawable.Symbol)?.tone == TabTone.Danger

        /**
         * The line under the title tells a state or an error, so it is shown in full: the lead is a status symbol, or the
         * lead or the badge is in the warning or the danger tone.
         */
        val isStatusLine: Boolean
            get() {
                val symbol = lead as? TabLead.Drawable.Symbol
                return symbol?.status == true || listOfNotNull(symbol?.tone, badge?.tone).any { it == TabTone.Warning || it == TabTone.Danger }
            }

        /** The actions the end swipe offers (the destructive ones) and the start swipe (the first of the others). */
        val trailingActions: List<Action> get() = actions.filter { it.isDestructive }
        val leadingActions: List<Action> get() = plainActions.take(1)

        /** The menu's first part; [trailingActions] come after a divider. */
        val plainActions: List<Action> get() = actions.filter { !it.isDestructive }
    }

    data class Badge(val text: String, val tone: TabTone)

    data class Action(
        val id: String,
        val title: String,
        val isDestructive: Boolean,
        /** The question asked first; null: the action runs at once. */
        val confirm: String?,
        /** The form the action opens instead of being sent; null: it is sent. */
        val form: String? = null,
        /** A [TabIcons] name this app knows; null: words only. */
        val icon: String? = null,
        /** What the app does itself, with no request to the module; null: the action opens its [form] or is sent. */
        val kind: TabAction.Kind? = null,
    ) {
        constructor(action: TabAction) : this(
            id = action.id,
            title = action.title,
            isDestructive = action.style == TabActionStyle.Destructive,
            // A form is the question itself, and what the app does itself needs none: neither asks anything first.
            confirm = if (action.form == null && action.kind == null) action.confirm else null,
            form = action.form,
            icon = action.icon?.takeIf { TabIcons.lucide(it) != null },
            kind = action.kind,
        )
    }

    /** No section has a row. */
    val isEmpty: Boolean get() = sections.all { it.rows.isEmpty() }

    fun row(section: String, row: String): Row? = sections.firstOrNull { it.id == section }?.rows?.firstOrNull { it.id == row }

    companion object {
        /**
         * [document] as the screen draws it; [label] is the tab's label, the title when the document has none. [pages]: the
         * hub serves the pages of rows (discovery's `tab_pages`); without it a row's `page` is ignored.
         */
        fun of(document: TabDocument, label: String, pages: Boolean = true): TabScreen = TabScreen(
            title = document.title ?: label,
            empty = document.empty?.let { Empty(it.title, it.text) },
            actions = document.actions.take(TabDocument.MAX_ACTIONS).map(::Action),
            attention = document.attention?.let {
                // The hub refuses a style here: a guard.
                Attention(it.title, it.subtitle, it.tone, Action(it.action).copy(isDestructive = false))
            },
            sections = document.sections.map { section ->
                Section(
                    id = section.id,
                    header = section.title,
                    footer = section.shownFooter,
                    preview = section.preview,
                    search = section.search,
                    rows = section.rows.map { row ->
                        val actions = row.actions.map(::Action)
                        val page = pages && row.page
                        val url = row.httpsUrl
                        Row(
                            id = row.id,
                            section = section.id,
                            emoji = row.emoji,
                            title = row.title,
                            subtitle = row.subtitle,
                            detail = row.detail,
                            badge = row.badge?.let { Badge(it.text, it.tone) },
                            url = url,
                            actions = actions,
                            people = row.people.take(TabLimits.MAX_PEOPLE),
                            page = page,
                            lead = row.lead?.drawable,
                            // The hub refuses a `tap` next to a page or a link, or one that names no action: a guard.
                            tap = if (page || url != null) null else actions.firstOrNull { it.id == row.tap },
                        )
                    },
                )
            },
        )
    }
}

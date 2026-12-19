package familyhub.app.model

import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabTone

/**
 * What a tab's screen draws, mapped from a module's [TabDocument] (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabScreen.swift`,
 * family-hub v1.11.0; `fh:docs/CONTRACT.md`, "Tabs"). Every text is plain text and is drawn as it is: nothing here is ever
 * markup.
 *
 * @property title the large title: the document's, else the tab's label.
 * @property empty shown when no section has a row; null: the app's own words.
 * @property actions the document's own actions, buttons in the screen's header (at most [TabDocument.MAX_ACTIONS]).
 */
data class TabScreen(
    val title: String,
    val sections: List<Section>,
    val empty: Empty?,
    val actions: List<Action> = emptyList(),
) {
    data class Empty(val title: String, val text: String?)

    data class Section(val id: String, val header: String?, val footer: String?, val rows: List<Row>)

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
    ) {
        /** The host the confirmation shows, in ASCII (punycode for an internationalized name). */
        val host: String? get() = url?.let(LinkHost::ascii)

        /** The actions the end swipe offers (the destructive ones) and the start swipe (the rest), in order. */
        val trailingActions: List<Action> get() = actions.filter { it.isDestructive }
        val leadingActions: List<Action> get() = actions.filter { !it.isDestructive }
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
    ) {
        constructor(action: TabAction) : this(
            id = action.id,
            title = action.title,
            isDestructive = action.style == TabActionStyle.Destructive,
            // A form is the question itself: an action that opens one asks nothing first.
            confirm = if (action.form == null) action.confirm else null,
            form = action.form,
        )
    }

    /** No section has a row. */
    val isEmpty: Boolean get() = sections.all { it.rows.isEmpty() }

    fun row(section: String, row: String): Row? = sections.firstOrNull { it.id == section }?.rows?.firstOrNull { it.id == row }

    companion object {
        /** [document] as the screen draws it; [label] is the tab's label, the title when the document has none. */
        fun of(document: TabDocument, label: String): TabScreen = TabScreen(
            title = document.title ?: label,
            empty = document.empty?.let { Empty(it.title, it.text) },
            actions = document.actions.take(TabDocument.MAX_ACTIONS).map(::Action),
            sections = document.sections.map { section ->
                Section(
                    id = section.id,
                    header = section.title,
                    footer = section.footer,
                    rows = section.rows.map { row ->
                        Row(
                            id = row.id,
                            section = section.id,
                            emoji = row.emoji,
                            title = row.title,
                            subtitle = row.subtitle,
                            detail = row.detail,
                            badge = row.badge?.let { Badge(it.text, it.tone) },
                            url = row.httpsUrl,
                            actions = row.actions.map(::Action),
                        )
                    },
                )
            },
        )
    }
}

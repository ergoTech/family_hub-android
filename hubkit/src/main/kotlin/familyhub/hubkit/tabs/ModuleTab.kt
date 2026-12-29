package familyhub.hubkit.tabs

/**
 * A module's own tab: the label and the icon its manifest declares
 * (`fh:ios/HubKit/Sources/HubKit/Tabs/TabModels.swift`, `ModuleTab`).
 */
data class ModuleTab(
    /** Language code ("en", "uk", "pt-BR") → the tab's label; "en" is always there. */
    val title: Map<String, String>,
    /** One of the contract's tab icons. */
    val icon: String,
    /**
     * The viewer's own pin: the tab shows in their tab bar. Null when the hub does not say (an older hub, which has no
     * pins: every tab is in the bar).
     */
    val pinned: Boolean? = null,
) {
    /**
     * The label in [language] (a BCP 47 tag): that language, else its primary language ("pt" for "pt-BR"), else
     * English, else any (the first by key). "" when there is none.
     */
    fun label(language: String): String {
        title[language]?.let { return it }
        val primary = language.substringBefore('-')
        title[primary]?.let { return it }
        // Sorted, so the pick is stable.
        title.entries.sortedBy { it.key }.firstOrNull { it.key.substringBefore('-') == primary }?.let { return it.value }
        return title["en"] ?: title.keys.minOrNull()?.let { title[it] } ?: ""
    }
}

/**
 * A module's name for the person, wherever the app shows one (family-hub v1.18.0; `displayName` of the Swift models):
 * its tab's [title] in [language] ([ModuleTab.label]), else the [manifestName], which is all a module without a tab has.
 * The connector in an assistant keeps the manifest's name and does not come here.
 */
fun moduleDisplayName(manifestName: String, title: Map<String, String>?, language: String): String =
    title?.let { ModuleTab(it, icon = "").label(language) }.orEmpty().ifEmpty { manifestName }

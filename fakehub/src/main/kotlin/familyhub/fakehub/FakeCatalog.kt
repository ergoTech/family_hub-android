package familyhub.fakehub

import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabSection
import java.time.Instant

/**
 * What [FakeHub] knows about modules, per scenario (`FakeCatalog` of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubDemo.swift`):
 * the web mocks' samples ([MOCK]) or the demo family's ([DemoData]).
 */
internal class FakeCatalog(
    /** Repo → the manifest its root holds. */
    val known: Map<String, Manifest>,
    /** Repo → release tags with their commits, the highest first. */
    val releases: Map<String, List<Pair<String, String>>>,
    /** Module → its tab. */
    val tabs: Map<String, ModuleTab>,
    /** Module → the kinds its manifest declares in `notify`. */
    val notify: Map<String, List<NotifyKind>>,
    /** Module → the document's own actions. */
    val docActions: Map<String, List<TabAction>>,
    val tabEmpty: TabEmpty,
    val words: Words,
    /** The modules' `icon.png`. */
    val icons: Map<String, FakeData.MockIcon>,
    /** The modules whose tab is pinned to the bar at first; null: every module with a tab. */
    val pinnedByDefault: Set<String>? = null,
    /** The manifest of a repo the catalogue does not know. */
    val generic: (String) -> Manifest,
    /** A module's tab as it starts, at the hub's time. */
    val tabSections: (String, Instant) -> List<TabSection>,
    /** The page of a row that says `page`: module, section, row, the hub's time. */
    val tabPage: (String, String, String, Instant) -> TabPage? = { _, _, _, _ -> null },
    /** The people-and-pages sample in this catalogue's words. */
    val tasks: FakeTasks = FakeTasks.SAMPLE,
    /** The browser sample in this catalogue's words. */
    val elements: FakeElements = FakeElements.SAMPLE,
) {
    /** What a fake module answers a tab action with. */
    class Words(
        val gone: String,
        /** A document action that is not there (any more). */
        val documentGone: String,
        val marked: String,
        val deleted: String,
        val unavailable: String,
        val done: String,
    )

    companion object {
        /** The web mocks' samples. */
        val MOCK = FakeCatalog(
            known = FakeData.known,
            releases = FakeData.releases,
            tabs = FakeData.tabs,
            notify = FakeData.notify,
            docActions = FakeData.docActions,
            tabEmpty = FakeData.tabEmpty,
            words = Words(
                gone = "It is already gone: refresh the tab.",
                documentGone = "This is no longer there: reload the tab.",
                marked = "Marked as read",
                deleted = "Deleted",
                unavailable = "This action is not available in the demo.",
                done = "Done",
            ),
            icons = FakeData.icons,
            generic = FakeData::genericManifest,
            tabSections = { module, _ -> FakeData.tabSections(module) },
        )
    }
}

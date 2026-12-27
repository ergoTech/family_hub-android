package familyhub.app.ui

import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.RowPageModel
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabFact
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPerson
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import kotlinx.coroutines.runBlocking

// A tab, a row's page and a section with everything the contract lets them have, shared by the screenshot and the
// accessibility tests.

private val alice = TabPerson("alice", "You", initial = "A", me = true, color = 1)
private val bella = TabPerson("bella", "Bella", color = 4)
private val carlos = TabPerson("carlos", "Carlos", color = 2)
private val dana = TabPerson("dana", "Dana", color = 3)

private val done = TabAction("done", "Done", icon = "checkmark")
private val delete = TabAction("delete", "Delete", TabActionStyle.Destructive, confirm = "Delete it?", icon = "trash")
private val connect = TabAction("pair", "Connect a computer", icon = "link")

internal val everyRowDocument = TabDocument(
    title = "Everything",
    actions = listOf(TabAction("add", "New task", icon = "plus"), TabAction("all", "Read all")),
    sections = listOf(
        TabSection(
            "today", "Today",
            rows = listOf(
                TabRow(
                    "t1", "Check Bella's homework", detail = "21:15", emoji = "👧", page = true, people = listOf(alice, bella),
                    badge = TabBadge("snoozed", TabTone.Warning), actions = listOf(done, delete),
                ),
                TabRow(
                    "t2", "Buy tickets to the amusement park for the whole family before the weekend sale ends", emoji = "🎟️",
                    detail = "Mon, 1 Mar, 19:00", page = true, people = listOf(bella, carlos, dana),
                ),
                TabRow("t3", "Water the plants", detail = "20:30", subtitle = "The balcony too", emoji = "🌱", actions = listOf(done)),
                TabRow("t4", "No picture of its own", subtitle = "Room 12", url = "https://school.example.org/a"),
            ),
        ),
        TabSection(
            "leads", "Leads", footer = "In the last 24 hours.",
            rows = listOf(
                TabRow("c1", "alice-macbook", badge = TabBadge("online", TabTone.Success), page = true, lead = TabLead.symbol("laptop")),
                TabRow("l1", "greenmarket.example", subtitle = "shop.greenmarket.example", page = true, lead = TabLead.monogram("g", "greenmarket.example")),
                TabRow("s1", "library.example", detail = "16 min ago", subtitle = "signed in", lead = TabLead.symbol("done", TabTone.Success)),
                TabRow("s2", "bank.example", detail = "2 h ago", subtitle = "refused", badge = TabBadge("failed", TabTone.Danger), lead = TabLead.symbol("failed", TabTone.Danger)),
                TabRow("s3", "cinema.example", detail = "3 h ago", subtitle = "timed out", badge = TabBadge("old"), lead = TabLead.symbol("skipped")),
                TabRow("s4", "power.example", detail = "4 h ago", subtitle = "look at it", lead = TabLead.symbol("attention", TabTone.Warning)),
                TabRow("s5", "travel.example", detail = "now", subtitle = "waiting", badge = TabBadge("asks you", TabTone.Accent), lead = TabLead.symbol("waiting", TabTone.Accent)),
                TabRow("pair", "Connect a computer", actions = listOf(connect), lead = TabLead.symbol("link", TabTone.Accent), tap = "pair"),
            ),
        ),
        TabSection(
            "logins", "Logins", preview = 2,
            rows = listOf("greenmarket", "library", "cinema", "schoolportal", "bank").map {
                TabRow(it, "$it.example", subtitle = "www.$it.example", actions = listOf(delete), lead = TabLead.monogram(it.take(1), it))
            },
        ),
    ),
)

internal val everyBlockPage = TabPage(
    emoji = "👧", title = "Check Bella's homework", subtitle = "today, 21:15", badge = TabBadge("call", TabTone.Accent),
    blocks = listOf(
        TabBlock("people", "For whom", people = listOf(alice, bella, carlos, dana)),
        TabBlock("text", "Text", text = "See whether Bella did her maths homework.\nIf not, sit down together for 20 minutes."),
        TabBlock("chart", "Of a newer hub"),
        TabBlock(
            "facts", "When",
            facts = listOf(
                TabFact("Next", "today, 21:15"), TabFact("Repeat", "Every week"),
                TabFact("Where", "At the kitchen table, once the dishes are done and the television is off"),
            ),
        ),
    ),
    actions = listOf(
        done, TabAction("snooze", "Snooze", icon = "clock"), TabAction("pause", "Pause"),
        delete.copy(title = "Delete task"),
    ),
    edit = TabAction("edit", "Edit", form = "task"),
)

/** An app whose school tab is [everyRowDocument], every row's page [page]. Close it after use. */
internal fun everyRowApp(page: TabPage = everyBlockPage): FamilyApp = FamilyApp.make(
    stepUpFresh = true,
    client = { fake ->
        object : HubApi by fake {
            override suspend fun tab(moduleId: String, language: String) = everyRowDocument

            override suspend fun tabPage(moduleId: String, language: String, section: String, row: String) = page
        }
    },
)

internal fun FamilyApp.tabModel(): ModuleTabModel = ModuleTabModel("school", "Diary", hub, "en").also { runBlocking { it.load() } }

internal fun FamilyApp.pageModel(): RowPageModel = RowPageModel("today", "t1", tabModel()).also { runBlocking { it.load() } }

/** An app whose school tab is FakeHub's browser [sample]. Close it after use. */
internal fun elementsApp(sample: FakeHub.ElementsSample): FamilyApp =
    FamilyApp.make(stepUpFresh = true).also { it.fake.offerTabElements(sample) }

/** The page of the sample's vault: `paired`, or `pairing` once a code was asked for. */
internal fun FamilyApp.vaultPage(row: String): RowPageModel = runBlocking {
    val list = tabModel()
    if (row == "pairing") list.perform(TabActionRequest("vault", "pair", "pair"))
    RowPageModel("vault", row, list).also { it.load() }
}

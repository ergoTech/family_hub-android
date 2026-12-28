package familyhub.fakehub

import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabAttention
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabFact
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSearch
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import java.time.Instant

/** What the browser sample ([FakeElements]) has now, kept by the fake hub ([PushState.elements]). */
internal data class MElements(
    /** The module whose tab the sample is. */
    val module: String,
    val running: Boolean,
    /** The assistant waits for the person: the attention card. */
    val waiting: Boolean,
    val files: List<String>,
    val shared: Set<String>,
    val sites: List<String>,
    val vault: Vault,
) {
    enum class Vault { Unpaired, Pairing, Paired }
}

/**
 * A sample of the tab elements that came with family-hub v1.18.0 (the attention card, section search, file types, the
 * `copy`, `url` and `live` actions, the `qr` and `steps` blocks, facts in mono, phone variants): an assistant's browser
 * with its files, its sites and its connection to the vault. After
 * `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubElements.swift` (family-hub v1.22.0) and the tab of the module it draws,
 * `internal/tab/tab.go` of devXpro/browser v1.5.0, whose texts it takes. Unlike the iPhone's it changes with its actions.
 * [FakeHub.offerTabElements] puts it on the school diary's tab; the demo's browser is this module too, in the words of
 * [tr]. All data is invented.
 *
 * @param clock the time some minutes before now, as the person's clock shows it.
 */
internal class FakeElements(
    private val tr: (String) -> String = { it },
    private val clock: (now: Instant, minutesAgo: Long) -> String = { _, ago -> SAMPLE_CLOCK.getValue(ago) },
) {
    private class File(val id: String, val name: String, val size: String, val unit: String, val ago: String?, val symbol: String)

    /** [tr] of a text with one `%@`, filled with [argument]. */
    private fun tr(english: String, argument: String): String = tr(english).replace("%@", argument)

    val tab = ModuleTab(title = mapOf("en" to tr("Browser")), icon = "globe")

    fun start(module: String, sample: FakeHub.ElementsSample) = MElements(
        module = module,
        running = sample != FakeHub.ElementsSample.Empty,
        waiting = sample == FakeHub.ElementsSample.Handoff,
        files = if (sample == FakeHub.ElementsSample.Empty) emptyList() else FILES.map { it.id },
        shared = setOf("f1"),
        sites = if (sample == FakeHub.ElementsSample.Empty) emptyList() else SITES,
        vault = if (sample == FakeHub.ElementsSample.Empty) MElements.Vault.Unpaired else MElements.Vault.Paired,
    )

    private val request = tr("Solve the captcha on %@ and tap “Done”", SITES.first())

    /** What the hand-off's screen says to the person: the assistant's words, and whose they are. */
    val handoffWords = tr("Your assistant says: “%@”", request)

    private fun destructive(id: String, title: String, icon: String, confirm: String? = null) =
        TabAction(id, tr(title), TabActionStyle.Destructive, confirm = confirm?.let { tr(it) }, icon = icon)

    private val screen = TabAction("screen", tr("Open browser screen"), icon = "screen", live = HANDOFF)

    /** Posted, as the real module's is: its answer names the live screen. */
    private val openScreen = TabAction("open", tr("Open browser screen"), icon = "screen")
    private val cancel = destructive("cancel", "Cancel", "disconnect")
    private val unpair = destructive(
        "unpair", "Disconnect", "disconnect",
        "Disconnect the browser from Vault? Assistants can no longer log in through it.",
    )

    fun document(state: MElements, origin: String, now: Instant) = TabDocument(
        title = tr("Browser"),
        sections = listOfNotNull(
            session(state, now), files(state, origin), profile().takeIf { state.sites.isNotEmpty() }, sites(state),
            reset().takeIf { state.sites.isNotEmpty() }, vault(state),
        ),
        refreshAfter = 15,
        attention = if (!state.waiting) {
            null
        } else {
            TabAttention(
                title = request,
                subtitle = tr("Your assistant's request · since %@", clock(now, WAITS)),
                action = screen,
            )
        },
    )

    private fun session(state: MElements, now: Instant): TabSection {
        val row = if (state.running) {
            TabRow(
                "state", tr("Running · %@", SITES.first()),
                subtitle = tr("since %@", clock(now, RUNS)) + " · " + tr("stays open until %@", clock(now, -HOLDS)),
                actions = listOf(openScreen, destructive("end", "End", "power", "End the session? Your profile is kept.")),
                lead = TabLead.symbol("play", TabTone.Success),
            )
        } else {
            TabRow("state", tr("Not running"), lead = TabLead.symbol("moon"))
        }
        val footer = tr("Your assistant starts it when it needs a browser.").takeIf { !state.running }
        return TabSection("session", tr("Session"), footer = footer, rows = listOf(row))
    }

    private fun files(state: MElements, origin: String): TabSection {
        val rows = FILES.filter { it.id in state.files }.map { file(state, it, origin) }
        return TabSection(
            "files", tr("Files"), preview = 5, search = TabSearch(tr("Search files")).takeIf { rows.isNotEmpty() },
            footer = tr("Only you see the files the browser downloads. They are kept 30 days unless you share them."),
            rows = rows.ifEmpty { listOf(TabRow("none", tr("No downloads yet"), lead = TabLead.symbol("download"))) },
        )
    }

    private fun file(state: MElements, file: File, origin: String): TabRow {
        val shared = file.id in state.shared
        // The module's public sub-path on the hub: such a link opens with no question.
        val link = "$origin/api/${state.module}/public/f/T0k3n/${file.name}"
        return TabRow(
            file.id, file.name,
            subtitle = listOfNotNull(tr("%@ ${file.unit}", file.size), file.ago?.let { tr(it) }).joinToString(" · "),
            badge = when {
                shared -> TabBadge(tr("shared"), TabTone.Accent)
                file.ago == null -> TabBadge(tr("3 days left"), TabTone.Warning)
                else -> null
            },
            actions = listOfNotNull(
                TabAction("download", tr("Download"), icon = "download", url = link),
                TabAction("copy-link", tr("Copy link"), icon = "copy", copy = link).takeIf { shared },
                if (shared) {
                    TabAction("unpublish", tr("Stop sharing"), icon = "disconnect")
                } else {
                    TabAction("publish", tr("Share for 24 h"), icon = "share")
                },
                destructive("delete", "Delete", "trash", "Delete the file? Its link stops working too."),
            ),
            lead = TabLead.symbol(file.symbol),
        )
    }

    private fun profile() = TabSection(
        "profile", tr("Profile"), footer = tr("The last save left out %@: too much data.", "ads.example.net"),
        rows = listOf(TabRow("trimmed", tr("Some site data wasn't saved"), lead = TabLead.symbol("attention", TabTone.Warning))),
    )

    private fun sites(state: MElements) = TabSection(
        "sites", tr("Sites"), preview = 3,
        rows = state.sites.map { site ->
            TabRow(
                site, site, lead = TabLead.monogram(site.take(2), key = site),
                actions = listOf(
                    destructive("clear", "Clear data", "trash", "Delete this site's cookies and data? You'll be logged out of it."),
                ),
            )
        }.ifEmpty { listOf(TabRow("none", tr("Nothing saved yet"), lead = TabLead.symbol("globe"))) },
    )

    private fun reset() = TabSection(
        "reset", footer = tr("Deletes every cookie, login and site data of the browser."),
        rows = listOf(
            TabRow(
                "reset", tr("Reset profile"), lead = TabLead.symbol("reset", TabTone.Danger), tap = "reset",
                actions = listOf(
                    destructive("reset", "Reset", "reset", "Reset the whole browser profile? You'll be logged out of every site."),
                ),
            ),
        ),
    )

    private fun vault(state: MElements): TabSection {
        val open = tr("Assistants can log in to sites with your Vault logins without seeing the passwords.")
        return when (state.vault) {
            MElements.Vault.Unpaired -> TabSection(
                "vault", tr("Vault"), footer = open,
                rows = listOf(
                    TabRow(
                        "pair", tr("Connect to Vault"), actions = listOf(TabAction("pair", tr("Connect"), icon = "link")),
                        lead = TabLead.symbol("link", TabTone.Accent), tap = "pair",
                    ),
                ),
            )
            MElements.Vault.Pairing -> TabSection(
                "vault", tr("Vault"), footer = open,
                phoneFooter = tr("Open the code, copy it and paste it in Vault: “New connection”."),
                rows = listOf(
                    TabRow(
                        "pairing", tr("Code for Vault"), subtitle = tr("The code is valid for 9 more min"),
                        actions = listOf(cancel), page = true, lead = TabLead.symbol("qrcode", TabTone.Accent),
                    ),
                ),
            )
            MElements.Vault.Paired -> TabSection(
                "vault", tr("Vault"),
                rows = listOf(
                    TabRow(
                        "paired", tr("Connected to Vault"), subtitle = tr("Checked %@", tr("2 h ago")),
                        badge = TabBadge(tr("connected"), TabTone.Success), actions = listOf(unpair), page = true,
                        lead = TabLead.symbol("done", TabTone.Success),
                    ),
                ),
            )
        }
    }

    /** The page of the vault's row: the code to pair with (the `qr` and `steps` blocks), or the connection (facts in mono). */
    fun page(state: MElements, section: String, row: String): TabPage? = when {
        section != "vault" -> null
        row == "pairing" && state.vault == MElements.Vault.Pairing -> {
            val open = tr("Open Vault and tap “New connection”.")
            val paste = tr("Paste the code and confirm: the browser connects by itself.")
            TabPage(
                title = tr("Connecting to Vault"), subtitle = tr("The code is valid for 9 more min"),
                blocks = listOf(
                    TabBlock("qr", tr("Enter or scan in Vault"), text = "K7QXM2PAR9TDW4HE", caption = "K7QX M2PA R9TD W4HE"),
                    TabBlock(
                        "steps", tr("How to connect"), steps = listOf(open, paste),
                        phoneSteps = listOf(tr("Copy the code."), open, paste),
                    ),
                ),
                actions = listOf(cancel), lead = TabLead.symbol("qrcode", TabTone.Accent),
            )
        }
        row == "paired" && state.vault == MElements.Vault.Paired -> TabPage(
            title = tr("Connected to Vault"),
            blocks = listOf(
                TabBlock(
                    "facts",
                    facts = listOf(
                        TabFact(tr("Connection"), tr("Browser (%@)", "Alice")),
                        TabFact(tr("Browser key"), "YWKM KTLR HZN7 PWC2", mono = true),
                        TabFact(tr("Your phone"), "B3DF 6SAX B3X2 OPHT", mono = true),
                        TabFact(tr("Checked"), tr("2 h ago")),
                    ),
                ),
            ),
            actions = listOf(unpair), lead = TabLead.symbol("done", TabTone.Success),
        )
        else -> null
    }

    /** The state after [action] of the row [row] ("" for the document's own), and what the module says; null for an action it lacks. */
    fun act(state: MElements, row: String, action: String): Pair<MElements, TabActionResult>? {
        fun said(changed: MElements, toast: String?, live: String? = null) =
            changed to TabActionResult(toast = toast?.let { tr(it) }, live = live)
        return when (action) {
            "open" -> said(state, null, WATCH)
            "end" -> said(state.copy(running = false, waiting = false), "Ending: the profile is saved first.")
            "publish" -> said(state.copy(shared = state.shared + row), "The link works for 24 hours.")
            "unpublish" -> said(state.copy(shared = state.shared - row), "The link no longer works.")
            "delete" -> said(state.copy(files = state.files - row), "Deleted.")
            "clear" -> said(state.copy(sites = state.sites - row), "Its data is deleted at the next start.")
            "reset" -> said(state.copy(running = false, waiting = false, sites = emptyList()), "The profile is reset.")
            "pair" -> said(state.copy(vault = MElements.Vault.Pairing), null)
            "cancel" -> said(state.copy(vault = MElements.Vault.Unpaired), "Cancelled.")
            "unpair" -> said(state.copy(vault = MElements.Vault.Unpaired), "Disconnected from Vault.")
            else -> null
        }
    }

    companion object {
        /** The live screen the assistant waits at, and the one of its own work, to watch (`FakeLive.kt`). */
        const val HANDOFF = "l-0123456789abcdef"
        const val WATCH = "l-fedcba9876543210"

        /** Minutes since the browser started and since the assistant asked, and the ones it stays open for. */
        private const val RUNS = 14L
        private const val WAITS = 6L
        private const val HOLDS = 36L

        /** The sample's clock stands at 12:24. */
        private val SAMPLE_CLOCK = mapOf(RUNS to "12:10", WAITS to "12:18", -HOLDS to "13:00")

        /** The newest first; the one without a time is about to be deleted. */
        private val FILES = listOf(
            File("f1", "tickets-krakow.pdf", "248", "KB", "2 h ago", "file-pdf"),
            File("f2", "invoice-12-2026.pdf", "96", "KB", "5 h ago", "file-pdf"),
            File("f3", "shop-window.png", "1.4", "MB", "yesterday", "file-image"),
            File("f4", "statement.csv", "18", "KB", "yesterday", "file-sheet"),
            File("f5", "orders-2026.zip", "3.2", "MB", null, "file-archive"),
            File("f6", "lease.docx", "41", "KB", "yesterday", "file-doc"),
            File("f7", "receipt.txt", "2", "KB", "yesterday", "file-text"),
        )
        private val SITES = listOf("shop", "mail", "tickets", "bank", "maps", "news").map { "$it.example.net" }

        /** The sample in English. */
        val SAMPLE = FakeElements()
    }
}

package familyhub.fakehub

import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabFact
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPerson
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import java.time.Instant

/** A task of the sample module ([FakeTasks]), kept by the fake hub ([PushState.tasks]). */
internal data class MTask(
    val id: String,
    val emoji: String,
    val title: String,
    val text: String = "",
    /** RFC 3339 with the offset. */
    val at: String,
    /** The day shown before the time ("Mon, 14 Dec"); null: today. */
    val day: String? = null,
    val people: List<String> = emptyList(),
    val alert: String = "none",
    val repeat: String = "none",
    val snoozed: Boolean = false,
    val paused: Boolean = false,
    val page: Boolean = true,
) {
    /** "21:15" of [at]. */
    val time: String get() = if (at.length >= 16) at.substring(11, 16) else ""

    val section: String get() = if (day == null) FakeTasks.TODAY else FakeTasks.LATER
}

/**
 * The people-and-pages sample of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubPeople.swift` (family-hub v1.17.1): a module of
 * family tasks, whose rows name people and have pages (people, a text, facts, buttons), one row with an action and no
 * page, and a header "+" that opens a form with an emoji, a text area, people and choices. "Edit" on a page opens the
 * same form with the task's values. [FakeHub.offerPeoplePages] puts it on the school diary's tab; the demo's reminders
 * are this module too, in the words of [tr].
 *
 * @param family the family's people in the order they joined, the viewer first.
 * @param newAt the time a new task starts with (RFC 3339), at the hub's time.
 * @param dayOf the day shown for a saved time, null for today; the sample's saved tasks are all today's, as on iOS.
 */
internal class FakeTasks(
    private val family: List<Person>,
    private val tr: (String) -> String = { it },
    private val newAt: (Instant) -> String = { NEW_AT },
    private val dayOf: (at: String, now: Instant) -> String? = { _, _ -> null },
) {
    /** A person of the sample. [initial] is set for the viewer, who is named by the word for "you". */
    class Person(val id: String, val name: String, val initial: String? = null, val me: Boolean = false)

    /** The module's refusal of a value, at the form's [field]. */
    class Refused(val field: String, override val message: String) : Exception(message)

    val addAction = TabAction(id = "add", title = tr("New task"), form = FORM, icon = "plus")

    private val repeats = listOf(
        "none" to tr("No"), "daily" to tr("Every day"), "weekly" to tr("Every week"), "monthly" to tr("Every month"),
    )

    /** The colour the hub gives the [index]-th person of the family. */
    private fun color(index: Int): Int = PeoplePalette.familyOrder[index % PeoplePalette.familyOrder.size]

    private fun people(task: MTask): List<TabPerson> = family.mapIndexedNotNull { i, p ->
        if (p.id in task.people) TabPerson(p.id, p.name, p.initial, p.me, color(i)) else null
    }

    private fun badge(task: MTask, call: Boolean): TabBadge? = when {
        task.paused -> TabBadge(tr("paused"))
        task.snoozed -> TabBadge(tr("snoozed"), TabTone.Warning)
        call && task.alert == "call" -> TabBadge(tr("call"), TabTone.Accent)
        else -> null
    }

    private fun delete(title: String) =
        TabAction(id = "delete", title = title, style = TabActionStyle.Destructive, confirm = tr("Delete this task?"))

    private fun row(task: MTask): TabRow {
        // A reminder only for the viewer names nobody, as a real module sends it; a shared one names everyone.
        val everyone = people(task)
        val done = TabAction(id = "done", title = tr("Done"))
        return TabRow(
            id = task.id, title = task.title, detail = task.day?.let { "$it, ${task.time}" } ?: task.time, emoji = task.emoji,
            badge = badge(task, call = false),
            actions = if (task.page) listOf(done, delete(tr("Delete"))) else listOf(done),
            people = if (everyone.singleOrNull()?.me == true) emptyList() else everyone,
            page = task.page,
        )
    }

    fun sections(tasks: List<MTask>): List<TabSection> = listOf(TODAY to tr("Today"), LATER to tr("Later"))
        .map { (id, title) -> TabSection(id = id, title = title, rows = tasks.filter { it.section == id }.map(::row)) }
        .filter { it.rows.isNotEmpty() }

    private fun pageActions(task: MTask): List<TabAction> = listOf(
        TabAction(id = "done", title = tr("Done"), icon = "checkmark"),
        TabAction(id = "snooze", title = tr("Snooze"), icon = "clock"),
        if (task.paused) {
            TabAction(id = "resume", title = tr("Resume"), icon = "play")
        } else {
            TabAction(id = "pause", title = tr("Pause"), icon = "pause")
        },
        delete(tr("Delete task")).copy(icon = "trash"),
    )

    /** The actions a row or its page offers, the page's "Edit" among them. */
    fun offered(task: MTask): List<TabAction> =
        if (task.page) pageActions(task) + TabAction(id = "edit", title = tr("Edit"), form = FORM) else row(task).actions

    fun page(task: MTask): TabPage {
        val people = people(task)
        val status = tr(if (task.paused) "paused" else if (task.snoozed) "snoozed" else "waiting")
        val next = task.day ?: tr("today, %@").replace("%1\$@", task.time).replace("%@", task.time)
        val facts = listOf(
            TabFact(tr("Next"), next),
            TabFact(tr("Repeat"), repeats.firstOrNull { it.first == task.repeat }?.second ?: tr("No")),
            TabFact(tr("Status"), status),
        )
        return TabPage(
            emoji = task.emoji, title = task.title, subtitle = next, badge = badge(task, call = true),
            blocks = buildList {
                if (people.isNotEmpty()) add(TabBlock("people", tr("For whom"), people = people))
                if (task.text.isNotEmpty()) add(TabBlock("text", tr("Text"), text = task.text))
                add(TabBlock("facts", tr("When"), facts = facts))
            },
            actions = pageActions(task),
            edit = TabAction(id = "edit", title = tr("Edit"), form = FORM),
        )
    }

    /** [tasks] after [action] of the task [id], with the module's toast; null for an action it does not have. */
    fun act(tasks: List<MTask>, id: String, action: String): Pair<List<MTask>, String>? {
        fun changed(change: (MTask) -> MTask) = tasks.map { if (it.id == id) change(it) else it }
        return when (action) {
            "done" -> tasks.filter { it.id != id } to tr("Done")
            "delete" -> tasks.filter { it.id != id } to tr("Deleted")
            "snooze" -> changed { it.copy(snoozed = true) } to tr("Snoozed")
            "pause" -> changed { it.copy(paused = true) } to tr("Paused")
            "resume" -> changed { it.copy(paused = false) } to tr("Resumed")
            else -> null
        }
    }

    /** The task form as the hub answers it for [task] (null: a new one): the family as options, the values filled in. */
    fun form(task: MTask?, now: Instant): ModuleForm {
        val shown = task ?: MTask(id = "", emoji = "🔔", title = "", at = newAt(now), people = listOf(family.first().id), alert = "call")
        val options = family.mapIndexed { i, p -> FormOption(p.id, p.name, initial = p.initial, me = p.me, color = color(i)) }
        fun text(english: String) = LocalizedText(mapOf("en" to tr(english)))
        return ModuleForm(
            id = FORM, title = text("Task"), submit = text("Save"),
            fields = listOf(
                FormField("emoji", text("Emoji"), SetupFieldType.Emoji, value = shown.emoji),
                FormField("title", text("Title"), SetupFieldType.Text, required = true, value = shown.title),
                FormField("text", text("Text"), SetupFieldType.Textarea, value = shown.text),
                FormField("when", text("When"), SetupFieldType.Datetime, required = true, value = shown.at),
                FormField(
                    "people", text("For whom"), SetupFieldType.People, required = true, options = options,
                    value = family.map { it.id }.filter { it in shown.people }.joinToString(","),
                ),
                FormField(
                    "alert", text("How to remind"), SetupFieldType.Choice, value = shown.alert,
                    options = listOf(FormOption("call", tr("Call"), "📞"), FormOption("none", tr("List only"), "🔕")),
                ),
                FormField(
                    "repeat", text("Repeat"), SetupFieldType.Choice, value = shown.repeat,
                    options = repeats.map { (id, label) -> FormOption(id, label) },
                ),
            ),
        )
    }

    /** [tasks] with the form's [values] saved into the task [id] ("": a new one), and the toast. Throws [Refused]. */
    fun save(tasks: List<MTask>, id: String, values: Map<String, String>, now: Instant): Pair<List<MTask>, String> {
        val title = values["title"].orEmpty().trim()
        if (title.isEmpty()) throw Refused("title", tr("Write the title."))
        val people = values["people"].orEmpty().split(',').filter { it.isNotEmpty() }
        if (!family.map { it.id }.containsAll(people)) throw Refused("people", tr("Someone in the list is not in the family."))
        if (people.isEmpty()) throw Refused("people", tr("Pick at least one person."))
        val old = tasks.firstOrNull { it.id == id }
        val at = values["when"].orEmpty()
        val base = old ?: MTask(id = nextId(tasks), emoji = "", title = "", at = "")
        val saved = base.copy(
            emoji = values["emoji"].orEmpty(), title = title, text = values["text"].orEmpty(),
            at = at.ifEmpty { base.at }, day = if (at.isEmpty() || at == base.at) base.day else dayOf(at, now),
            people = people, alert = values["alert"] ?: "call", repeat = values["repeat"] ?: "none",
        )
        return if (old != null) tasks.map { if (it.id == id) saved else it } to tr("Saved") else (tasks + saved) to tr("Added")
    }

    /** An id no task of [tasks] has: a page or an action names its task by it. */
    private fun nextId(tasks: List<MTask>): String = "t${1 + (tasks.mapNotNull { it.id.drop(1).toIntOrNull() }.maxOrNull() ?: 0)}"

    companion object {
        const val FORM = "task"
        const val TODAY = "today"
        const val LATER = "later"

        /** The time a new task of the sample starts with. */
        private const val NEW_AT = "2027-03-02T09:00:00+01:00"

        /** The sample's family. The viewer keeps the initial of their own name (Alice). */
        val SAMPLE = FakeTasks(
            listOf(
                Person("alice", "You", initial = "A", me = true), Person("bella", "Bella"), Person("carlos", "Carlos"),
                Person("dana", "Dana"),
            ),
        )

        val SAMPLE_TASKS: List<MTask> = listOf(
            MTask(
                "t1", "👧", "Check Bella's homework",
                "See whether Bella did her maths homework and packed her bag for tomorrow. If not, sit down together for 20 minutes.",
                at = "2026-12-12T21:15:00+01:00", people = listOf("alice", "bella"), alert = "call",
            ),
            MTask("t2", "🗑️", "Take out the trash", at = "2026-12-12T20:57:00+01:00", people = listOf("alice"), repeat = "weekly", snoozed = true),
            MTask("t3", "🪴", "Water the plants", at = "2026-12-12T21:30:00+01:00", page = false),
            MTask(
                "t4", "🎟️", "Buy tickets to the amusement park for the whole family before the weekend sale ends",
                "Two adults and two children.", at = "2027-03-01T19:00:00+01:00", day = "Mon, 1 Mar 2027",
                people = listOf("bella", "carlos", "dana"), alert = "call",
            ),
        )
    }
}

package familyhub.fakehub

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.ManifestTool
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.models.SetupStep
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.tabs.FormDatetime
import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabBlock
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.TabFact
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The demo's words in the app's language. [translate] takes the English text of the demo (the key of the iPhone app's
 * `DemoContent` table) and answers its translation; a text with `%@` comes back with it, and the hub fills it in.
 * Unset, every word stays English. [locale] is the language of the dates the demo writes into its rows.
 */
data class DemoWords(val translate: (String) -> String = { it }, val locale: Locale = Locale.ENGLISH)

/**
 * The demo scenario ([Scenario.Demo], `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubDemo.swift`, family-hub v1.17.1): a
 * made-up family and its modules, everything invented (`example.com` addresses), times relative to the hub's clock.
 *
 * Not ported: the module forms other than a reminder's (the diary's and the vault's document actions, a login's "Edit"
 * and "Show", pairing a computer).
 */
internal class DemoData(private val words: DemoWords, private val zone: ZoneId = ZoneId.systemDefault()) {
    private fun tr(english: String): String = words.translate(english)

    /** [tr] of a text with one `%@`, filled with [argument]. */
    private fun tr(english: String, argument: String): String {
        val text = tr(english)
        val marker = if ("%1\$@" in text) "%1\$@" else "%@"
        return text.replace(marker, argument)
    }

    private fun en(english: String) = LocalizedText(mapOf("en" to tr(english)))

    // Dates

    /**
     * [at] as the demo writes it into a row. In English [pattern] is kept; another language gets its own order where
     * it differs, the weekday capitalised and the month with no dot.
     */
    private fun format(pattern: String, at: ZonedDateTime): String {
        val locale = words.locale
        val own = when {
            locale.language != "zh" -> pattern
            pattern == "d MMM" -> "M月d日"
            pattern == "EEE, d MMM" -> "M月d日EEE"
            else -> pattern
        }
        val text = DateTimeFormatter.ofPattern(own, locale).format(at)
        if (locale.language == "en" || pattern == "HH:mm") return text
        return text.replace(".", "").replaceFirstChar { it.titlecase(locale) }
    }

    private fun day(now: Instant, offset: Int, hour: Int = 12, minute: Int = 0): ZonedDateTime =
        now.atZone(zone).toLocalDate().plusDays(offset.toLong()).atTime(hour, minute).atZone(zone)

    // Modules

    private fun tool(name: String, title: String, access: String = "read") = ManifestTool(name, title, access = access)

    private fun field(key: String, label: String, type: SetupFieldType, step: String? = null) =
        ManifestSetupField(key, en(label), type, required = true, step = step)

    private fun loginAndPassword(login: String, password: String) =
        listOf(field("login", login, SetupFieldType.Text), field("password", password, SetupFieldType.Secret))

    private fun manifest(
        id: String,
        name: String,
        description: String,
        version: String,
        tools: List<ManifestTool>,
        database: String? = null,
        volume: Boolean = false,
        egress: List<String> = emptyList(),
        setup: List<ManifestSetupField> = emptyList(),
        processes: Map<String, ModuleManifest.ProcessSpec> = emptyMap(),
    ) = Manifest(
        id = id, name = tr(name), description = tr(description), version = version, tools = tools, processes = processes,
        storage = ModuleManifest.Storage(volume = volume, database = database), egress = egress, setup = setup,
    )

    private val reminders = manifest(
        "reminders", "Reminders",
        "Family reminders that can ring your phone: one list for everyone, one tap to mark a task done.", "2.2.0",
        listOf(
            tool("reminders_list", "List reminders"),
            tool("reminder_create", "Add a reminder", "write"),
            tool("reminder_done", "Mark a reminder done", "write"),
            tool("reminder_snooze", "Snooze a reminder", "write"),
        ),
        database = "mongo",
    )

    private val school = manifest(
        "school", "School Diary", "Grades, the timetable and messages from teachers, read from the school's portal.", "1.4.0",
        listOf(
            tool("grades", "Grades"),
            tool("timetable", "Timetable"),
            tool("messages_list", "Messages from teachers"),
            tool("message_send", "Write to a teacher", "write"),
            tool("message_mark_read", "Mark a message read", "write"),
        ),
        database = "mongo", volume = true, egress = listOf("portal.example.com"),
        setup = loginAndPassword("Diary login", "Diary password"),
        processes = mapOf("worker" to ModuleManifest.ProcessSpec(listOf("python", "-m", "worker"))),
    )

    private val photos = manifest(
        "photos", "Photo Album", "Family albums and the latest photos.", "0.9.2",
        listOf(tool("albums", "Albums"), tool("recent", "Latest photos"), tool("album_create", "Create an album", "write")),
        volume = true, egress = listOf("photos.example.com"),
        setup = loginAndPassword("Photo service login", "Photo service password"),
    )

    /** A personal setup in two steps: an email address, then the emailed code and a sealed password. */
    private val notes = manifest(
        "notes", "Notebook", "Private notes: everyone in the family has a notebook of their own.", "0.3.0",
        listOf(tool("note_search", "Search notes"), tool("note_add", "Add a note", "write")),
        database = "mongo", egress = listOf("notes.example.com"),
        setup = listOf(
            field("login", "Email", SetupFieldType.Text, step = "login"),
            field("code", "Code from the email", SetupFieldType.Text, step = "code"),
            field("password", "Password", SetupFieldType.Sealed, step = "code"),
        ),
    ).copy(
        setupScope = SetupScope.Person,
        setupSteps = listOf(
            SetupStep("login", en("The notebook emails a sign-in code to this address. In the demo, no email is sent.")),
            SetupStep("code", en("Type any code and any password: this is a demo, nothing is checked.")),
        ),
        setupErrors = mapOf(
            "invalid_code" to en("That code didn't work. Type another one."),
            "password_required" to en("Type a password with the code."),
        ),
    )

    private val schoolPortal = manifest(
        "school-portal", "School Portal",
        "Grades, homework and messages to teachers, from the parents' portal of your child's school.", "1.0.0",
        listOf(
            tool("grades", "Grades"),
            tool("homework", "Homework"),
            tool("timetable", "Timetable"),
            tool("messages_list", "Messages from teachers"),
            tool("message_send", "Write to a teacher", "write"),
            tool("message_reply", "Reply to a teacher", "write"),
        ),
        volume = true, egress = listOf("portal.example.com"),
        setup = loginAndPassword("Portal login", "Portal password"),
        processes = mapOf("sync" to ModuleManifest.ProcessSpec(listOf("node", "sync.js"))),
    )

    private val recipes = manifest(
        "recipes", "Recipes", "Meal ideas and weekly menus from the family's favourite recipes.", "0.4.1",
        listOf(tool("recipes_search", "Search recipes"), tool("recipe_save", "Save a recipe", "write")),
        volume = true,
    )

    private val weather = manifest(
        "weather", "Weather", "The forecast for the family's city, with a short morning summary.", "1.0.3",
        listOf(tool("forecast", "Forecast for the next days"), tool("today", "Today's weather")),
        egress = listOf("api.example.com"),
    )

    private val pets = manifest(
        "pets", "Pets", "Vet visits, vaccinations and feeding times for the family's pets.", "0.2.0",
        listOf(tool("pets_list", "List pets"), tool("visit_add", "Add a vet visit", "write")),
        database = "mongo", volume = true,
    )

    private val bank = manifest(
        "bank", "Bank", "The family card's balance and the latest payments, read from the bank.", "1.2.0",
        listOf(tool("balance", "Card balance"), tool("payments", "Latest payments")),
        egress = listOf("api.bank.example.com"), setup = loginAndPassword("Bank login", "Bank password"),
    )

    private val chats = manifest(
        "chats", "Chats", "New messages from family and group chats, and replies you approve.", "0.7.0",
        listOf(tool("chats_unread", "Unread chats"), tool("messages_read", "Read a chat"), tool("message_send", "Send a message", "write")),
        volume = true, egress = listOf("chat.example.com"),
    )

    private val kindergarten = manifest(
        "kindergarten", "Kindergarten",
        "The menu, notes from the teacher, fees and absences, read from the kindergarten's portal.", "1.1.0",
        listOf(
            tool("menu", "Today's menu"),
            tool("messages", "Notes from the teacher"),
            tool("payments", "Fees"),
            tool("absence_report", "Report an absence", "write"),
        ),
        database = "mongo", egress = listOf("portal.kindergarten.example.com"),
        setup = loginAndPassword("Portal login", "Portal password"),
    )

    private val car = manifest(
        "car", "Car", "Insurance, services and parking for the family car.", "0.5.0",
        listOf(tool("car_status", "Insurance, service and parking"), tool("parking_extend", "Extend the parking", "write")),
        database = "mongo", egress = listOf("parking.example.com"),
    )

    private val shopping = manifest(
        "shopping", "Shopping list", "One shopping list for the whole family: add, tick off, done.", "1.0.0",
        listOf(
            tool("list_items", "The shopping list"),
            tool("item_add", "Add an item", "write"),
            tool("item_done", "Mark an item done", "write"),
        ),
        database = "mongo",
    )

    private val passwords = manifest(
        "passwords", "Passwords",
        "The family's logins, kept on the hub: assistants sign in to websites without ever seeing them.", "1.0.0",
        listOf(tool("logins_list", "The saved logins"), tool("login_use", "Sign in to a website", "write")),
        database = "mongo",
    )

    private val browser = manifest(
        "browser", "Browser", "A web browser for your assistants. When a site needs you, they hand it over.", "1.5.0",
        listOf(tool("browser_files", "Your downloaded files"), tool("browser_navigate", "Open an address", "write")),
        volume = true,
    )

    /** Every module of the demo; the recipes and the school portal are not deployed: "Add a module" installs them. */
    private val known: Map<String, Manifest> = mapOf(
        "reminders-module" to reminders,
        "school-diary-module" to school,
        "photo-album-module" to photos,
        "notebook-module" to notes,
        "recipes-module" to recipes,
        "school-portal-module" to schoolPortal,
        "weather-module" to weather,
        "pets-module" to pets,
        "bank-module" to bank,
        "chats-module" to chats,
        "kindergarten-module" to kindergarten,
        "car-module" to car,
        "shopping-list-module" to shopping,
        "passwords-module" to passwords,
        "browser-module" to browser,
    ).mapKeys { repo(it.key) }

    private fun repo(name: String) = "github.com/example/$name"

    private fun commit(seed: String) = FakeData.commitOf(seed)

    private fun releases(): Map<String, List<Pair<String, String>>> {
        fun tags(name: String, module: String, vararg versions: String) =
            repo(name) to versions.map { "v$it" to commit("$module-$it") }
        return mapOf(
            tags("reminders-module", "reminders", "2.2.0", "2.1.0"),
            tags("school-diary-module", "school", "1.5.0", "1.4.0", "1.3.2"),
            tags("photo-album-module", "photos", "0.9.2", "0.9.1"),
            tags("weather-module", "weather", "1.0.3", "1.0.2"),
            tags("bank-module", "bank", "1.2.0", "1.1.0"),
            tags("chats-module", "chats", "0.7.0", "0.6.0"),
            tags("kindergarten-module", "kindergarten", "1.1.0", "1.0.0"),
            tags("car-module", "car", "0.5.0", "0.4.0"),
            tags("pets-module", "pets", "0.2.0", "0.1.0"),
            tags("shopping-list-module", "shopping", "1.0.0"),
            tags("passwords-module", "passwords", "1.0.0"),
            tags("browser-module", "browser", "1.5.0"),
        )
    }

    /** What an unknown repo "contains": one read tool, one secret. */
    private fun generic(repo: String): Manifest = FakeData.genericManifest(repo).copy(
        description = "A module from $repo.",
        tools = listOf(tool("status", "Status")),
    )

    // Tabs

    private fun tab(title: String, icon: String) = ModuleTab(title = mapOf("en" to tr(title)), icon = icon)

    /** Every service with a tab; only Reminders and the diary are pinned to the bar at first. */
    private fun tabs(): Map<String, ModuleTab> = mapOf(
        "reminders" to tab("Reminders", "bell"),
        "school" to tab("Diary", "school"),
        "bank" to tab("Bank", "wallet"),
        "chats" to tab("Chats", "message"),
        "kindergarten" to tab("Kindergarten", "fork"),
        "car" to tab("Car", "car"),
        "pets" to tab("Pets", "pawprint"),
        "weather" to tab("Weather", "bolt"),
        "shopping" to tab("Shopping list", "cart"),
        "passwords" to tab("Passwords", "key"),
        "browser" to elements.tab,
    )

    /** The browser: Android's own addition, as the iPhone's demo shows none of its elements. */
    private val elements = FakeElements(::tr, clock = { now, ago -> format("HH:mm", now.minus(Duration.ofMinutes(ago)).atZone(zone)) })

    /** The family of the reminders: the people of "Our Family" in the order they joined, the viewer first. */
    private val tasks = FakeTasks(
        listOf(
            FakeTasks.Person("alice", tr("You"), initial = "A", me = true), FakeTasks.Person("sam", "Sam"),
            FakeTasks.Person("bella", "Bella"), FakeTasks.Person("riley", "Riley"), FakeTasks.Person("dana", "Dana"),
        ),
        ::tr,
        newAt = { now -> stamp(day(now, 1, 9)) },
        dayOf = { at, now ->
            FormDatetime.parse(at)?.atZone(zone)?.takeIf { it.toLocalDate() != now.atZone(zone).toLocalDate() }?.let(::dayLabel)
        },
    )

    private fun stamp(at: ZonedDateTime): String = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx", Locale.ROOT).format(at)

    private fun dayLabel(at: ZonedDateTime): String = format("EEE, d MMM", at)

    /** The family's reminders at [now]: the clock times are today's, the later ones a few days on. */
    private fun reminders(now: Instant): List<MTask> {
        fun task(
            id: String, emoji: String, title: String, text: String = "", day: Int = 0, hour: Int, minute: Int = 0,
            people: List<String> = emptyList(), alert: String = "none", repeat: String = "none", snoozed: Boolean = false,
            page: Boolean = true,
        ): MTask {
            val at = day(now, day, hour, minute)
            return MTask(
                id, emoji, tr(title), if (text.isEmpty()) "" else tr(text),
                at = stamp(at),
                day = if (day == 0) null else dayLabel(at),
                people = people, alert = alert, repeat = repeat, snoozed = snoozed, page = page,
            )
        }
        return listOf(
            task(
                "t1", "👧", "Check Bella's homework",
                "See whether Bella finished her maths homework and packed her bag for tomorrow. If not, sit down together for 20 minutes.",
                hour = 18, minute = 30, people = listOf("alice", "bella"), alert = "call",
            ),
            task("t2", "🗑️", "Take out the trash", hour = 19, people = listOf("alice"), repeat = "weekly", snoozed = true),
            task("t3", "🪴", "Water the plants", hour = 20, minute = 30, page = false),
            task(
                "t4", "🎟️", "Book the tickets for the school trip", "Two adults and one child. The sale ends on Friday.",
                day = 3, hour = 19, people = listOf("sam", "dana"), alert = "call",
            ),
            task(
                "t5", "🎂", "Order the cake for Riley's party", "Chocolate, for twelve guests.",
                day = 8, hour = 10, people = listOf("alice", "sam", "bella", "dana"),
            ),
        )
    }

    private fun sections(module: String, now: Instant): List<TabSection> {
        fun delete() = TabAction(
            id = "delete", title = tr("Delete"), style = TabActionStyle.Destructive, confirm = tr("Delete this message?"),
        )
        fun read() = TabAction(id = "read", title = tr("Mark as read"))
        fun row(
            id: String,
            title: String,
            subtitle: String? = null,
            detail: String? = null,
            emoji: String? = null,
            badge: TabBadge? = null,
            actions: List<TabAction> = emptyList(),
        ) = TabRow(id, title, subtitle = subtitle, detail = detail, emoji = emoji, badge = badge, actions = actions)
        fun badge(text: String, tone: TabTone) = TabBadge(text, tone)
        return when (module) {
            "school" -> listOf(
                TabSection(
                    id = "today", title = tr("Today"),
                    rows = listOf(
                        row("l1", tr("Maths"), tr("Room 12"), "8:00", "📐"),
                        row("l2", tr("Physics"), tr("Instead of History"), "8:55", "🔭", badge(tr("Changed"), TabTone.Warning)),
                        row("l3", tr("English"), tr("Room 4"), "9:50", "🇬🇧"),
                    ),
                ),
                TabSection(
                    id = "grades", title = tr("New grades"), footer = tr("Grades from the last week."),
                    rows = listOf(
                        row("g1", tr("Maths"), tr("Unit test"), badge = badge(tr("5"), TabTone.Success)),
                        row("g2", tr("Physics"), tr("Lab report"), badge = badge(tr("3"), TabTone.Danger)),
                        row("g3", tr("History"), tr("Oral answer"), badge = badge(tr("4"), TabTone.Accent)),
                    ),
                ),
                TabSection(
                    id = "messages", title = tr("Messages"),
                    rows = listOf(
                        row(
                            "m1", tr("Parent meeting"), tr("Class teacher"), tr("yesterday"), "✉️",
                            badge(tr("New"), TabTone.Accent), listOf(read(), delete()),
                        ),
                        row("m2", tr("Museum trip"), tr("Open in the diary"), tr("Mon"), "🏛️", actions = listOf(delete()))
                            .copy(url = "https://school.example.com/messages/42"),
                    ),
                ),
            )
            "bank" -> listOf(
                TabSection(
                    id = "balance", title = tr("Family card"),
                    rows = listOf(row("b1", tr("$1,284.50"), tr("Available balance"), emoji = "💳")),
                ),
                TabSection(
                    id = "payments", title = tr("Latest payments"),
                    rows = listOf(
                        row("p1", tr("Green Market"), tr("Groceries"), tr("-$62.18"), "🛒"),
                        row("p2", tr("Starlight Cinema"), tr("Two tickets"), tr("-$24.00"), "🎬"),
                        row("p3", tr("School lunches"), tr("December"), tr("-$48.00"), "🍎"),
                        row(
                            "p4", tr("Salary"), tr("Incoming transfer"), tr("+$3,200.00"), "💼",
                            badge(tr("Received"), TabTone.Success),
                        ),
                    ),
                ),
            )
            "chats" -> {
                fun chat(id: String, name: String, text: String, ago: String, emoji: String) =
                    row(id, name, text, ago, emoji, badge(tr("New"), TabTone.Accent), listOf(read()))
                listOf(
                    TabSection(
                        id = "new", title = tr("New messages"),
                        rows = listOf(
                            chat("c1", tr("Grandma"), tr("Cake on Saturday?"), tr("12 min"), "👵"),
                            chat("c2", tr("Class 3B parents"), tr("Sports kit Thursday"), tr("1 h"), "🎒"),
                            chat("c3", "Sam", tr("Need anything?"), tr("2 h"), "🧔"),
                            chat("c4", "Dana", tr("Trip photos!"), tr("Yesterday"), "📸"),
                        ),
                    ),
                )
            }
            "kindergarten" -> listOf(
                TabSection(
                    id = "menu", title = tr("Today's menu"),
                    rows = listOf(
                        row("k1", tr("Breakfast"), tr("Oatmeal with apple and cinnamon"), "8:30", "🥣"),
                        row("k2", tr("Lunch"), tr("Chicken soup and rice"), "11:45", "🍲"),
                        row("k3", tr("Snack"), tr("Banana and yoghurt"), "14:15", "🍌"),
                    ),
                ),
                TabSection(
                    id = "teacher", title = tr("From the teacher"),
                    rows = listOf(
                        row(
                            "n1", tr("Rain boots tomorrow"), tr("Park after lunch"), tr("Ms. Green"), "📝",
                            badge(tr("New"), TabTone.Accent), listOf(read()),
                        ),
                    ),
                ),
                TabSection(
                    id = "absences", title = tr("Absences"),
                    rows = listOf(
                        row(
                            "a1", "Riley", tr("Sick day, reported by Alice"), format("EEE", day(now, -1)), "🤒",
                            badge(tr("Reported"), TabTone.Success),
                        ),
                    ),
                ),
            )
            "car" -> {
                val until = now.plus(Duration.ofMinutes(135)).atZone(zone)
                listOf(
                    TabSection(
                        id = "soon", title = tr("Coming up"),
                        rows = listOf(
                            row(
                                "v1", tr("Insurance renews in 12 days"), tr("Policy ends %@", format("d MMM", day(now, 12))),
                                tr("12 days"), "🛡️", badge(tr("Soon"), TabTone.Warning),
                            ),
                            row("v2", tr("Next service"), tr("Oil change and inspection"), format("d MMM", day(now, 34)), "🔧"),
                        ),
                    ),
                    TabSection(
                        id = "parking", title = tr("Parking"),
                        rows = listOf(
                            row(
                                "v3", tr("Paid until %@", format("HH:mm", until)), tr("Main Street garage, level 2"),
                                tr("in 2 h"), "🅿️", badge(tr("Active"), TabTone.Success),
                            ),
                        ),
                    ),
                )
            }
            "pets" -> listOf(
                TabSection(
                    id = "max", title = tr("Max, dog"),
                    rows = listOf(
                        row(
                            "x1", tr("Vet visit"), tr("Dr. Brown's clinic"),
                            format("EEE", day(now, 3)) + " " + format("HH:mm", day(now, 3, 10, 30)), "🩺",
                        ),
                        row("x2", tr("Rabies vaccination due"), tr("Due in 9 days"), emoji = "💉", badge = badge(tr("Due soon"), TabTone.Warning)),
                        row("x3", tr("Feeding"), tr("Morning and evening"), "7:30 / 18:00", "🍖"),
                    ),
                ),
                TabSection(
                    id = "luna", title = tr("Luna, cat"),
                    rows = listOf(
                        row("x4", tr("Flea treatment"), tr("Last given 3 weeks ago"), emoji = "🐾"),
                        row("x5", tr("Feeding"), tr("Morning and evening"), "7:00 / 17:30", "🐟"),
                    ),
                ),
            )
            "weather" -> {
                fun forecast(id: String, offset: Int, emoji: String, sky: String, range: String) =
                    row(id, format("EEEE", day(now, offset)), sky, range, emoji)
                listOf(
                    TabSection(
                        id = "today", title = tr("Today"),
                        rows = listOf(row("w1", tr("Partly cloudy"), tr("Feels like 3°, light wind"), "5°", "⛅")),
                    ),
                    TabSection(
                        id = "days", title = tr("Next days"),
                        rows = listOf(
                            forecast("w2", 1, "🌧️", tr("Light rain"), "4° / 8°"),
                            forecast("w3", 2, "☁️", tr("Cloudy"), "3° / 7°"),
                            forecast("w4", 3, "☀️", tr("Sunny"), "1° / 6°"),
                            forecast("w5", 4, "🌨️", tr("Light snow"), "-1° / 3°"),
                        ),
                    ),
                )
            }
            "shopping" -> {
                fun item(id: String, name: String, detail: String, emoji: String) =
                    row(id, name, detail, emoji = emoji, actions = listOf(TabAction(id = "done", title = tr("Done"))))
                listOf(
                    TabSection(
                        id = "list", title = tr("To buy"), footer = tr("Swipe a row to mark it done."),
                        rows = listOf(
                            item("s1", tr("Milk"), tr("2 litres, added by Sam"), "🥛"),
                            item("s2", tr("Bread"), tr("Whole grain"), "🍞"),
                            item("s3", tr("Apples"), tr("1 kg"), "🍎"),
                            item("s4", tr("Dishwasher tablets"), tr("Added by Alice"), "🧼"),
                            item("s5", tr("Candles for Riley's party"), tr("Pack of 12"), "🕯️"),
                        ),
                    ),
                )
            }
            "passwords" -> passwordSections()
            else -> emptyList()
        }
    }

    /** A saved login of the demo: the site's name (an `.example` address, never translated) and its sign-in address. */
    private class Login(val id: String, val site: String, val address: String? = null)

    private val logins = listOf(
        Login("l1", "greenmarket.example", "shop.greenmarket.example"), Login("l2", "library.example"),
        Login("l3", "cinema.example", "tickets.cinema.example"), Login("l4", "schoolportal.example"),
        Login("l5", "bank.example", "online.bank.example"), Login("l6", "power.example", "account.power.example"),
        Login("l7", "kidsclub.example"), Login("l8", "travel.example", "my.travel.example"),
    )

    private val Login.lead get() = TabLead.monogram(site.take(1), key = site)

    private val loginActions = listOf(
        TabAction(
            id = "delete", title = tr("Delete login"), style = TabActionStyle.Destructive, confirm = tr("Delete this login?"),
            icon = "trash",
        ),
    )

    private val computerActions = listOf(
        TabAction(
            id = "reset", title = tr("Forget login choices"),
            confirm = tr("Forget the login choices of %@? It asks you to pick each login again.", COMPUTER), icon = "reset",
        ),
        TabAction(
            id = "delete", title = tr("Disconnect"), style = TabActionStyle.Destructive,
            confirm = tr("Disconnect this computer?"), icon = "disconnect",
        ),
    )

    /**
     * The vault's tab: the paired computer and the row that pairs another, the saved logins (monograms, folded by a
     * preview) and what assistants did (status symbols). «Connect a computer» is refused in words: on the iPhone it opens
     * a form for a device's keys, which the demo has none of.
     */
    private fun passwordSections(): List<TabSection> {
        fun activity(id: String, status: String, tone: TabTone, site: String, ago: String, what: String) =
            TabRow(id = id, title = site, subtitle = tr(what), detail = tr(ago), lead = TabLead.symbol(status, tone))
        val connect = TabAction(id = "pair", title = tr("Connect a computer"), icon = "link")
        return listOf(
            TabSection(
                id = "connections", title = tr("Connections"),
                rows = listOf(
                    TabRow(
                        id = "c1", title = COMPUTER, badge = TabBadge(tr("online"), TabTone.Success), actions = computerActions,
                        page = true, lead = TabLead.symbol("laptop"),
                    ),
                    TabRow(
                        id = "pair", title = connect.title, actions = listOf(connect),
                        lead = TabLead.symbol("link", TabTone.Accent), tap = connect.id,
                    ),
                ),
            ),
            TabSection(
                id = "logins", title = tr("Logins"), preview = 4,
                rows = logins.map {
                    TabRow(id = it.id, title = it.site, subtitle = it.address, actions = loginActions, page = true, lead = it.lead)
                },
            ),
            TabSection(
                id = "activity", title = tr("Activity"), footer = tr("In the last 24 hours."), preview = 3,
                rows = listOf(
                    activity("a1", "done", TabTone.Success, "greenmarket.example", "16 min ago", "signed in · Claude"),
                    activity("a2", "skipped", TabTone.Neutral, "greenmarket.example", "20 min ago", "timed out · Claude"),
                    activity("a3", "done", TabTone.Success, "library.example", "33 min ago", "signed in · ChatGPT"),
                    activity("a4", "failed", TabTone.Danger, "bank.example", "2 h ago", "refused · Claude"),
                    activity("a5", "done", TabTone.Success, "cinema.example", "5 h ago", "signed in · Claude"),
                ),
            ),
        )
    }

    /** The page of the vault's computer or of a login; null for any other row. */
    private fun passwordPage(section: String, row: String, now: Instant): TabPage? {
        if (section == "connections" && row == "c1") {
            return TabPage(
                title = COMPUTER, badge = TabBadge(tr("online"), TabTone.Success), actions = computerActions,
                lead = TabLead.symbol("laptop"),
                blocks = listOf(
                    TabBlock(
                        "facts",
                        facts = listOf(
                            TabFact(tr("Connected"), format("d MMM", day(now, -4))),
                            TabFact(tr("Works through"), tr("Browser extension")),
                            TabFact(tr("Last sign-in"), "${tr("16 min ago")} · greenmarket.example"),
                        ),
                    ),
                ),
            )
        }
        val login = logins.firstOrNull { it.id == row && section == "logins" } ?: return null
        val used = login.id == "l1"
        return TabPage(
            title = login.site, subtitle = login.address, actions = loginActions, lead = login.lead,
            blocks = listOf(
                TabBlock(
                    "facts",
                    facts = listOf(
                        TabFact(tr("Last sign-in"), if (used) "${tr("16 min ago")} · Claude" else tr("Not used yet")),
                        TabFact(tr("Assistants use it next"), tr(if (used) "Yes" else "No")),
                    ),
                ),
            ),
        )
    }

    fun catalog(): FakeCatalog {
        val gone = tr("This is gone: reload the tab.")
        return FakeCatalog(
            known = known,
            releases = releases(),
            tabs = tabs(),
            notify = listOf("reminders", "car").associateWith { listOf(NotifyKind.ALERT, NotifyKind.CALL) } +
                listOf("school", "photos", "notes", "bank", "chats", "kindergarten", "pets", "weather", "shopping", "passwords", "browser")
                    .associateWith { listOf(NotifyKind.ALERT) },
            // The other document actions of the iOS demo open forms this one does not have; the reminders' «+» is [FakeTasks]'s.
            docActions = emptyMap(),
            tabEmpty = TabEmpty(title = tr("All caught up"), text = tr("Nothing new right now.")),
            words = FakeCatalog.Words(
                gone = gone,
                documentGone = gone,
                marked = tr("Marked as read"),
                deleted = tr("Deleted"),
                unavailable = tr("This action is not in the demo."),
                done = tr("Done"),
            ),
            icons = DEMO_ICONS,
            pinnedByDefault = setOf("reminders", "school"),
            generic = ::generic,
            tabSections = ::sections,
            tabPage = { module, section, row, now -> if (module == "passwords") passwordPage(section, row, now) else null },
            tasks = tasks,
            elements = elements,
        )
    }

    // The seed

    /** The demo hub's state seen by the viewer of a «delete my account» scenario, who takes over the app's session. */
    fun seed(scenario: Scenario, now: Instant): State {
        val state = seed(now)
        val viewer = scenario.leaveViewer ?: return state
        return state.copy(
            scenario = scenario,
            viewer = viewer,
            sessions = state.sessions.map { if (it.id == state.sessionId) it.copy(person = viewer) else it },
        )
    }

    /** The demo hub's state: Alice, the owner of "Our Family" and the superadmin, at [now]. */
    fun seed(now: Instant): State {
        fun ago(d: Duration): Instant = now.minus(d)
        fun ahead(d: Duration): Instant = now.plus(d)
        val h = { n: Long -> Duration.ofHours(n) }
        val d = { n: Long -> Duration.ofDays(n) }
        val m = { n: Long -> Duration.ofMinutes(n) }

        fun module(
            manifest: Manifest,
            repo: String,
            version: String,
            previous: String?,
            deployed: Long,
            all: Boolean = false,
            tagged: Boolean = true,
        ) = MModule(
            manifest.id, ModuleState.Running, visibleToAll = all, visibleTo = if (all) emptyList() else listOf(FAM),
            manifest = manifest, repo = repo(repo), commit = commit("${manifest.id}-$version"),
            prevCommit = previous?.let { commit("${manifest.id}-$it") },
            tag = "v$version".takeIf { tagged }, prevTag = previous?.let { "v$it" }, deployedAt = ago(d(deployed)),
        )

        fun on(module: String, account: String = FAM, set: Boolean = false, access: ModuleAccess = ModuleAccess.All) = MSwitch(
            account, module, enabled = true, healthy = true, access = access,
            set = if (set) mapOf("login" to true, "password" to true) else emptyMap(),
        )

        return State(
            scenario = Scenario.Demo,
            viewer = "per_alice",
            sessionId = "ses_phone22222222222",
            stepUpUntil = Instant.MIN,
            accounts = listOf(
                MAccount(FAM, tr("Our Family"), ago(d(40))),
                MAccount(HILL, tr("Hilltop Family"), ago(d(12))),
                MAccount(RIVER, tr("Riverside Family"), ago(h(2))),
            ),
            people = listOf(
                MPerson("per_alice", FAM, "Alice", Role.Owner, superadmin = true, joinedAt = ago(d(40))),
                MPerson("per_sam", FAM, "Sam", Role.Owner, superadmin = false, joinedAt = ago(d(39))),
                MPerson("per_bella", FAM, "Bella", Role.Member, superadmin = false, joinedAt = ago(d(38))),
                MPerson("per_riley", FAM, "Riley", Role.Member, superadmin = false, joinedAt = ago(d(30))),
                MPerson("per_dana", FAM, "Dana", Role.Member, superadmin = false, joinedAt = ago(d(21))),
                MPerson("per_morgan", HILL, "Morgan", Role.Owner, superadmin = false, joinedAt = ago(d(12))),
                MPerson("per_jules", HILL, "Jules", Role.Member, superadmin = false, joinedAt = ago(d(11))),
            ),
            invites = listOf(
                MInvite("inv_jordan", "member-ok", InviteKind.Member, FAM, "Jordan", ago(h(4)), ahead(h(20))),
                MInvite("inv_taylor", "owner-ok", InviteKind.Owner, RIVER, "Taylor", ago(h(2)), ahead(h(22))),
            ),
            modules = listOf(
                module(reminders, "reminders-module", "2.2.0", "2.1.0", 2, all = true),
                module(school, "school-diary-module", "1.4.0", "1.3.2", 5, all = true),
                module(photos, "photo-album-module", "0.9.2", null, 8),
                module(notes, "notebook-module", "0.3.0", null, 10, tagged = false),
                module(bank, "bank-module", "1.2.0", "1.1.0", 6),
                module(chats, "chats-module", "0.7.0", "0.6.0", 4),
                module(kindergarten, "kindergarten-module", "1.1.0", "1.0.0", 9),
                module(car, "car-module", "0.5.0", "0.4.0", 7),
                module(pets, "pets-module", "0.2.0", "0.1.0", 11),
                module(weather, "weather-module", "1.0.3", "1.0.2", 13),
                module(shopping, "shopping-list-module", "1.0.0", null, 3),
                module(passwords, "passwords-module", "1.0.0", null, 1),
                module(browser, "browser-module", "1.5.0", null, 1),
            ),
            switches = listOf(
                on("reminders"), on("school", set = true),
                on("photos", set = true, access = ModuleAccess.selected(listOf("per_sam"))),
                on("notes"), on("bank", set = true), on("chats"), on("kindergarten", set = true), on("car"), on("pets"),
                on("weather"), on("shopping"), on("passwords"), on("browser"),
                on("reminders", account = HILL), on("school", account = HILL, set = true),
            ),
            personal = listOf(MPersonal(FAM, "per_sam", "notes", set = mapOf("login" to true), configured = true)),
            grants = listOf(
                MGrant("grt_alice_reminders", FAM, "per_alice", "reminders", "claude", "Claude", ago(d(3)), ago(m(25))),
                MGrant("grt_alice_school", FAM, "per_alice", "school", "chatgpt", "ChatGPT", ago(d(6)), ago(h(26))),
                MGrant("grt_sam_reminders", FAM, "per_sam", "reminders", "chatgpt", "ChatGPT", ago(d(2)), ago(h(5))),
            ),
            // Alice saved her "all in one" card before the weather module came: it is on the card, new and unticked.
            bundleChoices = mapOf("per_alice" to MBundleChoice(ticked = ON_CARD, seen = ON_CARD)),
            passkeys = listOf(
                MPasskey("pk_phone", "per_alice", "Pixel", ago(d(40)), ago(m(20))),
                MPasskey("pk_mac", "per_alice", "MacBook", ago(d(38)), ago(d(2))),
                MPasskey("pk_app", "per_alice", APP, ago(d(1)), ago(m(10)), app = APP),
                MPasskey("pk_sam", "per_sam", "Pixel", ago(d(39)), ago(h(5))),
            ),
            sessions = listOf(
                MSession("ses_phone22222222222", "per_alice", SessionKind.App, APP, "Android", ago(d(1)), ago(m(1)), ahead(d(6))),
                MSession("ses_laptop2222222222", "per_alice", SessionKind.Browser, "Chrome", "Mac", ago(d(2)), ago(h(8)), ahead(d(5))),
                MSession("ses_samphone22222222", "per_sam", SessionKind.Browser, "Chrome", "Android", ago(d(3)), ago(h(5)), ahead(d(4))),
            ),
            audit = listOf(
                MAudit("a0000000000000000000000a", ago(m(25)), FAM, "per_alice", "auth.login", ip = "203.0.113.7"),
                MAudit(
                    "a00000000000000000000009", ago(h(5)), FAM, "per_sam", "oauth.grant.create", "reminders",
                    mapOf("assistant" to "chatgpt"), "203.0.113.9",
                ),
                MAudit("a00000000000000000000008", ago(h(26)), FAM, "per_alice", "module.setup", "school"),
                MAudit(
                    "a00000000000000000000007", ago(d(2)), null, "per_alice", "module.deploy", "reminders",
                    mapOf("commit" to commit("reminders-2.2.0").take(12)),
                ),
                MAudit("a00000000000000000000006", ago(d(5)), null, "per_alice", "module.deploy", "school"),
                MAudit("a00000000000000000000005", ago(d(12)), null, "per_alice", "account.create", HILL),
                MAudit("a00000000000000000000004", ago(d(39)), FAM, "per_sam", "auth.join"),
                MAudit("a00000000000000000000003", ago(d(40)), FAM, "per_alice", "auth.register"),
                MAudit("a00000000000000000000002", ago(d(40)), null, null, "admin.setup-link"),
            ),
            allowlist = known.keys.map { "$it@main,stable" },
            push = PushState.seed(now).copy(
                tasks = reminders(now), tasksModule = "reminders", elements = elements.start("browser", FakeHub.ElementsSample.Handoff),
                workers = MWorkers.demo("browser", tr("Our Family"), tr("Hilltop Family"), now),
            ),
            // Not in the iOS demo, which has no tunnels: both are up here, so that the demo shows these screens too.
            tunnels = FakeTunnels.demo(
                now, browser.id to browser.name,
                hub = listOf(school to true, photos to true, browser to false, bank to false, weather to true)
                    .map { (module, on) -> Triple(module.id, module.name, on) },
                people = listOf("per_alice" to "Alice", "per_sam" to "Sam"),
            ),
        )
    }

    private companion object {
        const val FAM = "acc_family"
        const val HILL = "acc_hilltop"
        const val RIVER = "acc_riverside"
        const val APP = "Family Hub AI"

        /** What Alice ticked on her "all in one" card. */
        val ON_CARD = listOf(
            "bank", "browser", "car", "chats", "kindergarten", "notes", "passwords", "pets", "photos", "reminders", "school",
            "shopping",
        )

        /** The computer the demo family's assistants sign in through. */
        const val COMPUTER = "alice-macbook"
    }
}

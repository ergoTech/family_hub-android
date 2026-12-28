package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveEvent
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveMeta
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveNotice
import familyhub.hubkit.live.LiveRect
import familyhub.hubkit.live.LiveText
import familyhub.hubkit.live.LiveWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Base64

// The fake hub's live sessions (`fh:docs/CONTRACT.md`, "Live sessions", family-hub v1.22.0): a viewer gets the hub's
// `session` first, then the fake browser module behind it follows a script: `meta`, `state` and frames, and the end the
// script names. After `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubLive.swift`; unlike the iPhone's, its page answers what
// the person does (it is a made-up shop on example.net that scrolls, takes text and marks its captcha), a second viewer
// closes the first, and the messages of v1.22.0 work: `paste`, `navigate`, `reload`, `tap`, `notice`.

/** How the fake module behaves when a viewer opens a live session. */
sealed interface FakeLiveScript {
    /**
     * The person's control: `meta`, `state` live and frames until the viewer leaves; `done` is answered with `state`
     * done and a close with 4000, as the browser module does.
     */
    data object Control : FakeLiveScript

    /**
     * A screen to watch: `state` watching, and the assistant clicks about. `take` is answered with `live`, `done` with
     * `watching` again on the same line. With [handoffAfterMs] the assistant asks for the person that long after the
     * first frame: `live` with the reason `handoff`.
     */
    data class Watch(val handoffAfterMs: Long? = null) : FakeLiveScript

    /** The upgrade happens, then nothing: no `meta`, no frame. */
    data object Silent : FakeLiveScript

    /** As [Control]; after [afterMs] the `state` when given, and the close with [code] and [reason]. */
    data class Ends(val code: Int, val reason: String = "", val state: LiveModuleState? = null, val afterMs: Long = 0) : FakeLiveScript

    /** As [Control], then the line drops after [afterMs], and later upgrades fail with `offline` until the script changes. */
    data class Drops(val afterMs: Long = 0) : FakeLiveScript

    /** Every upgrade is refused with [error]. */
    data class Refuses(val error: HubError) : FakeLiveScript
}

/**
 * The fake module's page, for the one who draws it ([FakeLivePainter]). Its places are fixed on a [WIDTH] × [HEIGHT]
 * window, [scroll] pixels from its top.
 *
 * @param fields what is typed in the shop's fields, as [FIELDS] orders them; empty off the shop.
 * @param marked the captcha's pictures the person marked, 0…8.
 */
data class FakePage(
    val url: String = SHOP,
    val title: String = SHOP_TITLE,
    val fields: List<String> = List(FIELDS.size) { "" },
    val focused: Int? = null,
    val marked: Set<Int> = emptySet(),
    val scroll: Int = 0,
) {
    /** The shop's own page; any other address is a plain page. */
    val isShop: Boolean get() = url == SHOP

    /** The focused field as the module reports it, where the picture shows it now. */
    val focus: LiveFocus get() = focused?.let { FIELDS[it].copy(rect = field(it, scroll)) } ?: LiveFocus.BLUR

    companion object {
        const val WIDTH = 1280
        const val HEIGHT = 800

        /** How far the page scrolls. */
        const val SCROLLS = 600

        const val SHOP = "https://shop.example.net/login?next=/cart"
        const val SHOP_TITLE = "Sklep Przykład — logowanie"

        /** The code field takes no more: a longer paste goes in only in part. */
        const val CODE_LENGTH = 6
        const val CODE = 2

        /** The shop's fields, top to bottom, as the module's `focus` names them: an e-mail, a password, a one-time code. */
        val FIELDS = listOf(
            LiveFocus(true, LiveFieldKind.Email, mode = "email", enter = "next", rect = field(0)),
            LiveFocus(true, LiveFieldKind.Password, enter = "go", rect = field(1)),
            LiveFocus(true, LiveFieldKind.Text, mode = "numeric", otp = true, rect = field(CODE)),
        )

        /** The place of a field, 0…1 over the frame, with the page [scroll] pixels down. */
        fun field(row: Int, scroll: Int = 0) = place(240, 200 + row * 80 - scroll, 310, 40)

        /** The place of a picture of the captcha, 0…8. */
        fun picture(i: Int, scroll: Int = 0) = place(628 + i % 3 * 116, 210 + i / 3 * 104 - scroll, 110, 98)

        private fun place(x: Int, y: Int, w: Int, h: Int) =
            LiveRect(x.toDouble() / WIDTH, y.toDouble() / HEIGHT, w.toDouble() / WIDTH, h.toDouble() / HEIGHT)
    }
}

/** Draws the fake module's page as a JPEG: this module has no graphics of its own, the app draws with Android's. */
fun interface FakeLivePainter {
    fun paint(page: FakePage): ByteArray

    companion object {
        /** A plain grey picture, 16 × 10 pixels: for tests that look at no picture. */
        val Blank = FakeLivePainter { BLANK }

        private val BLANK: ByteArray = Base64.getDecoder().decode(BLANK_JPEG)
    }
}

/** One live session of the fake module: its page outlives its viewers, of whom it has one at a time. */
internal class FakeLiveSession(
    private val title: String,
    @Volatile var script: FakeLiveScript,
    private val painter: FakeLivePainter,
    /** The person's «Done» ended the session. */
    private val ended: () -> Unit,
) {
    private val lock = Any()
    private var viewer: FakeLiveConnection? = null
    private var _page = FakePage()
    private val _inputs = mutableListOf<LiveInput>()

    val page: FakePage get() = synchronized(lock) { _page }
    val inputs: List<LiveInput> get() = synchronized(lock) { _inputs.toList() }

    /** The upgrades that happened. */
    @Volatile
    var opens = 0
        private set

    /** The session ended: a viewer that comes later is closed with 4000 at once. */
    @Volatile
    private var over = false

    fun open(): LiveConnection {
        val script = script
        if (script is FakeLiveScript.Refuses) throw script.error
        if (script is FakeLiveScript.Drops && opens > 0) throw HubError.offline()
        opens++
        if (over) return closedConnection(LiveClose(LiveClose.ENDED))
        val connection = FakeLiveConnection(this, script)
        // One viewer per session: a new one closes the old one.
        val former = synchronized(lock) { viewer.also { viewer = connection } }
        former?.end(LiveClose(LiveClose.REPLACED))
        connection.start(title)
        return connection
    }

    /** Ends what the viewer sees now, as the hub or the module would: its last [state], then the close. */
    fun end(close: LiveClose, state: LiveModuleState? = null) {
        val viewer = synchronized(lock) { viewer } ?: return
        state?.let { viewer.say(LiveMessage.State(it)) }
        viewer.end(close)
    }

    /** The module says [message] to the viewer now. */
    fun say(message: LiveMessage) {
        synchronized(lock) { viewer }?.say(message)
    }

    fun frame() = LiveMessage.Frame(painter.paint(page))

    fun record(input: LiveInput) {
        synchronized(lock) { _inputs += input }
    }

    fun change(by: (FakePage) -> FakePage): FakePage = synchronized(lock) { by(_page).also { _page = it } }

    fun finish() {
        over = true
        ended()
    }

    companion object {
        /** A connection the hub closed with [close] right after the upgrade. */
        fun closedConnection(close: LiveClose): LiveConnection = object : LiveConnection {
            override val events: Flow<LiveEvent> = flow { emit(LiveEvent.Closed(close)) }

            override fun send(input: LiveInput) = false

            override fun close() = Unit
        }
    }
}

/** One viewer of the fake hub: plays its session's script into [events] and answers what the person does. */
internal class FakeLiveConnection(private val session: FakeLiveSession, private val script: FakeLiveScript) : LiveConnection {
    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = flow {
        while (true) emit(channel.receiveCatching().getOrNull() ?: break)
    }

    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val lock = Any()
    private var finished = false

    /** The person controls the page; off while the screen is one to watch. */
    @Volatile
    private var control = script !is FakeLiveScript.Watch

    /** The characters of the paste under way: those that went in, and all of them. */
    private var pasted = 0
    private var pastedOf = 0

    fun start(title: String) {
        say(LiveMessage.Session(title))
        if (script == FakeLiveScript.Silent) return
        val page = session.page
        meta(page)
        say(LiveMessage.State(LiveModuleState(if (control) "live" else "watching")))
        say(session.frame())
        if (page.focused != null && control) say(LiveMessage.Focus(page.focus))
        scope.launch { play() }
    }

    private suspend fun play() {
        when (script) {
            is FakeLiveScript.Ends -> {
                delay(script.afterMs)
                script.state?.let { say(LiveMessage.State(it)) }
                end(LiveClose(script.code, script.reason))
            }
            is FakeLiveScript.Drops -> {
                delay(script.afterMs)
                end(LiveClose(LiveClose.ABNORMAL))
            }
            is FakeLiveScript.Watch -> script.handoffAfterMs?.let { after ->
                scope.launch {
                    delay(after)
                    control = true
                    say(LiveMessage.State(LiveModuleState("live", "handoff")))
                }
            }
            else -> Unit
        }
        var step = 0
        while (scope.isActive) {
            delay(FRAME_EVERY_MS)
            if (!control && step % AGENT_EVERY == 0) assistant(step / AGENT_EVERY)
            say(session.frame())
            step++
        }
    }

    /** The assistant works while the person watches: it marks one picture after another. */
    private fun assistant(step: Int) {
        val i = step % 9
        val place = FakePage.picture(i, session.page.scroll)
        session.change { it.copy(marked = if (i == 0) setOf(0) else it.marked + i) }
        say(LiveMessage.Tap(place.midX, place.midY))
    }

    override fun send(input: LiveInput): Boolean {
        if (input.json == null || synchronized(lock) { finished }) return false
        session.record(input)
        when (input) {
            LiveInput.Take -> if (script is FakeLiveScript.Watch) {
                control = true
                say(LiveMessage.State(LiveModuleState("live")))
            }
            LiveInput.Done -> done()
            is LiveInput.Hello -> Unit
            // The module ignores the person's input while they only watch.
            else -> if (control) act(input)
        }
        return true
    }

    private fun done() {
        if (script is FakeLiveScript.Watch) {
            control = false
            session.change { it.copy(focused = null) }
            say(LiveMessage.State(LiveModuleState("watching")))
            return
        }
        session.finish()
        say(LiveMessage.State(LiveModuleState("done")))
        end(LiveClose(LiveClose.ENDED, "over"))
    }

    private fun act(input: LiveInput) {
        val before = session.page
        val after = session.change { page ->
            when (input) {
                is LiveInput.Pointer -> if (input.phase == LiveInput.Phase.Up) page.clicked(input.x, input.y) else page
                is LiveInput.Wheel -> page.copy(scroll = (page.scroll + input.dy.toInt()).coerceIn(0, FakePage.SCROLLS))
                is LiveInput.Text -> page.typed(input.text)
                is LiveInput.Paste -> page.typed(input.text)
                is LiveInput.Key -> if (input.phase == LiveInput.KeyPhase.Down) page.pressed(input.key) else page
                LiveInput.Reload -> if (page.isShop) FakePage() else page.copy(scroll = 0)
                else -> page
            }
        }
        if (after.focused != before.focused) say(LiveMessage.Focus(after.focus))
        when (input) {
            is LiveInput.Paste -> paste(input, before, after)
            is LiveInput.Navigate -> navigate(input.url)
            else -> Unit
        }
        if (session.page != before) say(session.frame())
    }

    private fun FakePage.clicked(x: Double, y: Double): FakePage {
        if (!isShop) return this
        val field = FakePage.FIELDS.indices.firstOrNull { FakePage.field(it, scroll).contains(x, y) }
        val picture = (0..8).firstOrNull { FakePage.picture(it, scroll).contains(x, y) }
        return copy(focused = field, marked = if (picture == null) marked else if (picture in marked) marked - picture else marked + picture)
    }

    private fun FakePage.typed(text: String): FakePage {
        val i = focused ?: return this
        val whole = fields[i] + text
        return copy(fields = fields.toMutableList().also { it[i] = if (i == FakePage.CODE) whole.take(FakePage.CODE_LENGTH) else whole })
    }

    private fun FakePage.pressed(key: LiveKey): FakePage {
        val i = focused ?: return this
        return when (key) {
            LiveKey.Backspace -> {
                val text = fields[i]
                val end = if (text.isEmpty()) 0 else text.offsetByCodePoints(text.length, -1)
                copy(fields = fields.toMutableList().also { it[i] = text.substring(0, end) })
            }
            LiveKey.Tab -> copy(focused = (i + 1) % fields.size)
            LiveKey.Enter -> copy(focused = (i + 1).takeIf { it < fields.size })
        }
    }

    /** The answer to a paste's last part: how much of it went into the focused field. */
    private fun paste(part: LiveInput.Paste, before: FakePage, after: FakePage) {
        fun length(page: FakePage) = page.focused?.let { page.fields[it].codePoints().count().toInt() } ?: 0
        if (part.part == 1) {
            pasted = 0
            pastedOf = 0
        }
        pasted += length(after) - length(before)
        pastedOf += part.text.codePoints().count().toInt()
        if (part.part < part.parts) return
        val notice = when {
            after.focused == null -> LiveNotice.NothingFocused
            pasted < pastedOf -> LiveNotice.PastePartial(pasted, pastedOf)
            else -> LiveNotice.PasteDone
        }
        say(LiveMessage.Notice(notice))
    }

    /** The module's rules for an address, in small: `https` or `http`, a bare host gets `https://`, and a host with a dot exists. */
    private fun navigate(raw: String) {
        val url = if ("://" in raw) raw else "https://$raw"
        val address = LiveText.address(url)
        when {
            ' ' in raw || address.scheme !in listOf("https", "http") || address.domain.startsWith("localhost") ->
                say(LiveMessage.Notice(LiveNotice.AddressRefused))
            '.' !in address.domain || address.domain.endsWith(".invalid") -> say(LiveMessage.Notice(LiveNotice.NavigateFailed))
            else -> {
                val home = address.domain == LiveText.address(FakePage.SHOP).domain
                val focused = session.page.focused
                val page = session.change { if (home) FakePage() else FakePage(url = url, title = address.domain, fields = emptyList()) }
                if (focused != null) say(LiveMessage.Focus(LiveFocus.BLUR))
                meta(page)
            }
        }
    }

    private fun meta(page: FakePage) =
        say(LiveMessage.Meta(LiveMeta(LiveWire.DEFAULT_SIZE, page.title, page.url)))

    override fun close() {
        synchronized(lock) { finished = true }
        scope.coroutineContext[Job]?.cancel()
        channel.cancel()
    }

    fun say(message: LiveMessage) {
        synchronized(lock) { if (!finished) channel.trySend(LiveEvent.Message(message)) }
    }

    fun end(close: LiveClose) {
        synchronized(lock) {
            if (finished) return
            finished = true
            channel.trySend(LiveEvent.Closed(close))
        }
        channel.close()
        scope.coroutineContext[Job]?.cancel()
    }

    private companion object {
        /** How often the module sends its frame when nothing changes. */
        const val FRAME_EVERY_MS = 700L

        /** The assistant clicks once in so many frames. */
        const val AGENT_EVERY = 3
    }
}

/** [FakeLivePainter.Blank], made with the JDK's encoder. */
private const val BLANK_JPEG =
    "/9j/4AAQSkZJRgABAgAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PT" +
        "gyPC4zNDL/wAALCAAKABABAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIh" +
        "MUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhI" +
        "WGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/APSK" +
        "KKK//9k="

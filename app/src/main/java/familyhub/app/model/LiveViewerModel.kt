package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveControlReason
import familyhub.hubkit.live.LiveEvent
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveFrameQueue
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveMeta
import familyhub.hubkit.live.LiveNotice
import familyhub.hubkit.live.LiveRestartReason
import familyhub.hubkit.live.LiveSize
import familyhub.hubkit.live.LiveWire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * The state of a live screen's viewer (`LiveViewerModel` of `fh:ios/FamilyHub/UI/Live/LiveModel.swift`, family-hub
 * v1.22.0; `fh:docs/CONTRACT.md`, "Live sessions"): one WebSocket of a module's session at a time, its frames decoded off
 * the main thread (the newest wins), the person's input sent in order, and the end states by the hub's close codes. A lost
 * line, the hub stopping or the app in the background is a calm reconnect that keeps the last picture; an end never
 * reconnects on its own, so two devices do not take the screen from each other in turns.
 *
 * A screen the module sends as `watching` is view-only until the person takes control; on a screen that was in watch,
 * «Done» hands the page back and the viewer stays. In control the module's `focus` raises the phone's keyboard. The address
 * bar, the paste, the result lines and the assistant's clicks are the web viewer's of the same tag, checked against the
 * iPhone app's of v1.23.0.
 *
 * Nothing of the frames or of what the person types is kept: they are in this object's memory while the screen is open, and
 * in no log, file or snapshot.
 *
 * Used on the main thread ([scope]'s); Compose observes its fields.
 *
 * @param opener opens the connection; a [CancellationException] says that signing in again did not happen.
 * @param decode the platform's decoder of a JPEG whose size was checked.
 */
@Stable
class LiveViewerModel(
    val target: LiveTarget,
    private val scope: CoroutineScope,
    private val opener: suspend () -> LiveConnection,
    decode: (ByteArray) -> ImageBitmap?,
    private val timing: Timing = Timing(),
) {
    /** The viewer's waits; tests make them short. */
    class Timing(
        /** Scales every wait before trying again. */
        val retryScale: Double = 1.0,
        /** How long the viewer keeps the line after «Done» for the module's own close. */
        val doneGraceMs: Long = 3_000,
        /** How long the keyboard stays after a tap outside the field, for the module's next `focus`: a tap into another
         *  field must not make it flicker. */
        val keyboardGraceMs: Long = 400,
        /** How long a result line stays. */
        val noticeMs: Long = 4_000,
    )

    var phase: LivePhase by mutableStateOf(LivePhase.Connecting)
        private set

    /** The module's last `meta`. */
    var meta: LiveMeta? by mutableStateOf(null)
        private set

    /**
     * The words the module wrote for the person, with their own attribution: the title of the hub's first `session`
     * message. Null until it came, or when it was empty.
     */
    var words: String? by mutableStateOf(null)
        private set

    /** The newest decoded frame. */
    var frame: ImageBitmap? by mutableStateOf(null)
        private set

    /** The page's focused field as the module last reported it, while it takes typing. */
    var focus: LiveFocus? by mutableStateOf(null)
        private set

    /** The last of the assistant's clicks that has its ring: a screen made again after a rotation draws it no second time. */
    var agentTapSeen = 0

    /** Counts the module's reports of a field: each one brings it into view again. */
    var focusCount: Int by mutableIntStateOf(0)
        private set

    /** The phone's keyboard is up for the page. */
    var keyboard: Boolean by mutableStateOf(false)
        private set

    /** The viewer should close: signing in again did not happen. */
    var closes: Boolean by mutableStateOf(false)
        private set

    /** Who drives the page: the module's last `live` or `watching`; control until one says otherwise. */
    var mode: LiveMode by mutableStateOf(LiveMode.Control)
        private set

    /** The assistant asked the person to step in while they watched; until the screen is back in watch. */
    private var handoff: Boolean by mutableStateOf(false)

    /** «Take control» went: the button waits for the module's `live`. */
    var taking: Boolean by mutableStateOf(false)
        private set

    /** «Done» went on a screen that was in watch: input stops until the module's `watching`. */
    var handingBack: Boolean by mutableStateOf(false)
        private set

    /**
     * The program behind the screen restarted and the screen goes on: until the module's next `state` without a reason
     * for it, the person's «Take control» or «Done», or the end. A reconnect keeps it, as the module says it once.
     */
    var restart: LiveRestartReason? by mutableStateOf(null)
        private set

    /** The assistant's last click. */
    var agentTap: LiveAgentTap? by mutableStateOf(null)
        private set

    /** The result line showing now. */
    var notice: LiveNoticeLine? by mutableStateOf(null)
        private set

    /** The person edits the address. */
    var editingAddress: Boolean by mutableStateOf(false)
        private set

    /** What they typed so far, over a rotation; null until they change it. In memory only: it may hold a one-time link. */
    var addressDraft: String? = null

    /** The module has sent `watching` on this screen: «Done» returns it to watch instead of ending it. */
    private var watchScreen: Boolean by mutableStateOf(false)

    /** What the viewer tells the module about its size, on every connect. */
    var hello: LiveInput.Hello? = null

    private var run: Job? = null
    private var connection: LiveConnection? = null
    private var doneSent = false
    private var wasLive = false
    private var sawSession = false
    private var attempts = 0
    private var background = false
    private var keyboardDrop: Job? = null
    private var noticeDrop: Job? = null
    private var notices = 0

    /** The clipboard's length when the last paste went cut: the module counts only what it got. */
    private var pasteTotal: Int? = null

    private val frames = LiveFrameQueue(scope, decode = decode, deliver = ::show)

    /** The frame's size: `meta`'s, else the contract's default. */
    val size: LiveSize get() = meta?.size ?: LiveWire.DEFAULT_SIZE

    val end: LiveEnd? get() = (phase as? LivePhase.Over)?.end
    val isOver: Boolean get() = phase is LivePhase.Over

    /** Input goes to the page now: the screen is live, in control, and not being handed back. */
    val acceptsInput: Boolean get() = phase == LivePhase.Live && mode == LiveMode.Control && !handingBack

    /** The picture's zoom and pan work: in watch and in control alike. */
    val zoomable: Boolean get() = phase == LivePhase.Live

    /** The screen is view-only, and not over. */
    val watching: Boolean get() = mode == LiveMode.Watching && !isOver

    /** The app's line in control; null on a screen that was never in watch and had no hand-off. */
    val controlLine: LiveControlLine?
        get() = when {
            mode != LiveMode.Control || isOver -> null
            handoff -> LiveControlLine.Handoff
            watchScreen -> LiveControlLine.YouControl
            else -> null
        }

    val canTake: Boolean get() = phase == LivePhase.Live && mode == LiveMode.Watching && !taking

    /** The scroll stick and the buttons over it show: the person drives a picture, and nothing else needs the space. */
    val showsStick: Boolean get() = acceptsInput && frame != null && !keyboard && !editingAddress

    val dot: LiveDot
        get() = when {
            phase != LivePhase.Live || taking || handingBack -> LiveDot.Waiting
            controlLine == LiveControlLine.Handoff -> LiveDot.Handoff
            else -> LiveDot.Live
        }

    // The line

    /** The viewer shows: it connects. */
    fun start() {
        if (run != null || isOver || background) return
        run = scope.launch { loop() }
    }

    /** The viewer goes away: the line closes normally, and the session lives on. */
    fun stop() {
        run?.cancel()
        run = null
        dropLine()
        dropNotice()
    }

    /** The app went to the background: the line closes, and opens again on return. */
    fun enterBackground() {
        background = true
        stop()
        if (!isOver) phase = if (wasLive) LivePhase.Reconnecting else LivePhase.Connecting
    }

    /** The app is back. */
    fun enterForeground() {
        if (!background) return
        background = false
        attempts = 0
        start()
    }

    /** «Open here», «Open again», «Try again»: the card goes, and the viewer connects again. */
    fun reopen() {
        if (end?.reopens != true) return
        stop()
        attempts = 0
        phase = if (frame == null) LivePhase.Connecting else LivePhase.Reconnecting
        start()
    }

    private suspend fun loop() {
        while (true) {
            val line = try {
                opener()
            } catch (_: CancellationException) {
                // Our own stop, or the hub's sign-in that did not happen.
                currentCoroutineContext().ensureActive()
                closes = true
                return
            } catch (e: Exception) {
                val end = LiveRules.end(e)
                if (end != null) return finish(end)
                attempts++
                pause(LiveRules.retrySeconds(attempts, e))
                continue
            }
            attach(line)
            try {
                hello?.let(line::send)
                line.events.takeWhile { event ->
                    // After «Done» the line stays only for the module's own close.
                    if (isOver && event is LiveEvent.Closed) return@takeWhile false
                    handle(event)
                    !isOver || doneSent
                }.collect {}
            } finally {
                release(line)
            }
            if (isOver) return
            // A drop, or the hub stopping: a calm try again that keeps the last picture.
            phase = if (wasLive) LivePhase.Reconnecting else LivePhase.Connecting
            attempts++
            pause(LiveRules.retrySeconds(attempts))
        }
    }

    private suspend fun pause(seconds: Int) = delay((seconds * 1_000 * timing.retryScale).toLong())

    private fun handle(event: LiveEvent) {
        when (event) {
            is LiveEvent.Closed -> LiveRules.end(event.close, doneSent)?.let(::finish)
            is LiveEvent.Message -> handle(event.message)
        }
    }

    private fun handle(message: LiveMessage) {
        if (isOver) return
        when (message) {
            is LiveMessage.Session -> if (!sawSession) {
                // The first one only: the title is the session's, the same on every connect.
                sawSession = true
                words = message.title.ifEmpty { null }
            }
            is LiveMessage.Meta -> {
                meta = message.meta
                becomeLive()
            }
            is LiveMessage.State -> {
                val state = message.state
                restart = state.restartReason
                val end = LiveRules.end(state)
                if (end != null) finish(end) else LiveRules.mode(state)?.let { enter(it, state.controlReason == LiveControlReason.Handoff) }
            }
            is LiveMessage.Focus -> follow(message.focus)
            is LiveMessage.Frame -> frames.submit(message.jpeg)
            is LiveMessage.Tap -> agentTap = LiveAgentTap((agentTap?.id ?: 0) + 1, message.x, message.y)
            is LiveMessage.Notice -> hear(message.notice)
        }
    }

    private fun becomeLive() {
        if (isOver) return
        wasLive = true
        attempts = 0
        phase = LivePhase.Live
    }

    /**
     * The module switched the screen's mode: watch takes the hand-off's line away and makes «Done» a hand-back from now
     * on; control after a hand-off shows the line.
     */
    private fun enter(mode: LiveMode, handoff: Boolean) {
        this.mode = mode
        taking = false
        handingBack = false
        if (mode == LiveMode.Watching) {
            watchScreen = true
            doneSent = false
            this.handoff = false
            editingAddress = false
            forgetFocus()
        } else if (handoff) {
            this.handoff = true
        }
    }

    private fun show(picture: ImageBitmap) {
        // A frame of a line that is gone (the app went to the background while it decoded) is not drawn.
        if (connection == null || isOver) return
        frame = picture
        // The contract sends `meta` first; a frame before it shows all the same.
        if (phase != LivePhase.Live) becomeLive()
    }

    private fun finish(end: LiveEnd) {
        if (isOver) return
        phase = LivePhase.Over(end)
        restart = null
        editingAddress = false
        dropNotice()
        forgetFocus()
    }

    private fun attach(line: LiveConnection) {
        connection = line
        // What was asked on the old line may be lost, and the module says its state again.
        taking = false
        handingBack = false
    }

    private fun dropLine() {
        connection?.close()
        connection = null
        frames.clear()
        // The module says the focus again on the next line, after the person's next tap.
        forgetFocus()
    }

    /** A loop is done with its line: closed, and forgotten unless a newer loop has its own already. */
    private fun release(line: LiveConnection) {
        if (connection === line) dropLine() else line.close()
    }

    // The result lines

    private fun hear(said: LiveNotice) {
        val total = pasteTotal
        when (said) {
            // The text on the page says it. After a cut paste its own line stands.
            LiveNotice.PasteDone -> pasteTotal = null
            is LiveNotice.PastePartial -> {
                pasteTotal = null
                show(if (total == null) said else said.copy(of = total))
            }
            LiveNotice.NothingFocused -> {
                pasteTotal = null
                show(said)
            }
            LiveNotice.AddressRefused, LiveNotice.NavigateFailed -> show(said)
        }
    }

    private fun show(said: LiveNotice) {
        notices++
        val line = LiveNoticeLine(notices, said)
        notice = line
        noticeDrop?.cancel()
        noticeDrop = scope.launch {
            delay(timing.noticeMs)
            if (notice == line) notice = null
        }
    }

    private fun dropNotice() {
        noticeDrop?.cancel()
        notice = null
    }

    // The person's input

    private fun send(input: LiveInput) {
        connection?.send(input)
    }

    /**
     * A tap at x and y (0…1 over the frame): a click, down and up; true when it went. While the address is edited, a tap
     * on the picture only ends that. With the keyboard up, a tap outside the field lowers it unless the module reports
     * another field in time; with it down, a tap on the focused field raises it again.
     */
    fun tap(x: Double, y: Double): Boolean {
        if (!acceptsInput) return false
        if (editingAddress) {
            editingAddress = false
            return false
        }
        send(LiveInput.Pointer(LiveInput.Phase.Down, x, y))
        send(LiveInput.Pointer(LiveInput.Phase.Up, x, y))
        val onField = focus?.rect?.contains(x, y) == true
        if (keyboard) {
            if (!onField) dropKeyboardSoon()
        } else if (onField) {
            keyboard = true
            focusCount++
        }
        return true
    }

    /** «Back»: ends the address's edit, else puts the keyboard away; false when there is nothing to step back from. */
    fun stepBack(): Boolean {
        when {
            editingAddress -> editingAddress = false
            keyboard -> hideKeyboard()
            else -> return false
        }
        return true
    }

    /** A tap beside the picture: the keyboard and the address's field step back. */
    fun tapBeside() {
        hideKeyboard()
        editingAddress = false
    }

    /** A scroll by dx and dy page pixels at x and y. */
    fun scroll(x: Double, y: Double, dx: Double, dy: Double) {
        if (acceptsInput && (dx != 0.0 || dy != 0.0)) send(LiveInput.Wheel(x, y, dx, dy))
    }

    /**
     * The module's `focus`: a field raises the keyboard (in control only), a blur lowers it. A field that says it wants no
     * keyboard (`inputmode` none: the page draws its own keys) raises none, and neither does one that comes while the
     * person types an address.
     */
    private fun follow(field: LiveFocus) {
        if (!field.editable || !acceptsInput) return forgetFocus()
        keyboardDrop?.cancel()
        focus = field
        focusCount++
        keyboard = field.mode != "none" && !editingAddress
    }

    /** The keyboard's button: up by hand, for a field the module does not report. */
    fun showKeyboard() {
        if (!acceptsInput) return
        keyboardDrop?.cancel()
        keyboard = true
    }

    /** «Hide», or the keyboard went by itself. The page's field keeps its focus, and a tap on it raises it again. */
    fun hideKeyboard() {
        keyboardDrop?.cancel()
        keyboard = false
    }

    private fun dropKeyboardSoon() {
        keyboardDrop?.cancel()
        keyboardDrop = scope.launch {
            delay(timing.keyboardGraceMs)
            keyboard = false
        }
    }

    private fun forgetFocus() {
        keyboardDrop?.cancel()
        focus = null
        keyboard = false
    }

    /** Characters the keyboard inserted (one, or several at once): typed live, in pieces within the wire's limits. */
    fun type(text: String) {
        if (acceptsInput) LiveInput.pieces(text).forEach { send(LiveInput.Text(it)) }
    }

    /** Backspace, Enter or Tab: the key goes down and up. */
    fun press(key: LiveKey) {
        if (!acceptsInput) return
        send(LiveInput.Key(LiveInput.KeyPhase.Down, key))
        send(LiveInput.Key(LiveInput.KeyPhase.Up, key))
    }

    /**
     * «Paste»: the clipboard's [text] goes to the page's focused field at once, in parts sent in order. Past 20 000
     * characters the rest is not sent, and the line says how much went; the module says how its own part went.
     */
    fun paste(text: String) {
        if (!acceptsInput || text.isEmpty()) return
        val cut = LiveInput.pasteParts(text)
        cut.parts.forEach(::send)
        pasteTotal = cut.total.takeIf { cut.sent < it }
        pasteTotal?.let { show(LiveNotice.PastePartial(cut.sent, it)) }
    }

    /** The address bar opens for editing (the page's keyboard goes), or closes without going anywhere. */
    fun editAddress(on: Boolean) {
        if (on && !acceptsInput) return
        if (on) {
            hideKeyboard()
            addressDraft = null
        }
        editingAddress = on
    }

    /**
     * «Go»: the address as the person typed it. The module applies its own rules, and says so when it refuses one. While
     * the line is down the field stays, with what was typed.
     */
    fun navigate(address: String) {
        if (editingAddress && !acceptsInput) return
        editingAddress = false
        val url = address.trim()
        if (acceptsInput && url.isNotEmpty()) send(LiveInput.Navigate(url))
    }

    fun reload() {
        if (acceptsInput) send(LiveInput.Reload)
    }

    /** «Take control»: the screen switches when the module's `live` comes. */
    fun take() {
        if (!canTake) return
        taking = true
        restart = null
        send(LiveInput.Take)
    }

    /**
     * «Done»: the module is told. On a screen that was in watch, input stops and the viewer stays until the module's
     * `watching`; otherwise the done card shows at once, and the line stays a moment for the module's own close.
     */
    fun done() {
        if (!acceptsInput) return
        doneSent = true
        restart = null
        send(LiveInput.Done)
        forgetFocus()
        editingAddress = false
        if (watchScreen) {
            handingBack = true
            return
        }
        finish(LiveEnd.Done)
        scope.launch {
            delay(timing.doneGraceMs)
            // Unless the person opened something else meanwhile, which an end never does.
            if (isOver) stop()
        }
    }
}

package familyhub.app.model

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import familyhub.fakehub.FakeLivePainter
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveEvent
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveMeta
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking

/** A viewer's line the test drives by hand (`ManualLiveConnection` of `fh:ios/FamilyHubTests/Live/LiveTestSupport.swift`). */
class ManualLine : LiveConnection {
    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = flow { while (true) emit(channel.receiveCatching().getOrNull() ?: break) }
    val sent = mutableListOf<LiveInput>()

    /** The viewer closed it. */
    var closed = false
        private set

    override fun send(input: LiveInput): Boolean {
        if (!closed) sent += input
        return !closed
    }

    override fun close() {
        closed = true
        channel.cancel()
    }

    fun say(message: LiveMessage) {
        channel.trySend(LiveEvent.Message(message))
    }

    fun meta(title: String = "Sklep", url: String = "https://shop.example.net/login") =
        say(LiveMessage.Meta(LiveMeta(LiveSize(1280, 800), title, url)))

    fun state(state: String, reason: String = "") = say(LiveMessage.State(LiveModuleState(state, reason)))

    fun focus(focus: LiveFocus) = say(LiveMessage.Focus(focus))

    fun frame(painter: FakeLivePainter = FakeLivePainter.Blank, page: FakePage = FakePage()) = say(LiveMessage.Frame(painter.paint(page)))

    fun end(code: Int, reason: String = "") {
        channel.trySend(LiveEvent.Closed(LiveClose(code, reason)))
        channel.close()
    }
}

/** A picture that is none: these tests look at no pixel. */
object NoPicture : ImageBitmap {
    override val width = 1280
    override val height = 800
    override val colorSpace: ColorSpace = ColorSpaces.Srgb
    override val hasAlpha = false
    override val config = ImageBitmapConfig.Argb8888

    override fun readPixels(buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int) = Unit

    override fun prepareToDraw() = Unit
}

/** A viewer on lines the test drives, on the test's own thread, with short waits. */
class LiveRig(private val scope: CoroutineScope, decode: (ByteArray) -> ImageBitmap? = { NoPicture }) {
    /** What the next upgrades fail with; a new line when none is left. */
    val failures = ArrayDeque<Exception>()
    val lines = mutableListOf<ManualLine>()
    var attempts = 0
        private set
    val line: ManualLine get() = lines.last()

    val model = LiveViewerModel(
        LiveTarget("https://hub.example.org", "browser", "l-0123456789abcdef", "Browser"),
        scope,
        opener = {
            attempts++
            failures.removeFirstOrNull()?.let { throw it }
            ManualLine().also { lines += it }
        },
        decode = decode,
        timing = LiveViewerModel.Timing(retryScale = 0.01, doneGraceMs = 100, keyboardGraceMs = 150, noticeMs = 200),
    )

    suspend fun connected(): ManualLine {
        model.start()
        eventually("a line") { lines.isNotEmpty() }
        return line
    }

    /** In control: `meta` and `live` came. */
    suspend fun control(): ManualLine = connected().also {
        it.meta()
        it.state("live")
        eventually("in control") { model.acceptsInput }
    }

    /** View-only: an empty title, `meta` and `watching` came. */
    suspend fun watching(): ManualLine = connected().also {
        it.say(LiveMessage.Session(""))
        it.meta()
        it.state("watching")
        eventually("watching") { model.watching }
    }

    companion object {
        fun run(decode: (ByteArray) -> ImageBitmap? = { NoPicture }, block: suspend LiveRig.() -> Unit) = runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            try {
                LiveRig(scope, decode).block()
            } finally {
                scope.cancel()
            }
        }
    }
}

suspend fun eventually(what: String, condition: () -> Boolean) {
    repeat(500) {
        if (condition()) return
        delay(10)
    }
    throw AssertionError("never: $what")
}

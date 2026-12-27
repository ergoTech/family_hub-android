package familyhub.app.ui.live

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.LiveAgentTap
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.live.LiveRect
import familyhub.hubkit.live.LiveSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// The page's picture with the phone's own zoom (`fh:ios/FamilyHub/UI/Live/LiveFrameView.swift`, family-hub v1.22.0). Two
// fingers and a double tap zoom it, one finger pans it while zoomed. In control a tap is a click at that point of the page
// and one finger scrolls the page of a whole picture; in watch the zoom works the same, and nothing goes to the page. The
// rings of the taps are the web viewer's (`fh:web/src/features/live/Ripples.tsx`).

/** The space kept around the whole picture. */
internal val PICTURE_MARGIN = 8.dp
internal val PICTURE_CORNER = 8.dp

private const val ZOOM_MS = 250

/** Scrolls go at most this often: the hub takes 60 inputs a second. */
private const val SCROLL_EVERY_MS = 33L

/**
 * «Dark screen»: the picture inverted, so a light page looks dark; hues roughly stay. The hub web's
 * `invert(0.9) hue-rotate(180deg)` as one matrix (`LiveDarkScreen` of the iPhone app). White becomes a tenth of white.
 */
internal val DarkScreen = ColorMatrix(
    floatArrayOf(
        0.4592f, -1.144f, -0.1152f, 0f, 229.5f,
        -0.3408f, -0.344f, -0.1152f, 0f, 229.5f,
        -0.3408f, -1.144f, 0.6848f, 0f, 229.5f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

/** Where the picture is, and the rings over it: shared with the stick, which scrolls the page at the middle of what shows. */
@Stable
internal class LivePictureState {
    private var stored: LivePlacement? by mutableStateOf(null)
    private var moving: Job? = null

    /** The rings on screen. */
    val rings = mutableStateListOf<Ring>()

    /** The rings drawn so far: the person's, and the assistant's. */
    var personRings = 0
        private set
    var agentRings = 0
        private set

    /** The placement in an area for a page's size: the one kept, fitted to them. */
    fun placement(area: Size, page: LiveSize, margin: Float): LivePlacement =
        stored?.takeIf { it.margin == margin }?.refitted(area, page) ?: LivePlacement.rest(area, page, margin)

    /** The page's point in the middle of what shows, 0…1. */
    val centre: Offset get() = stored?.centre ?: Offset(0.5f, 0.5f)

    fun put(placement: LivePlacement) {
        moving?.cancel()
        stored = placement
    }

    /** Moves there from [from] in a moment, or at once where the system's animations are off. */
    fun moveTo(to: LivePlacement, from: LivePlacement, scope: CoroutineScope) {
        moving?.cancel()
        moving = scope.launch {
            animate(0f, 1f, animationSpec = tween(ZOOM_MS)) { fraction, _ -> stored = from.towards(to, fraction) }
            stored = to
        }
    }

    /** A ring at a point of the page. [still]: with the system's animations off it only fades. */
    fun ring(x: Double, y: Double, agent: Boolean, still: Boolean, scope: CoroutineScope) {
        if (agent) agentRings++ else personRings++
        scope.launch {
            val ring = Ring(x, y, agent, still)
            rings += ring
            try {
                val started = withFrameNanos { it }
                val lasts = if (still) STILL_MS else RING_MS
                do {
                    val passed = withFrameNanos { it } - started
                    ring.progress = (passed / 1e6f / lasts).coerceAtMost(1f)
                } while (ring.progress < 1f)
            } finally {
                rings -= ring
            }
        }
    }

    class Ring(val x: Double, val y: Double, val agent: Boolean, val still: Boolean) {
        var progress by mutableFloatStateOf(0f)
    }

    private companion object {
        const val RING_MS = 350f
        const val STILL_MS = 200f
    }
}

private val RING_SIZE = 44.dp
private val PersonRing = Color(0xFF0A84FF)
private val AgentRing = Color(0xFFFF9F0A)

/** The system's «remove animations»: Compose's own animations follow it by themselves, a hand-made one must ask. */
internal fun animationsOff(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * The picture over the whole free area.
 *
 * @param zoomable the zoom, the pan and the taps work; off, the whole picture shows.
 * @param field the page's field the keyboard types into, kept in view; [fieldCount] counts the module's reports of one.
 * @param onAgentRing a click of the assistant is about to get its ring; false when it had one.
 * @param onTap a tap on the page's point 0…1; true when it went as a click, and gets its ring.
 * @param onMiss a tap beside the picture.
 */
@Composable
internal fun LivePicture(
    frame: ImageBitmap,
    page: LiveSize,
    state: LivePictureState,
    zoomable: Boolean,
    sendsInput: Boolean,
    dark: Boolean,
    title: String,
    field: LiveRect?,
    fieldCount: Int,
    agentTap: LiveAgentTap?,
    onAgentRing: (LiveAgentTap) -> Boolean,
    onTap: (Double, Double) -> Boolean,
    onScroll: (Offset, Offset) -> Unit,
    onMiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val margin = PICTURE_MARGIN.value * density
    BoxWithConstraints(modifier.fillMaxSize()) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        // What the gestures read is always the last composition's.
        val placement by rememberUpdatedState { state.placement(area, page, margin) }
        val inputs by rememberUpdatedState(sendsInput)
        val tapped by rememberUpdatedState(onTap)
        val scrolled by rememberUpdatedState(onScroll)
        val missed by rememberUpdatedState(onMiss)

        LaunchedEffect(zoomable) {
            if (!zoomable && placement().isZoomed) state.moveTo(LivePlacement.rest(area, page, margin), placement(), scope)
        }
        // Another field moves the picture; the keyboard coming up or going keeps the field where it belongs.
        LaunchedEffect(field, fieldCount) {
            if (field != null) placement().let { state.moveTo(it.showing(field, density), it, scope) }
        }
        LaunchedEffect(area) {
            state.put(placement().let { if (field == null) it else it.showing(field, density) })
        }
        LaunchedEffect(agentTap) {
            if (agentTap != null && onAgentRing(agentTap)) {
                state.ring(agentTap.x, agentTap.y, agent = true, still = animationsOff(context), scope)
            }
        }

        val filter = if (dark) remember { ColorFilter.colorMatrix(DarkScreen) } else null
        val border = FamilyHubTheme.colors.separator
        val label = stringResource(R.string.ios_live_page)
        Canvas(
            Modifier
                .fillMaxSize()
                .testTag("live.frame")
                .semantics {
                    role = Role.Image
                    contentDescription = if (title.isEmpty()) label else "$label, $title"
                }
                .pointerInput(zoomable) {
                    if (!zoomable) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = { p -> placement().let { state.moveTo(it.doubleTapped(p), it, scope) } },
                        onTap = { p ->
                            val at = placement().pagePoint(p)
                            if (at == null) {
                                missed()
                            } else if (inputs && tapped(at.x.toDouble(), at.y.toDouble())) {
                                state.ring(at.x.toDouble(), at.y.toDouble(), agent = false, still = animationsOff(context), scope)
                            }
                        },
                    )
                }
                // Inside the taps' one, so that a drag it takes is no tap.
                .pointerInput(zoomable) {
                    if (zoomable) detectMoves({ placement() }, state::put, { inputs }) { at, by -> scrolled(at, by) }
                },
        ) {
            val shown = state.placement(area, page, margin)
            val rect = shown.rect
            val corner = CornerRadius(PICTURE_CORNER.toPx())
            clipRect {
                clipPath(Path().apply { addRoundRect(RoundRect(rect, corner)) }) {
                    drawImage(
                        frame,
                        dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                        dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)),
                        colorFilter = filter,
                    )
                }
                drawRoundRect(border, rect.topLeft, rect.size, corner, style = Stroke(1.dp.toPx() / 2))
                for (ring in state.rings) {
                    val size = if (ring.still) 1f else 0.3f + 1.3f * ring.progress
                    drawCircle(
                        color = if (ring.agent) AgentRing else PersonRing,
                        radius = RING_SIZE.toPx() / 2 * size,
                        center = shown.screenPoint(ring.x, ring.y),
                        alpha = 1 - ring.progress,
                        style = Stroke(2.dp.toPx()),
                    )
                }
            }
        }
    }
}

/** Two fingers zoom and move the picture; one moves a zoomed picture, else it scrolls the page when it [sendsInput]. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectMoves(
    placement: () -> LivePlacement,
    put: (LivePlacement) -> Unit,
    sendsInput: () -> Boolean,
    scroll: (at: Offset, by: Offset) -> Unit,
) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false)
    // The page scrolls where the finger came down.
    val anchor = placement().pagePoint(first.position) ?: Offset(0.5f, 0.5f)
    var moved = Offset.Zero
    var zoomed = 1f
    var past = false
    var fingers = 1
    var pending = Offset.Zero
    var sentAt = 0L
    fun flush() {
        val whole = Offset(pending.x.roundToInt().toFloat(), pending.y.roundToInt().toFloat())
        if (whole == Offset.Zero) return
        scroll(anchor, whole)
        pending -= whole
    }
    var event: PointerEvent
    do {
        event = awaitPointerEvent()
        val pressed = event.changes.count { it.pressed }
        fingers = maxOf(fingers, pressed)
        val pan = event.calculatePan()
        val zoom = event.calculateZoom()
        if (!past) {
            moved += pan
            zoomed *= zoom
            val pinch = abs(1 - zoomed) * event.calculateCentroidSize(useCurrent = false)
            past = moved.getDistance() > viewConfiguration.touchSlop || pinch > viewConfiguration.touchSlop
        }
        if (past) {
            val now = placement()
            when {
                pressed > 1 -> put(now.zoomedBy(zoom, event.calculateCentroid(useCurrent = false)).movedBy(pan))
                now.isZoomed -> put(now.movedBy(pan))
                fingers == 1 && sendsInput() -> {
                    pending += now.pageScroll(pan)
                    val at = event.changes.first().uptimeMillis
                    if (at - sentAt >= SCROLL_EVERY_MS) {
                        sentAt = at
                        flush()
                    }
                }
            }
            event.changes.forEach { if (it.positionChanged()) it.consume() }
        }
    } while (event.changes.any { it.pressed })
    flush()
}

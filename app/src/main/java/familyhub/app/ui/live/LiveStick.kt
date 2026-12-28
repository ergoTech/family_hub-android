package familyhub.app.ui.live

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.random.Random

// The scroll stick (`fh:ios/FamilyHub/UI/Live/LiveStick.swift`, family-hub v1.22.0): a ball in a corner of the free area, in
// control only. The way its knob is pulled scrolls the page and the distance sets the speed. On the wire it is notches of
// a wheel at a human cadence, one a message, each interval jittered, as the contract asks. A long press moves it to
// another corner, which the phone keeps; idle, it fades. Over it, the keyboard's button and «Paste».

/** The stick's numbers, in dp and seconds. */
internal object LiveStick {
    const val BASE = 64f
    const val KNOB = 30f
    const val INSET = 14f

    /** The buttons over the stick: a touch target, and the space between. */
    const val BUTTON = 48f
    const val GAP = 8f

    /** How far the knob goes on screen; the finger may go further. */
    const val TRAVEL = 17f

    /** No scroll this near the centre; full speed [RANGE] beyond it. */
    const val DEAD_ZONE = 6f
    const val RANGE = 26f

    /** Notches a second at the dead zone's edge, and at full speed. */
    const val SLOWEST = 2.0
    const val FASTEST = 24.0

    /** An axis with less of the pull than this stays still: a pull straight down does not drift sideways. */
    const val AXIS_SHARE = 0.35

    /** How much an interval varies either way. */
    const val JITTER = 0.15

    const val LONG_PRESS_MS = 500L
    const val IDLE_AFTER_MS = 2_000L
    const val IDLE_ALPHA = 0.6f

    /** A screen reader's action scrolls this many notches. */
    const val READER_NOTCHES = 3

    /** The speed, 0…1, for the finger's distance from the centre. */
    fun speed(distance: Float): Double = ((distance - DEAD_ZONE) / RANGE).toDouble().coerceIn(0.0, 1.0)

    /** Notches a second along each axis for the finger's offset (right and down positive, as the page's wheel). */
    fun rates(x: Float, y: Float): Pair<Double, Double> {
        val d = hypot(x, y)
        val u = speed(d)
        if (u <= 0) return 0.0 to 0.0
        val rate = SLOWEST + (FASTEST - SLOWEST) * u * u
        val sx = x.toDouble() / d
        val sy = y.toDouble() / d
        return (if (abs(sx) < AXIS_SHARE) 0.0 else rate * sx) to (if (abs(sy) < AXIS_SHARE) 0.0 else rate * sy)
    }
}

/**
 * When each axis's next notch is due: the first at once, then one every 1/rate seconds ± 15 %; a new speed counts at once.
 * A tick far behind (the app was busy) goes on from now instead of sending the missed ones in a burst.
 */
internal class LiveStickPacer(private val random: () -> Double = { Random.nextDouble(-1.0, 1.0) }) {
    private class Axis(var last: Double? = null, var jitter: Double = 0.0)

    private val x = Axis()
    private val y = Axis()

    /** The notches due at [now] (seconds): -1, 0 or 1 an axis. */
    fun tick(rates: Pair<Double, Double>, now: Double): Pair<Int, Int> = step(x, rates.first, now) to step(y, rates.second, now)

    private fun step(axis: Axis, rate: Double, now: Double): Int {
        if (rate == 0.0) {
            axis.last = null
            return 0
        }
        val last = axis.last
        if (last == null) {
            axis.last = now
        } else {
            val due = last + 1 / abs(rate) * (1 + LiveStick.JITTER * axis.jitter)
            if (now < due) return 0
            axis.last = if (now - due < ON_TIME) due else now
        }
        axis.jitter = random().coerceIn(-1.0, 1.0)
        return if (rate > 0) 1 else -1
    }

    private companion object {
        /** Within a poll or two. */
        const val ON_TIME = 0.03
    }
}

/** The four corners of the screen, right to left too: it is where the thumb is. */
internal enum class LiveCorner(val stored: String, val left: Boolean, val top: Boolean) {
    TopLeft("tl", left = true, top = true),
    TopRight("tr", left = false, top = true),
    BottomLeft("bl", left = true, top = false),
    BottomRight("br", left = false, top = false),
    ;

    /** The stick's centre in an area of that size (dp). */
    fun stick(area: Size): Offset {
        val r = LiveStick.INSET + LiveStick.BASE / 2
        return Offset(if (left) r else area.width - r, if (top) r else area.height - r)
    }

    /** The centre of the [n]-th button (from 0): over the stick in a bottom corner, under it in a top one. */
    fun button(n: Int, area: Size): Offset {
        val s = stick(area)
        val d = LiveStick.BASE / 2 + LiveStick.GAP + LiveStick.BUTTON / 2 + n * (LiveStick.BUTTON + LiveStick.GAP)
        return Offset(s.x, if (top) s.y + d else s.y - d)
    }

    companion object {
        fun of(stored: String?): LiveCorner = entries.firstOrNull { it.stored == stored } ?: BottomRight

        /** The corner of the area's quarter [p] is in. */
        fun nearest(p: Offset, area: Size): LiveCorner =
            entries.first { it.left == (p.x < area.width / 2) && it.top == (p.y < area.height / 2) }
    }
}

/**
 * The stick and its two buttons over the free area.
 *
 * @param scroll by whole notches along each axis.
 * @param paste null: the clipboard has no text.
 */
@Composable
internal fun LiveScrollStick(
    corner: LiveCorner,
    moveTo: (LiveCorner) -> Unit,
    scroll: (Int, Int) -> Unit,
    showKeyboard: () -> Unit,
    paste: (() -> Unit)?,
    modifier: Modifier = Modifier,
) = BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
    val area = Size(maxWidth.value, maxHeight.value)
    val density = LocalDensity.current.density
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val send by rememberUpdatedState(scroll)
    val move by rememberUpdatedState(moveTo)
    val here by rememberUpdatedState(corner)
    val room by rememberUpdatedState(area)
    /** The knob's place; while the stick is carried to another corner, how far it is. Both in dp. */
    var knob by remember { mutableStateOf(Offset.Zero) }
    var carried by remember { mutableStateOf<Offset?>(null) }
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(touches) {
        idle = false
        delay(LiveStick.IDLE_AFTER_MS)
        idle = true
    }
    val alpha by animateFloatAsState(if (idle) LiveStick.IDLE_ALPHA else 1f, label = "idle")

    fun Modifier.centredAt(p: Offset, size: Float) = absoluteOffset {
        val shift = carried ?: Offset.Zero
        IntOffset(((p.x + shift.x - size / 2) * density).roundToInt(), ((p.y + shift.y - size / 2) * density).roundToInt())
    }

    if (paste != null) {
        RoundButton(R.drawable.ic_paste, stringResource(R.string.android_live_paste), "live.paste", Modifier.centredAt(corner.button(1, area), LiveStick.BUTTON).alpha(alpha)) {
            touches++
            paste()
        }
    }
    RoundButton(R.drawable.ic_keyboard, stringResource(R.string.ios_live_keyboard), "live.keyboard", Modifier.centredAt(corner.button(0, area), LiveStick.BUTTON).alpha(alpha)) {
        touches++
        showKeyboard()
    }

    val label = stringResource(R.string.ios_live_stick)
    val actions = listOf(
        stringResource(R.string.ios_live_stick_up) to (0 to -1), stringResource(R.string.ios_live_stick_down) to (0 to 1),
        stringResource(R.string.ios_live_stick_left) to (-1 to 0), stringResource(R.string.ios_live_stick_right) to (1 to 0),
    )
    val place = corner.stick(area)
    // This box takes the touches and stays where the finger came down; what shows may be carried away from it.
    Box(
        Modifier
            .absoluteOffset { IntOffset(((place.x - LiveStick.BASE / 2) * density).roundToInt(), ((place.y - LiveStick.BASE / 2) * density).roundToInt()) }
            .size(LiveStick.BASE.dp)
            .testTag("live.stick")
            .semantics {
                contentDescription = label
                customActions = actions.map { (words, by) ->
                    CustomAccessibilityAction(words) {
                        send(by.first * LiveStick.READER_NOTCHES, by.second * LiveStick.READER_NOTCHES)
                        true
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    touches++
                    haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                    var pull = Offset.Zero
                    var fast = false
                    val driver: Job = scope.launch {
                        val pacer = LiveStickPacer()
                        val start = System.nanoTime()
                        while (true) {
                            val (nx, ny) = pacer.tick(LiveStick.rates(pull.x, pull.y), (System.nanoTime() - start) / 1e9)
                            if (nx != 0 || ny != 0) send(nx, ny)
                            delay(POLL_MS)
                        }
                    }
                    // A still press picks the stick up.
                    val hold = scope.launch {
                        delay(LiveStick.LONG_PRESS_MS)
                        driver.cancel()
                        knob = Offset.Zero
                        carried = pull
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            pull = (change.position - down.position) / density
                            if (carried != null) {
                                carried = pull
                                continue
                            }
                            val distance = pull.getDistance()
                            if (distance > LiveStick.DEAD_ZONE) hold.cancel()
                            knob = if (distance > LiveStick.TRAVEL) pull * (LiveStick.TRAVEL / distance) else pull
                            val top = LiveStick.speed(distance) >= TOP_BAND
                            if (top && !fast) haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                            fast = top
                        }
                        carried?.let { move(LiveCorner.nearest(here.stick(room) + it, room)) }
                    } finally {
                        driver.cancel()
                        hold.cancel()
                        knob = Offset.Zero
                        carried = null
                        touches++
                    }
                }
            },
    ) {
        val colors = FamilyHubTheme.colors
        Box(
            Modifier
                .absoluteOffset { (carried ?: Offset.Zero).let { IntOffset((it.x * density).roundToInt(), (it.y * density).roundToInt()) } }
                .size(LiveStick.BASE.dp)
                .scale(if (carried == null) 1f else 1.12f)
                .alpha(alpha)
                .clip(CircleShape)
                .background(colors.surface2)
                .border(1.dp, colors.separator, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            for (quarter in 0 until 4) {
                Box(Modifier.size(LiveStick.BASE.dp).rotate(quarter * 90f), contentAlignment = Alignment.BottomCenter) {
                    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, Modifier.size(14.dp), tint = colors.label2)
                }
            }
            Box(
                Modifier
                    .absoluteOffset { IntOffset((knob.x * density).roundToInt(), (knob.y * density).roundToInt()) }
                    .size(LiveStick.KNOB.dp)
                    .clip(CircleShape)
                    .background(if (colors.isDark) Color(0xFFF5F5F5) else colors.gray)
                    .border(1.dp, Color.Black.copy(alpha = 0.12f), CircleShape),
            )
        }
    }
}

/** The speed from which a light tick says the top speed. */
private const val TOP_BAND = 0.8
private const val POLL_MS = 8L

@Composable
private fun RoundButton(@DrawableRes icon: Int, label: String, tag: String, modifier: Modifier, click: () -> Unit) {
    val colors = FamilyHubTheme.colors
    Box(
        modifier
            .size(LiveStick.BUTTON.dp)
            .clip(CircleShape)
            .background(colors.surface2)
            .border(1.dp, colors.separator, CircleShape)
            .clickable(role = Role.Button, onClick = click)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = colors.label)
    }
}

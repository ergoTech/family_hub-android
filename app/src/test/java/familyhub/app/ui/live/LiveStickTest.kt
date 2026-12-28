package familyhub.app.ui.live

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.random.Random

/** The stick's speed, its notches' cadence and its corners (`fh:ios/FamilyHubTests/Live/LiveStickAndKeysTests.swift`, family-hub v1.22.0). */
class LiveStickTest {
    /** A dead zone of 6, then 2 + 22 u² notches a second, 24 at the most. */
    @Test
    fun theSpeedCurve() {
        val still = 0.0 to 0.0
        assertEquals(still, LiveStick.rates(0f, 0f))
        assertEquals(still, LiveStick.rates(0f, 6f))
        assertEquals(still, LiveStick.rates(-4f, 4f))
        assertEquals(2.0, LiveStick.rates(0f, 6.01f).second, 0.01)
        assertEquals(2 + 22 * 0.25, LiveStick.rates(0f, 19f).second, 1e-6)
        assertEquals(0.0 to 24.0, LiveStick.rates(0f, 32f))
        assertEquals(24.0, LiveStick.rates(0f, 80f).second, 0.0)
        assertEquals("up is up", -24.0, LiveStick.rates(0f, -32f).second, 0.0)
        assertEquals(-24.0, LiveStick.rates(-32f, 0f).first, 0.0)
        LiveStick.rates(30f, 30f).let { (x, y) ->
            assertEquals(24 / sqrt(2.0), x, 0.001)
            assertEquals(x, y, 0.001)
        }
        LiveStick.rates(5f, 30f).let { (x, y) -> assertTrue("no drift sideways", x == 0.0 && y > 20) }
    }

    /** The times of the notches of each axis at a constant pull, asked every millisecond. */
    private fun notches(x: Float, y: Float, seconds: Double, random: () -> Double): Pair<List<Double>, List<Double>> {
        val pacer = LiveStickPacer(random)
        val xs = mutableListOf<Double>()
        val ys = mutableListOf<Double>()
        for (ms in 0 until (seconds * 1000).toInt()) {
            val (nx, ny) = pacer.tick(LiveStick.rates(x, y), ms / 1000.0)
            if (nx != 0) xs += ms / 1000.0
            if (ny != 0) ys += ms / 1000.0
        }
        return xs to ys
    }

    /** The contract: one notch a message, 2 to 24 a second, each interval jittered, never a burst. */
    @Test
    fun notchesComeAtAHumanCadence() {
        val random = Random(7)
        val (none, fast) = notches(0f, 40f, 2.0) { random.nextDouble(-1.0, 1.0) }
        assertTrue(none.isEmpty())
        assertEquals("the first at once", 0.0, fast.first(), 0.0)
        assertTrue("${fast.size}", fast.size in 45..52)
        val gaps = fast.zipWithNext { a, b -> b - a }
        gaps.forEach { assertTrue("$it", it >= 0.85 / 24 - 0.0021 && it <= 1.15 / 24 + 0.0021) }
        assertTrue("jittered", gaps.map { Math.round(it * 1000) }.toSet().size > 3)
        val slow = notches(0f, 6.5f, 1.9) { 0.0 }.second
        assertEquals(4, slow.size)
        val diagonal = notches(-30f, 30f, 1.0) { 0.0 }
        assertTrue(diagonal.first.size in 16..18 && diagonal.first.size == diagonal.second.size)
    }

    @Test
    fun aStallSendsNoBurst() {
        val pacer = LiveStickPacer { 0.0 }
        val rates = LiveStick.rates(0f, 40f)
        assertEquals(1, pacer.tick(rates, 0.0).second)
        assertEquals(1, pacer.tick(rates, 1.0).second)
        assertEquals("the missed ones are gone", 0, pacer.tick(rates, 1.001).second)
        assertEquals(1, pacer.tick(rates, 1.0005 + 1.0 / 24).second)
        assertEquals(0 to 0, pacer.tick(0.0 to 0.0, 1.1))
        assertEquals("out of the dead zone again: at once", 1, pacer.tick(rates, 1.101).second)
    }

    @Test
    fun theCornerIsTheQuarterTheStickIsDroppedIn() {
        val area = Size(390f, 600f)
        assertEquals(LiveCorner.TopLeft, LiveCorner.nearest(Offset(10f, 10f), area))
        assertEquals(LiveCorner.TopRight, LiveCorner.nearest(Offset(300f, 100f), area))
        assertEquals(LiveCorner.BottomLeft, LiveCorner.nearest(Offset(100f, 500f), area))
        assertEquals(LiveCorner.BottomRight, LiveCorner.nearest(Offset(380f, 590f), area))
        assertEquals(Offset(344f, 554f), LiveCorner.BottomRight.stick(area))
        assertEquals(Offset(46f, 46f), LiveCorner.TopLeft.stick(area))
        assertEquals("over the stick", Offset(344f, 490f), LiveCorner.BottomRight.button(0, area))
        assertEquals("under it at the top", Offset(46f, 166f), LiveCorner.TopLeft.button(1, area))
        assertEquals(LiveCorner.TopRight, LiveCorner.of("tr"))
        assertEquals(LiveCorner.BottomRight, LiveCorner.of(null))
    }
}

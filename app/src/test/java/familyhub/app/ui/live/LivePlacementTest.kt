package familyhub.app.ui.live

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import familyhub.hubkit.live.LiveRect
import familyhub.hubkit.live.LiveSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tap's point on the page through the local zoom, and the picture in its area: `LiveGeometryTests` and
 * `LiveZoomFillTests` (`fh:ios/FamilyHubTests/Live/`, family-hub v1.22.0), and the address's own domain.
 */
class LivePlacementTest {
    private val page = LiveSize(1280, 800)
    private val portrait = Size(402f, 520f)
    private val landscape = Size(750f, 270f)

    private fun rest(area: Size) = LivePlacement.rest(area, page, 8f)

    private fun near(expected: Offset, actual: Offset?, tolerance: Float = 0.002f) {
        assertTrue("$actual, not $expected", actual != null && (actual - expected).getDistance() < tolerance)
    }

    private fun near(expected: Float, actual: Float) = assertEquals(expected, actual, 0.01f)

    @Test
    fun atZoomOneThePictureIsFittedAndCentred() {
        rest(portrait).let {
            near(386f, it.picture.width)
            near(241.25f, it.picture.height)
            near(Offset(8f, (520 - 241.25f) / 2), it.origin, 0.01f)
        }
        rest(landscape).let {
            near(254f, it.picture.height)
            near(406.4f, it.picture.width)
            near(Offset((750 - 406.4f) / 2, 8f), it.origin, 0.01f)
        }
    }

    @Test
    fun atZoomOneAPointMapsToThePageAndTheMarginsAreNoPage() {
        for (area in listOf(portrait, landscape)) {
            val it = rest(area)
            val r = it.rect
            near(Offset(0.5f, 0.5f), it.pagePoint(r.center))
            near(Offset(0.25f, 0.75f), it.pagePoint(Offset(r.left + r.width * 0.25f, r.top + r.height * 0.75f)))
            assertNull(it.pagePoint(Offset(r.left - 4, r.center.y)))
            assertNull(it.pagePoint(Offset(r.center.x, r.top - 4)))
        }
    }

    /** Zoomed, the picture may use the whole area, and a point maps through the zoom and the pan. */
    @Test
    fun zoomedAPointMapsThroughTheZoomAndThePan() {
        for (area in listOf(portrait, landscape)) {
            val middle = Offset(area.width / 2, area.height / 2)
            val it = rest(area).zoomedBy(2.5f, middle).movedBy(Offset(-40f, -20f))
            assertTrue(it.isZoomed && it.picture.width >= area.width && it.picture.height >= area.height)
            assertTrue(it.origin.x <= 0 && it.origin.y <= 0)
            near(Offset((middle.x - it.origin.x) / it.picture.width, (middle.y - it.origin.y) / it.picture.height), it.pagePoint(middle))
            // And back: the point shows where it was touched.
            val at = it.pagePoint(middle)!!
            near(middle, it.screenPoint(at.x.toDouble(), at.y.toDouble()), 0.05f)
        }
    }

    @Test
    fun aPinchKeepsThePointUnderTheFingersAndThePictureCoversTheArea() {
        val fingers = Offset(300f, 300f)
        val whole = rest(portrait)
        val zoomed = whole.zoomedBy(3f, fingers)
        near(whole.pagePoint(fingers)!!, zoomed.pagePoint(fingers))
        val pushed = zoomed.movedBy(Offset(10_000f, 10_000f))
        near(Offset.Zero, pushed.origin)
        assertEquals("the most", LivePlacement.MAX_ZOOM, zoomed.zoomedBy(100f, fingers).scale)
        assertEquals("back to the whole picture", whole, zoomed.zoomedBy(0.01f, fingers))
    }

    /** A finger going up scrolls the page down, by page pixels at the current zoom. */
    @Test
    fun aFingersMoveIsPagePixelsTheOtherWay() {
        val whole = rest(portrait)
        near(Offset(0f, 100 * 800 / 241.25f), whole.pageScroll(Offset(0f, -100f)), 0.05f)
        near(Offset(-50f * 1280 / (386 * 2), 0f), whole.zoomedBy(2f, Offset.Zero).pageScroll(Offset(50f, 0f)), 0.05f)
    }

    /** Upright, a double tap fills the area's height; on its side it is 2.5 times. The second one goes back. */
    @Test
    fun aDoubleTapFillsTheHeight() {
        val up = rest(portrait).let { it.doubleTapped(it.rect.center) }
        near(520 / 241.25f, up.scale)
        near(520f, up.picture.height)
        near(0f, up.origin.y)
        assertEquals(rest(portrait), up.doubleTapped(Offset(10f, 10f)))
        val side = rest(landscape).let { it.doubleTapped(it.rect.center) }
        near(LivePlacement.DOUBLE_TAP_ZOOM, side.scale)
        val beside = rest(portrait)
        assertEquals("beside the picture", beside, beside.doubleTapped(Offset(200f, 10f)))
    }

    /** The bars or the keyboard change the height alone: a zoom stays, with the page's point in the middle. */
    @Test
    fun aNewHeightKeepsTheZoomAndTheMiddle() {
        for (height in listOf(420f, 640f)) {
            val area = Size(402f, height)
            assertEquals(LivePlacement.rest(area, page, 8f), rest(portrait).refitted(area, page))
            val zoomed = rest(portrait).zoomedBy(2.5f, Offset(300f, 250f))
            val after = zoomed.refitted(area, page)
            near(2.5f, after.scale)
            near(zoomed.centre.x, after.centre.x)
            // Taller than the picture: centred.
            if (height > 603) near((height - 603.125f) / 2, after.origin.y) else near(zoomed.centre.y, after.centre.y)
        }
    }

    @Test
    fun aRotationOrAnotherPageStartsWithTheWholePicture() {
        val zoomed = rest(portrait).zoomedBy(2.5f, Offset(200f, 200f))
        assertEquals(rest(landscape), zoomed.refitted(landscape, page))
        val square = zoomed.refitted(landscape, LiveSize(800, 800))
        assertFalse(square.isZoomed)
        near(254f, square.picture.width)
    }

    /** The field the keyboard types into reads, and stays above the keyboard. */
    @Test
    fun aFieldIsBroughtIntoView() {
        val area = Size(402f, 300f)
        val field = LiveRect(0.19, 0.6, 0.24, 0.05)
        val it = LivePlacement.rest(area, page, 8f).showing(field, 1f)
        near("a page's pixel is 0.74 dp", 0.74f * 1280, it.picture.width)
        near(Offset(201f, 120f), it.screenPoint(field.midX, field.midY), 0.5f)
        val wide = LivePlacement.rest(area, page, 8f).showing(LiveRect(0.1, 0.5, 0.8, 0.05), 1f).let { it.zoomedBy(3f / it.scale, Offset.Zero) }.showing(LiveRect(0.1, 0.5, 0.8, 0.05), 1f)
        near("its start shows", 402 * 0.05f, wide.screenPoint(0.1, 0.5).x)
        near("the person's own zoom stays", 4f, it.zoomedBy(4f / it.scale, Offset.Zero).showing(field, 1f).scale)
        val low = LivePlacement.rest(Size(800f, 95f), page, 8f)
        assertEquals("a strip over the keyboard, on its side", LivePlacement.MAX_ZOOM, low.showing(field, 1f).scale)
    }

    private fun near(what: String, expected: Float, actual: Float) = assertEquals(what, expected, actual, 0.5f)

    // The address

    @Test
    fun theSitesOwnDomainStandsOut() {
        assertEquals("example.net", ownDomain("shop.example.net"))
        assertEquals("evil.ru", ownDomain("paypal.com.evil.ru"))
        assertEquals("bbc.co.uk", ownDomain("www.bbc.co.uk"))
        assertEquals("example.net:8443", ownDomain("shop.example.net:8443"))
        for (whole in listOf("example.net", "localhost:8080", "192.168.1.20:80", "[::1]:80", "")) assertEquals(whole, ownDomain(whole))
    }
}

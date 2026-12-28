package familyhub.app.ui.live

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import familyhub.hubkit.live.LiveRect
import familyhub.hubkit.live.LiveSize
import kotlin.math.abs

/**
 * Where the page's picture is in the free area between the bars, and how large: the local zoom, as the page in the module's
 * browser never changes its size (`LiveFrameScrollView` of `fh:ios/FamilyHub/UI/Live/LiveFrameView.swift`, family-hub
 * v1.22.0). At zoom 1 the picture is fitted into the area less [margin]; zoomed, it may use the whole area. Along a side it
 * does not fill it is centred; along one it does, it covers the area. All in pixels of the area.
 *
 * @param origin the picture's top left corner.
 */
data class LivePlacement(
    val area: Size,
    val page: LiveSize,
    val margin: Float,
    val scale: Float,
    val origin: Offset,
) {
    /** The picture at zoom 1. */
    private val fitted: Size get() = fit(area, page, margin)

    /** The picture as it is now. */
    val picture: Size get() = fitted * scale

    val rect: Rect get() = Rect(origin, picture)

    val isZoomed: Boolean get() = scale > 1.01f

    /** The page's point (0…1) under [p]; null outside the picture (half a pixel of slack for the zoom's rounding). */
    fun pagePoint(p: Offset): Offset? {
        val size = picture
        if (size.width <= 0 || size.height <= 0 || !rect.inflate(SLACK).contains(p)) return null
        return Offset(((p.x - origin.x) / size.width).coerceIn(0f, 1f), ((p.y - origin.y) / size.height).coerceIn(0f, 1f))
    }

    /** Where the page's point (0…1) shows. */
    fun screenPoint(x: Double, y: Double): Offset =
        Offset(origin.x + (x * picture.width).toFloat(), origin.y + (y * picture.height).toFloat())

    /** The page's point at the centre of what shows: a scroll of the stick goes there. */
    val centre: Offset get() = pagePoint(Offset(area.width / 2, area.height / 2)) ?: Offset(0.5f, 0.5f)

    /** A finger's move on screen as page pixels the page scrolls by: a finger going up scrolls the page down. */
    fun pageScroll(move: Offset): Offset {
        val size = picture
        if (size.width <= 0 || size.height <= 0) return Offset.Zero
        return Offset(-move.x * page.width / size.width, -move.y * page.height / size.height)
    }

    /** The placement kept within its rules: the zoom's bounds, no empty edge beside a picture that is larger. */
    private fun placed(scale: Float, origin: Offset): LivePlacement {
        val s = scale.coerceIn(1f, MAX_ZOOM)
        val size = fitted * s
        return copy(scale = s, origin = Offset(side(origin.x, size.width, area.width), side(origin.y, size.height, area.height)))
    }

    private fun side(at: Float, size: Float, room: Float) = if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)

    /** Zoomed by [factor] with the page's point under [around] kept there. */
    fun zoomedBy(factor: Float, around: Offset): LivePlacement {
        val s = (scale * factor).coerceIn(1f, MAX_ZOOM)
        val k = s / scale
        return placed(s, around - (around - origin) * k)
    }

    fun movedBy(move: Offset): LivePlacement = placed(scale, origin + move)

    /**
     * After a double tap at [p]: from a zoom, back to the whole picture; else zoomed in with that point in the middle.
     * Upright the picture then fills the area's height, with no bands above and below; on its side, or when it nearly
     * fills the height already, [DOUBLE_TAP_ZOOM].
     */
    fun doubleTapped(p: Offset): LivePlacement {
        if (isZoomed) return rest(area, page, margin)
        val fill = if (area.height > area.width && fitted.height > 0) area.height / fitted.height else 0f
        val s = if (fill > 1.01f) minOf(fill, MAX_ZOOM) else DOUBLE_TAP_ZOOM
        val at = pagePoint(p) ?: return this
        return placed(s, Offset(area.width / 2 - at.x * fitted.width * s, area.height / 2 - at.y * fitted.height * s))
    }

    /**
     * In a new area, or for a new size of the page. A new width (a rotation) or another page starts again with the whole
     * picture. A new height only (the bars change, the keyboard comes) keeps a zoom, and the page's point in the middle.
     */
    fun refitted(area: Size, page: LiveSize): LivePlacement {
        if (area == this.area && page == this.page) return this
        val whole = rest(area, page, margin)
        if (!isZoomed || page != this.page || abs(area.width - this.area.width) > SLACK) return whole
        val at = centre
        val size = whole.picture * scale
        return whole.placed(scale, Offset(area.width / 2 - at.x * size.width, area.height / 2 - at.y * size.height))
    }

    /**
     * With the page's [field] in view above the keyboard: large enough that the page's text reads, but at most 90 % of the
     * width, never less than the zoom now, and at 40 % of the height. One wider than the area keeps its start in view.
     * The size that reads is the text's own on the screen ([FIELD_SCALE], the hub web's), as on its side the whole picture
     * is small.
     *
     * @param density the pixels of a dp.
     */
    fun showing(field: LiveRect, density: Float): LivePlacement {
        val width = (field.width * fitted.width).toFloat().coerceAtLeast(1f)
        val reads = FIELD_SCALE * density * page.width / fitted.width.coerceAtLeast(1f)
        val s = maxOf(scale, minOf(area.width * 0.9f / width, reads)).coerceIn(1f, MAX_ZOOM)
        val size = fitted * s
        val left = if (width * s > area.width * 0.9f) {
            area.width * 0.05f - (field.x * size.width).toFloat()
        } else {
            area.width / 2 - (field.midX * size.width).toFloat()
        }
        return placed(s, Offset(left, area.height * 0.4f - (field.midY * size.height).toFloat()))
    }

    /** The way from this placement to [to], at [fraction] 0…1 of it. */
    fun towards(to: LivePlacement, fraction: Float): LivePlacement = to.copy(
        scale = scale + (to.scale - scale) * fraction,
        origin = origin + (to.origin - origin) * fraction,
    )

    companion object {
        const val MAX_ZOOM = 5f

        /** The zoom of a double tap on its side. */
        const val DOUBLE_TAP_ZOOM = 2.5f

        /** The dp of a page's pixel at which its text reads on a phone. */
        const val FIELD_SCALE = 0.74f

        private const val SLACK = 0.5f

        /** The whole picture, centred. */
        fun rest(area: Size, page: LiveSize, margin: Float): LivePlacement {
            val size = fit(area, page, margin)
            return LivePlacement(area, page, margin, 1f, Offset((area.width - size.width) / 2, (area.height - size.height) / 2))
        }

        private fun fit(area: Size, page: LiveSize, margin: Float): Size {
            val w = (area.width - 2 * margin).coerceAtLeast(1f)
            val h = (area.height - 2 * margin).coerceAtLeast(1f)
            if (page.width <= 0 || page.height <= 0) return Size(w, h)
            val s = minOf(w / page.width, h / page.height)
            return Size(page.width * s, page.height * s)
        }
    }
}

package familyhub.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import familyhub.fakehub.FakeLivePainter
import familyhub.fakehub.FakePage
import familyhub.hubkit.live.LiveRect
import java.io.ByteArrayOutputStream

/**
 * Draws the page of the demo's live screen: a made-up Polish shop on example.net, whatever the app's language is, as a
 * real site would be. What the person types, marks and scrolls shows, so the demo does what a real screen does. It never
 * leaves the phone.
 */
internal object DemoLivePainter : FakeLivePainter {
    private const val QUALITY = 80

    override fun paint(page: FakePage): ByteArray {
        val bitmap = Bitmap.createBitmap(FakePage.WIDTH, FakePage.HEIGHT, Bitmap.Config.ARGB_8888)
        try {
            Page(Canvas(bitmap), page).draw()
            return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    private class Page(private val canvas: Canvas, private val page: FakePage) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun draw() {
            canvas.drawColor(0xFFF5F2ED.toInt())
            if (page.isShop) shop() else other()
            header()
        }

        private fun rect(r: RectF, color: Int, radius: Float = 0f) {
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawRoundRect(r, radius, radius, paint)
        }

        private fun rect(x: Int, y: Int, w: Int, h: Int, color: Int, radius: Float = 0f) =
            rect(RectF(x.toFloat(), (y - page.scroll).toFloat(), (x + w).toFloat(), (y + h - page.scroll).toFloat()), color, radius)

        private fun outline(r: RectF, color: Int, width: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = width
            paint.color = color
            canvas.drawRoundRect(r, 6f, 6f, paint)
        }

        private fun text(s: String, x: Float, y: Float, size: Float, color: Int = INK, bold: Boolean = false) {
            paint.style = Paint.Style.FILL
            paint.color = color
            paint.textSize = size
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(s, x, y, paint)
        }

        private fun text(s: String, x: Int, y: Int, size: Float, color: Int = INK, bold: Boolean = false) =
            text(s, x.toFloat(), (y - page.scroll).toFloat(), size, color, bold)

        private fun LiveRect.onPage() = RectF(
            (x * FakePage.WIDTH).toFloat(), (y * FakePage.HEIGHT).toFloat(),
            ((x + width) * FakePage.WIDTH).toFloat(), ((y + height) * FakePage.HEIGHT).toFloat(),
        )

        /** The site's own bar stays at the top as the page scrolls. */
        private fun header() {
            rect(RectF(0f, 0f, FakePage.WIDTH.toFloat(), 64f), Color.WHITE)
            text(if (page.isShop) "Sklep Przykład" else page.title, 40f, 42f, 26f, RED, bold = true)
        }

        private fun shop() {
            rect(210, 110, 370, 460, Color.WHITE, 10f)
            text("Zaloguj się", 240, 158, 28f, bold = true)
            for ((i, name) in listOf("E-mail", "Hasło", "Kod z SMS-a").withIndex()) field(i, name)
            rect(240, 460, 310, 48, RED, 8f)
            text("Zaloguj", 352, 491, 20f, Color.WHITE, bold = true)

            rect(620, 110, 360, 460, Color.WHITE, 10f)
            rect(620, 110, 360, 92, BLUE, 10f)
            text("Zaznacz wszystkie", 640, 148, 20f, Color.WHITE)
            text("drzewa", 640, 182, 28f, Color.WHITE, bold = true)
            for (i in 0..8) picture(i)

            text("Nowości", 210, 650, 28f, bold = true)
            for (i in 0..5) {
                val x = 210 + i % 3 * 262
                val y = 680 + i / 3 * 330
                rect(x, y, 246, 300, Color.WHITE, 10f)
                rect(x + 16, y + 16, 214, 180, GOODS[i], 8f)
                text("Produkt ${i + 1}", x + 16, y + 232, 20f, bold = true)
                text("${19 + i * 10},99 zł", x + 16, y + 266, 20f, GREY)
            }
        }

        private fun field(i: Int, name: String) {
            val field = FakePage.field(i, page.scroll).onPage()
            text(name, field.left, field.top - 8f, 16f, GREY)
            rect(field, 0xFFF0F0F0.toInt(), 6f)
            if (page.focused == i) outline(field, BLUE, 3f)
            val typed = page.fields[i].let { if (i == 1) "•".repeat(it.codePointCount(0, it.length)) else it }
            canvas.save()
            canvas.clipRect(field)
            paint.textSize = TYPED
            paint.typeface = Typeface.DEFAULT
            val width = paint.measureText(typed)
            // The caret stays in sight: a long text shows its end.
            val start = field.left + 12f - (width - field.width() + 30f).coerceAtLeast(0f)
            text(typed, start, field.bottom - 12f, TYPED)
            if (page.focused == i) rect(RectF(start + width + 2f, field.top + 8f, start + width + 4f, field.bottom - 8f), INK)
            canvas.restore()
        }

        /** A picture of the captcha: a tree on every other one, a house on the rest. */
        private fun picture(i: Int) {
            val r = FakePage.picture(i, page.scroll).onPage()
            rect(r, 0xFFCFE3F2.toInt())
            rect(RectF(r.left, r.bottom - 26f, r.right, r.bottom), 0xFF9CC49A.toInt())
            val x = r.centerX()
            if (i % 2 == 0) {
                rect(RectF(x - 5f, r.bottom - 48f, x + 5f, r.bottom - 14f), 0xFF7A5230.toInt())
                paint.color = 0xFF2E7D46.toInt()
                canvas.drawCircle(x, r.bottom - 60f, 24f, paint)
            } else {
                rect(RectF(x - 24f, r.bottom - 58f, x + 24f, r.bottom - 16f), 0xFFE0A060.toInt())
                rect(RectF(x - 28f, r.bottom - 68f, x + 28f, r.bottom - 56f), RED)
            }
            if (i in page.marked) {
                outline(r, BLUE, 6f)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(r.left + 18f, r.top + 18f, 14f, paint)
                text("✓", r.left + 10f, r.top + 25f, 20f, Color.WHITE, bold = true)
            }
        }

        private fun other() {
            text(page.title, 210, 170, 40f, bold = true)
            for (i in 0..18) rect(210, 220 + i * 60, 860 - i * 37 % 240, 18, 0xFFDAD6CF.toInt(), 6f)
        }
    }

    private const val TYPED = 20f
    private const val INK = 0xFF222222.toInt()
    private const val GREY = 0xFF6B6B6B.toInt()
    private const val RED = 0xFFBF382B.toInt()
    private const val BLUE = 0xFF3366D9.toInt()
    private val GOODS = listOf(0xFFE8C9A0, 0xFFA9C8D8, 0xFFC9B6DC, 0xFFB9D3A8, 0xFFE3B0A8, 0xFFD8D09A).map { it.toInt() }
}

package familyhub.app.ui.onboarding

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** A grey picture, one byte a pixel. */
internal class Picture(val width: Int, val height: Int, val pixels: ByteArray = ByteArray(width * height) { WHITE }) {
    operator fun get(x: Int, y: Int): Byte = pixels[y * width + x]

    operator fun set(x: Int, y: Int, value: Byte) {
        pixels[y * width + x] = value
    }

    fun paste(other: Picture, left: Int, top: Int): Picture = apply {
        for (y in 0 until other.height) for (x in 0 until other.width) this[left + x, top + y] = other[x, y]
    }

    /** Turned a quarter turn clockwise. */
    fun turned(): Picture {
        val result = Picture(height, width)
        for (y in 0 until height) for (x in 0 until width) result[height - 1 - y, x] = this[x, y]
        return result
    }

    fun inverted(): Picture = Picture(width, height, ByteArray(pixels.size) { (255 - (pixels[it].toInt() and 255)).toByte() })

    fun fill(left: Int, top: Int, w: Int, h: Int, value: Byte) {
        for (y in top until top + h) for (x in left until left + w) this[x, y] = value
    }

    companion object {
        const val WHITE: Byte = -1
        const val BLACK: Byte = 0

        /** A code with its quiet zone, [scale] pixels a module. */
        fun qr(text: String, scale: Int = 4, format: BarcodeFormat = BarcodeFormat.QR_CODE): Picture {
            val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4)
                .takeIf { format == BarcodeFormat.QR_CODE }.orEmpty()
            val modules = MultiFormatWriter().encode(text, format, 0, 0, hints)
            val rows = if (modules.height == 1) 40 else modules.height
            val result = Picture(modules.width * scale, rows * scale)
            for (y in 0 until result.height) {
                for (x in 0 until result.width) {
                    if (modules[x / scale, if (modules.height == 1) 0 else y / scale]) result[x, y] = BLACK
                }
            }
            return result
        }
    }
}

internal fun QrDecoder.decode(picture: Picture): String? =
    decode(ByteBuffer.wrap(picture.pixels), picture.width, 1, 0, 0, picture.width, picture.height)

class QrDecoderTest {
    private val decoder = QrDecoder()
    private val link = "https://hub.example.org/join#t=abcdefghijklmnop"

    /** A code off the centre of a 640 by 480 frame. */
    private fun frame(text: String = link) = Picture(640, 480).paste(Picture.qr(text), 150, 90)

    @Test
    fun readsACode() {
        assertEquals(link, decoder.decode(frame()))
    }

    @Test
    fun readsACodeAtEveryQuarterTurn() {
        var picture = frame()
        for (degrees in listOf(90, 180, 270)) {
            picture = picture.turned()
            assertEquals("$degrees", link, decoder.decode(picture))
        }
    }

    @Test
    fun readsALightCodeOnADarkGround() {
        assertEquals(link, decoder.decode(frame().inverted()))
    }

    @Test
    fun readsALongJoinLink() {
        val long = "https://family.hub.example.org:8443/join#t=" + "AbCd0123_-".repeat(30)
        val picture = Picture(1280, 960).paste(Picture.qr(long), 300, 200)

        assertEquals(long, decoder.decode(picture))
    }

    @Test
    fun skipsThePaddingOfEachRow() {
        val picture = frame()
        val rowStride = picture.width + 64
        // The last row of a camera's plane ends with its last pixel, without the padding.
        val plane = ByteArray(rowStride * (picture.height - 1) + picture.width) { 0x55 }
        for (y in 0 until picture.height) {
            picture.pixels.copyInto(plane, y * rowStride, y * picture.width, (y + 1) * picture.width)
        }
        val buffer = ByteBuffer.wrap(plane)

        assertEquals(link, decoder.decode(buffer, rowStride, 1, 0, 0, picture.width, picture.height))
        assertEquals(0, buffer.position())
    }

    @Test
    fun skipsTheBytesBetweenPixels() {
        val picture = frame()
        val rowStride = picture.width * 2 + 16
        val plane = ByteBuffer.allocateDirect(rowStride * (picture.height - 1) + picture.width * 2 - 1)
        for (i in 0 until plane.capacity()) plane.put(i, 0x55)
        for (y in 0 until picture.height) for (x in 0 until picture.width) plane.put(y * rowStride + x * 2, picture[x, y])

        assertEquals(link, decoder.decode(plane, rowStride, 2, 0, 0, picture.width, picture.height))
    }

    @Test
    fun readsOnlyThePartThatIsNotCroppedAway() {
        val picture = Picture(960, 480)
            .paste(Picture.qr("left"), 40, 40)
            .paste(Picture.qr(link), 560, 140)
        val buffer = ByteBuffer.wrap(picture.pixels)

        assertEquals(link, decoder.decode(buffer, picture.width, 1, 480, 100, 480, 360))
        assertEquals("left", decoder.decode(buffer, picture.width, 1, 0, 0, 480, 360))
        assertNull(decoder.decode(buffer, picture.width, 1, 300, 0, 200, 480))
    }

    @Test
    fun findsNothingInAFrameWithoutACode() {
        assertNull(decoder.decode(Picture(640, 480)))
        val stripes = Picture(640, 480)
        for (x in 0 until 640 step 16) stripes.fill(x, 0, 8, 480, Picture.BLACK)
        assertNull(decoder.decode(stripes))
    }

    @Test
    fun readsNoOtherFormat() {
        for (format in listOf(BarcodeFormat.CODE_128, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC)) {
            val picture = Picture(640, 480).paste(Picture.qr("FAMILYHUB", format = format), 100, 100)
            assertNull("$format", decoder.decode(picture))
        }
    }

    @Test
    fun readsACodeWithASmallDefectAndNoneWithALargeOne() {
        val code = Picture.qr(link)
        val scratched = frame().apply { fill(150 + code.width / 2, 90 + code.height / 2, 16, 16, Picture.BLACK) }
        val torn = frame().apply { fill(150, 90 + code.height / 3, code.width, code.height / 2, Picture.WHITE) }

        assertEquals(link, decoder.decode(scratched))
        assertNull(decoder.decode(torn))
    }

    @Test
    fun readsOneOfTwoCodes() {
        val other = "https://example.org/other"
        val picture = Picture(960, 480).paste(Picture.qr(link), 40, 100).paste(Picture.qr(other), 520, 100)

        val code = decoder.decode(picture)

        assertTrue(code, code == link || code == other)
    }

    @Test
    fun readsFrameAfterFrame() {
        val second = "https://hub.example.org/join#t=second"

        assertEquals(link, decoder.decode(frame()))
        assertNull(decoder.decode(Picture(640, 480)))
        assertEquals(second, decoder.decode(Picture(320, 320).paste(Picture.qr(second), 40, 40)))
        assertEquals(link, decoder.decode(frame()))
    }
}

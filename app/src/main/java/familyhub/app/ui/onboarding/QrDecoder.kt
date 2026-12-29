package familyhub.app.ui.onboarding

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader
import com.google.zxing.qrcode.QRCodeReader
import java.nio.ByteBuffer

/**
 * Reads a QR code out of a camera frame's luminance (Y) plane with ZXing, inside the app. QR codes only, dark on light
 * or light on dark. A code at any angle is read as it is, so the frame is never rotated.
 *
 * One call gives one text, which is all the scanner screen takes. With several codes in a frame it is whichever of them
 * ZXing reads; none is preferred, and a later frame may give another one.
 *
 * Not thread safe: the array of the picture is kept from one frame to the next.
 */
internal class QrDecoder {
    private val reader = QRCodeReader()

    // For a frame with several codes, where the single reader may take its three corners from different ones.
    private val multiReader = QRCodeMultiReader()
    private var luminance = ByteArray(0)

    /**
     * The text of a code in the [width] by [height] part of the plane that starts at [left], [top]; null when none can
     * be read. A row of the plane takes [rowStride] bytes, a pixel [pixelStride]. The buffer's position is not moved.
     */
    fun decode(
        plane: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ): String? {
        copy(plane, rowStride, pixelStride, left, top, width, height)
        val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
        return read(BinaryBitmap(HybridBinarizer(source))) ?: read(BinaryBitmap(HybridBinarizer(source.invert())))
    }

    /** Packs the part of the plane that is read into [luminance], one byte a pixel and no padding. */
    private fun copy(
        plane: ByteBuffer,
        rowStride: Int,
        pixelStride: Int,
        left: Int,
        top: Int,
        width: Int,
        height: Int,
    ) {
        if (luminance.size != width * height) luminance = ByteArray(width * height)
        val buffer = plane.duplicate()
        val start = buffer.position()
        for (y in 0 until height) {
            val row = start + (top + y) * rowStride + left * pixelStride
            if (pixelStride == 1) {
                buffer.position(row)
                buffer.get(luminance, y * width, width)
            } else {
                for (x in 0 until width) luminance[y * width + x] = buffer.get(row + x * pixelStride)
            }
        }
    }

    private fun read(bitmap: BinaryBitmap): String? =
        try {
            reader.decode(bitmap, HINTS).text
        } catch (_: ReaderException) {
            try {
                multiReader.decodeMultiple(bitmap, HINTS).firstOrNull()?.text
            } catch (_: ReaderException) {
                null
            }
        }

    private companion object {
        val HINTS = mapOf(DecodeHintType.TRY_HARDER to true)
    }
}

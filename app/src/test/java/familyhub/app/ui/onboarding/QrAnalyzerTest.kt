package familyhub.app.ui.onboarding

import android.graphics.Rect
import androidx.camera.core.ImageProxy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.lang.reflect.Proxy
import java.nio.ByteBuffer

/** The analyzer over a frame made by hand. Robolectric for `Rect` and the log. */
@RunWith(RobolectricTestRunner::class)
class QrAnalyzerTest {
    private val codes = mutableListOf<String>()
    private val analyzer = QrAnalyzer { codes.add(it) }
    private var closed = 0

    /** An [ImageProxy] of which only what the analyzer asks for exists. */
    private fun frame(picture: Picture, crop: Rect = Rect(0, 0, picture.width, picture.height)): ImageProxy {
        val plane = fake<ImageProxy.PlaneProxy> { name ->
            when (name) {
                "getBuffer" -> ByteBuffer.wrap(picture.pixels)
                "getRowStride" -> picture.width
                "getPixelStride" -> 1
                else -> error(name)
            }
        }
        return fake { name ->
            when (name) {
                "getPlanes" -> arrayOf(plane)
                "getCropRect" -> crop
                "close" -> {
                    closed++
                    Unit
                }
                else -> error(name)
            }
        }
    }

    private inline fun <reified T> fake(crossinline answer: (String) -> Any): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> answer(method.name) } as T

    @Test
    fun handsOverTheCodeAndClosesTheFrame() {
        analyzer.analyze(frame(Picture(400, 400).paste(Picture.qr("code"), 100, 100)))

        assertEquals(listOf("code"), codes)
        assertEquals(1, closed)
    }

    @Test
    fun closesAFrameWithoutACode() {
        analyzer.analyze(frame(Picture(400, 400)))

        assertEquals(emptyList<String>(), codes)
        assertEquals(1, closed)
    }

    @Test
    fun closesAFrameThatTheDecoderFailsOnAndReadsTheNextOne() {
        // A crop outside the picture: the copy of the plane throws.
        analyzer.analyze(frame(Picture(400, 400), crop = Rect(0, 0, 800, 800)))
        assertEquals(1, closed)

        analyzer.analyze(frame(Picture(400, 400).paste(Picture.qr("next"), 100, 100)))

        assertEquals(listOf("next"), codes)
        assertEquals(2, closed)
    }
}

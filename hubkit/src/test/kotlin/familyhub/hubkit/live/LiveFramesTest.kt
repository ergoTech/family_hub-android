package familyhub.hubkit.live

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

/** Pictures made by the JDK's own encoder. */
internal object TestJpegs {
    fun of(w: Int, h: Int, format: String = "jpg"): ByteArray {
        val out = ByteArrayOutputStream()
        check(ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), format, out))
        return out.toByteArray()
    }
}

/**
 * `LiveFramesTests` (`fh:ios/HubKit/Tests/HubKitTests/Live/LiveFramesTests.swift`, family-hub v1.22.0). The decoder is the
 * platform's and has its own test in the app; here the JDK's stands in for it.
 */
class LiveFramesTest {
    private fun width(jpeg: ByteArray): Int? = try {
        ImageIO.read(ByteArrayInputStream(jpeg))?.width
    } catch (_: java.io.IOException) {
        null
    }

    private suspend fun LiveFrameQueue<*>.settle() {
        repeat(500) {
            if (isIdle) return
            delay(10)
        }
        throw AssertionError("the queue never settled")
    }

    @Test
    fun theHeaderSaysTheSize() {
        assertEquals(LiveSize(1280, 800), LiveJpeg.size(TestJpegs.of(1280, 800)))
        // Fill bytes before the marker of the frame header.
        val header = byteArrayOf(-1, 0xD8.toByte(), -1, -1, -1, 0xC0.toByte(), 0, 17, 8, 0, 40, 0, 64, 3, 1, 1, 1)
        assertEquals(LiveSize(64, 40), LiveJpeg.size(header))
    }

    @Test
    fun onlyJpegsPass() {
        assertNull(LiveJpeg.size(TestJpegs.of(64, 40, "png")))
        assertNull(LiveJpeg.size("not an image".encodeToByteArray()))
        assertNull(LiveJpeg.size(ByteArray(0)))
        assertNull("cut before its size", LiveJpeg.size(TestJpegs.of(320, 200).copyOf(24)))
        assertNull("the scan before a size", LiveJpeg.size(byteArrayOf(-1, 0xD8.toByte(), -1, 0xDA.toByte(), 0, 2, 0, 0, 0)))
    }

    /** A frame larger than 4096 pixels a side is refused before anything decodes it. */
    @Test
    fun anOversizedFrameIsRefused() = runBlocking {
        assertTrue(LiveJpeg.fits(TestJpegs.of(4096, 8)))
        var decoded = 0
        val queue = LiveFrameQueue<Int>(this, decode = { decoded++; width(it) }) {}
        for (big in listOf(TestJpegs.of(4097, 8), TestJpegs.of(8, 5000))) {
            assertFalse(LiveJpeg.fits(big))
            queue.submit(big)
            queue.settle()
        }
        assertEquals(0 to 2, decoded to queue.refused)
    }

    /** However fast frames come, at most one decodes and one waits; the newest is the one drawn last. */
    @Test
    fun theQueueKeepsOnlyTheNewestFrame() = runBlocking {
        val seen = mutableListOf<Int>()
        val queue = LiveFrameQueue(this, decode = { Thread.sleep(20); width(it) }) { seen += it }
        for (i in 0 until 40) {
            queue.submit(TestJpegs.of(16 + i, 10))
            if (i == 0) delay(5)
        }
        queue.settle()
        assertEquals(16 + 39, seen.last())
        assertTrue("$seen", seen.size <= 3)
        assertTrue(queue.dropped >= 37)
        assertEquals(seen.size, queue.delivered)
    }

    @Test
    fun aFrameThatDoesNotDecodeIsCounted() = runBlocking {
        val seen = mutableListOf<Int>()
        val queue = LiveFrameQueue(this, decode = ::width) { seen += it }
        queue.submit("garbage".encodeToByteArray())
        queue.settle()
        assertEquals(1, queue.refused)
        assertTrue(seen.isEmpty())
        // The next one shows all the same.
        queue.submit(TestJpegs.of(20, 10))
        queue.settle()
        assertEquals(listOf(20), seen)
    }
}

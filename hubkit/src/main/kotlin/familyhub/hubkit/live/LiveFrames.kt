package familyhub.hubkit.live

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What a frame's header says, read without decoding it: a frame is untrusted bytes, and only a JPEG of a bounded size
 * may reach the decoder (`fh:web/src/lib/live.ts`, `jpegSize`, family-hub v1.22.0).
 */
object LiveJpeg {
    /** The largest side a frame may have, in pixels (`contract.LiveMaxFrameSide`): 64 MiB decoded at the most. */
    const val MAX_SIDE = 4096

    /** Whether [bytes] start at [from] as a JPEG does. */
    fun startsAsJpeg(bytes: ByteArray, from: Int = 0): Boolean = bytes.size >= from + 3 &&
        bytes[from] == 0xFF.toByte() && bytes[from + 1] == 0xD8.toByte() && bytes[from + 2] == 0xFF.toByte()

    /** The size its first frame header (SOF) says; null for bytes that are no JPEG or reach the scan before one. */
    fun size(jpeg: ByteArray): LiveSize? {
        if (!startsAsJpeg(jpeg)) return null
        fun at(i: Int) = jpeg[i].toInt() and 0xFF
        var i = 2
        while (i + 3 < jpeg.size) {
            if (at(i) != 0xFF) return null
            var marker = at(i + 1)
            // Any number of 0xFF may fill the space before a marker.
            while (marker == 0xFF && i + 2 < jpeg.size) {
                i++
                marker = at(i + 1)
            }
            // The markers without a length: TEM, RST0…7, SOI.
            if (marker == 0x01 || marker in 0xD0..0xD8) {
                i += 2
                continue
            }
            // The scan, or the end, before any size.
            if (marker == 0xDA || marker == 0xD9 || i + 3 >= jpeg.size) return null
            val length = (at(i + 2) shl 8) or at(i + 3)
            if (length < 2) return null
            // SOF0…15, but not DHT (C4), JPG (C8) and DAC (CC): length, precision, height, width.
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (i + 8 >= jpeg.size) return null
                return LiveSize(width = (at(i + 7) shl 8) or at(i + 8), height = (at(i + 5) shl 8) or at(i + 6))
            }
            i += 2 + length
        }
        return null
    }

    /** Whether the frame may be decoded: a JPEG of 1…[MAX_SIDE] pixels a side. */
    fun fits(jpeg: ByteArray): Boolean = size(jpeg)?.let { it.width in 1..MAX_SIDE && it.height in 1..MAX_SIDE } == true
}

/**
 * The frames on their way to the screen, the newest wins: at most one decodes at a time and at most one waits, so however
 * fast the module sends, the viewer holds two compressed frames and one decoded picture on its way. A frame that comes
 * while another waits replaces it (`LiveFrameQueue` of `fh:ios/HubKit/Sources/HubKit/Live/LiveFrames.swift`).
 *
 * Used from one thread ([scope]'s); only [decode] runs elsewhere.
 *
 * @param decode the platform's decoder; called only with a JPEG whose size [LiveJpeg.fits]. Null: it did not decode.
 * @param deliver takes each picture, in [scope].
 */
class LiveFrameQueue<T : Any>(
    private val scope: CoroutineScope,
    private val decoder: CoroutineDispatcher = Dispatchers.Default,
    private val decode: (ByteArray) -> T?,
    private val deliver: (T) -> Unit,
) {
    private var waiting: ByteArray? = null
    private var running = false

    /** Frames that were not decoded because a newer one came first. */
    var dropped = 0
        private set

    /** Frames decoded and handed over. */
    var delivered = 0
        private set

    /** Frames that did not decode: no JPEG, too large, broken. */
    var refused = 0
        private set

    /** Nothing waits and nothing decodes. */
    val isIdle: Boolean get() = waiting == null && !running

    /** A frame came: it waits for its turn, in the place of one that waits already. */
    fun submit(jpeg: ByteArray) {
        if (waiting != null) dropped++
        waiting = jpeg
        if (running) return
        running = true
        scope.launch {
            try {
                drain()
            } finally {
                running = false
            }
        }
    }

    /** Forgets the frame that waits. */
    fun clear() {
        waiting = null
    }

    private suspend fun drain() {
        while (true) {
            val next = waiting ?: return
            waiting = null
            val picture = withContext(decoder) { if (LiveJpeg.fits(next)) decode(next) else null }
            if (picture == null) {
                refused++
            } else {
                delivered++
                deliver(picture)
            }
        }
    }
}

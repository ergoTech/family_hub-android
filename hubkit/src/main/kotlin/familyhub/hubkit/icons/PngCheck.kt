package familyhub.hubkit.icons

import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * The check of a module's icon before the app shows it, after the hub's `contract.ValidateIcon`: a PNG of at most
 * 128 KiB, square, 64 to 512 pixels per side, whose image data inflates to exactly the image. HubKit is stricter where
 * it costs nothing: every chunk's CRC must hold, the first chunk is `IHDR`, there is image data, and nothing follows
 * `IEND`. It is looser in details of the chunk stream that only a full decoder reads, for example: `IDAT` chunks need
 * not be consecutive, a `PLTE` is not checked for its length or its colour type (a paletted image needs one before its
 * data, no more), and `tRNS` and the order of other chunks are not checked. The hub checks the bytes again before it
 * serves them, and the app decodes them with the platform decoder.
 *
 * Ported from `fh:ios/HubKit/Sources/HubKit/Icons/PNGCheck.swift` (family-hub v1.11.0). The bytes come off the network
 * and are untrusted: the check reads them in place and never sizes anything by a length they claim. A chunk's length
 * is compared with the bytes that are left before it is used, and the pixel data is inflated through a fixed buffer
 * that stops at the size the header promises.
 *
 * Deviation from iOS: there ImageIO decodes the pixels. `:hubkit` has no image decoder, so the check inflates the
 * `IDAT` stream instead and refuses what a decoder would refuse for the stream: a header that is not a PNG header, a
 * paletted image without a palette, a zlib stream that is broken, shorter or longer than the image, or a scanline
 * with an unknown filter type. It does not turn the samples into pixels.
 */
object PngCheck {
    /** The file's size limit. */
    const val MAX_BYTES = 128 shl 10

    /** The smallest side, in pixels. */
    const val MIN_SIDE = 64

    /** The largest side, in pixels. */
    const val MAX_SIDE = 512

    /** Why an icon was refused. */
    sealed interface Failure {
        data object Empty : Failure

        data class TooLarge(val bytes: Int) : Failure

        data object NotPng : Failure

        /** A chunk is wrong: [reason] names how. */
        data class BadChunk(val reason: String) : Failure

        data class NotSquare(val width: Int, val height: Int) : Failure

        data class SideOutOfRange(val side: Int) : Failure

        data object DoesNotDecode : Failure
    }

    /** What [check] throws. */
    class Refused(val failure: Failure) : Exception(failure.toString())

    /** The PNG's width and height from its `IHDR`, after the whole check. */
    data class Size(val width: Int, val height: Int)

    /** Checks [data]; returns its size, or throws [Refused]. */
    fun check(data: ByteArray): Size {
        val header = inspect(data)
        if (header is Inspected.Refused) throw Refused(header.failure)
        return (header as Inspected.Valid).size
    }

    /** Why [data] is not a valid icon, or null when it is. */
    fun failure(data: ByteArray): Failure? = (inspect(data) as? Inspected.Refused)?.failure

    /** True when [check] passes. */
    fun isValid(data: ByteArray): Boolean = failure(data) == null

    /** The hub's short content hash of an icon: the first 8 bytes of its SHA-256, in lowercase hex. */
    fun hash(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return buildString { for (i in 0 until 8) append("%02x".format(digest[i].toInt() and 0xFF)) }
    }

    private sealed interface Inspected {
        class Valid(val size: Size) : Inspected

        class Refused(val failure: Failure) : Inspected
    }

    private fun inspect(data: ByteArray): Inspected {
        if (data.isEmpty()) return refuse(Failure.Empty)
        if (data.size > MAX_BYTES) return refuse(Failure.TooLarge(data.size))
        if (data.size < SIGNATURE.size || !hasSignature(data)) return refuse(Failure.NotPng)
        val chunks = when (val walk = walkChunks(data)) {
            is Walk.Bad -> return refuse(walk.failure)
            is Walk.Good -> walk
        }
        val size = chunks.header.size
        if (size.width != size.height) return refuse(Failure.NotSquare(size.width, size.height))
        if (size.width !in MIN_SIDE..MAX_SIDE) return refuse(Failure.SideOutOfRange(size.width))
        // The size is checked before the stream is read, so that a small file cannot make anything big.
        if (!inflatesToTheImage(data, chunks)) return refuse(Failure.DoesNotDecode)
        return Inspected.Valid(size)
    }

    private fun refuse(failure: Failure): Inspected = Inspected.Refused(failure)

    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun hasSignature(b: ByteArray): Boolean = SIGNATURE.indices.all { b[it] == SIGNATURE[it] }

    // The chunks

    private class Header(
        val size: Size,
        val bitDepth: Int,
        val colorType: Int,
        val compression: Int,
        val filter: Int,
        val interlace: Int,
    )

    /** A byte range of the file. */
    private class Span(val from: Int, val to: Int)

    private sealed interface Walk {
        class Bad(val failure: Failure.BadChunk) : Walk

        /** A well-formed chunk stream: the header, the `IDAT` bodies in order, and whether a `PLTE` came before them. */
        class Good(val header: Header, val idat: List<Span>, val paletteBeforeData: Boolean) : Walk
    }

    /** Walks the chunks: lengths in bounds, CRCs right, `IHDR` first (13 bytes), `IDAT` present, `IEND` last. */
    private fun walkChunks(b: ByteArray): Walk {
        var i = SIGNATURE.size
        var header: Header? = null
        val idat = mutableListOf<Span>()
        var palette = false
        var paletteBeforeData = false
        while (i < b.size) {
            // A chunk is length, type, body and CRC: 12 bytes besides the body.
            if (i + CHUNK_OVERHEAD > b.size) return bad("truncated")
            val length = be32(b, i)
            // The length is unsigned and compared in a Long with what is left of the file: a claim of 4 GiB is refused
            // here, before anything is sized by it or added to an Int.
            if (length > (b.size - i - CHUNK_OVERHEAD).toLong()) return bad("length")
            val n = length.toInt()
            val type = typeName(b, i + 4)
            val body = i + 8
            if (crc32(b, i + 4, body + n) != be32(b, body + n)) return bad("crc of $type")
            if (header == null) {
                if (type != "IHDR" || n != IHDR_LENGTH) return bad("IHDR is not first")
                header = Header(
                    size = Size(clamp(be32(b, body)), clamp(be32(b, body + 4))),
                    bitDepth = b[body + 8].toInt() and 0xFF,
                    colorType = b[body + 9].toInt() and 0xFF,
                    compression = b[body + 10].toInt() and 0xFF,
                    filter = b[body + 11].toInt() and 0xFF,
                    interlace = b[body + 12].toInt() and 0xFF,
                )
            } else if (type == "IHDR") {
                return bad("a second IHDR")
            }
            if (type == "PLTE" && idat.isEmpty()) palette = true
            if (type == "IDAT") {
                if (idat.isEmpty()) paletteBeforeData = palette
                idat += Span(body, body + n)
            }
            i += CHUNK_OVERHEAD + n
            if (type == "IEND") {
                if (i != b.size) return bad("bytes after IEND")
                if (idat.isEmpty()) return bad("no image data")
                return Walk.Good(header!!, idat, paletteBeforeData)
            }
        }
        return bad("no IEND")
    }

    private fun bad(reason: String): Walk = Walk.Bad(Failure.BadChunk(reason))

    /** The chunk's type as text, with anything that is not a letter shown as `?` (the bytes are the network's). */
    private fun typeName(b: ByteArray, at: Int): String = buildString {
        for (k in at until at + 4) {
            val c = b[k].toInt() and 0xFF
            append(if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code) c.toChar() else '?')
        }
    }

    private fun be32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    /** A side that does not fit an Int is out of range whatever it is: [MAX_SIDE] refuses it. */
    private fun clamp(v: Long): Int = if (v > Int.MAX_VALUE) Int.MAX_VALUE else v.toInt()

    /** The PNG chunk CRC: CRC-32 over the type and the body (`java.util.zip.CRC32` is the same polynomial). */
    private fun crc32(b: ByteArray, from: Int, to: Int): Long {
        val crc = CRC32()
        crc.update(b, from, to - from)
        return crc.value
    }

    private const val CHUNK_OVERHEAD = 12
    private const val IHDR_LENGTH = 13

    // The pixel data

    /** [count] scanlines of [length] bytes each, the filter byte included. */
    private class Run(val length: Int, val count: Int)

    /** The scanlines of the image in the order they are stored: one run, or the runs of the seven Adam7 passes. */
    private fun scanlines(width: Int, height: Int, bitsPerPixel: Int, interlaced: Boolean): List<Run> {
        fun rowBytes(w: Int) = 1 + (w * bitsPerPixel + 7) / 8
        if (!interlaced) return listOf(Run(rowBytes(width), height))
        return ADAM7.mapNotNull { (x0, y0, dx, dy) ->
            val w = if (width > x0) (width - x0 + dx - 1) / dx else 0
            val h = if (height > y0) (height - y0 + dy - 1) / dy else 0
            if (w == 0 || h == 0) null else Run(rowBytes(w), h)
        }
    }

    /** Pass starts and steps: x0, y0, dx, dy. */
    private val ADAM7 = listOf(
        listOf(0, 0, 8, 8), listOf(4, 0, 8, 8), listOf(0, 4, 4, 8), listOf(2, 0, 4, 4),
        listOf(0, 2, 2, 4), listOf(1, 0, 2, 2), listOf(0, 1, 1, 2),
    ).map { Quad(it[0], it[1], it[2], it[3]) }

    private data class Quad(val x0: Int, val y0: Int, val dx: Int, val dy: Int)

    /** Bits per pixel, or null when the colour type and the bit depth are not a combination PNG has. */
    private fun bitsPerPixel(colorType: Int, bitDepth: Int): Int? {
        val channels = when (colorType) {
            0, 3 -> 1
            2 -> 3
            4 -> 2
            6 -> 4
            else -> return null
        }
        val depths = when (colorType) {
            0 -> intArrayOf(1, 2, 4, 8, 16)
            3 -> intArrayOf(1, 2, 4, 8)
            else -> intArrayOf(8, 16)
        }
        return if (bitDepth in depths) channels * bitDepth else null
    }

    /** Where the inflated bytes are in the scanlines: whether the next one starts a row, and how far the row goes. */
    private class Cursor(private val runs: List<Run>) {
        private var run = 0
        private var rowsLeft = runs.firstOrNull()?.count ?: 0
        var left = runs.firstOrNull()?.length ?: 0
            private set
        private var rowLength = left

        val atRowStart: Boolean get() = left == rowLength

        fun advance(n: Int) {
            left -= n
            if (left > 0) return
            rowsLeft--
            if (rowsLeft == 0) {
                run++
                rowsLeft = runs.getOrNull(run)?.count ?: 0
            }
            rowLength = runs.getOrNull(run)?.length ?: 0
            left = rowLength
        }
    }

    /**
     * Whether the `IDAT` stream inflates to exactly the scanlines the header describes, each starting with a filter
     * type from 0 to 4. A fixed 8 KiB buffer takes the output, and the inflating stops the moment it gives more than
     * the image holds, so a stream that expands a thousandfold costs one buffer.
     */
    private fun inflatesToTheImage(b: ByteArray, walk: Walk.Good): Boolean {
        val h = walk.header
        if (h.compression != 0 || h.filter != 0 || h.interlace !in 0..1) return false
        val bpp = bitsPerPixel(h.colorType, h.bitDepth) ?: return false
        if (h.colorType == 3 && !walk.paletteBeforeData) return false
        val runs = scanlines(h.size.width, h.size.height, bpp, h.interlace == 1)
        var expected = runs.sumOf { it.length.toLong() * it.count }
        val cursor = Cursor(runs)
        val out = ByteArray(BUFFER)
        val inflater = Inflater()
        try {
            for (span in walk.idat) {
                if (span.to == span.from) continue
                // Data in a chunk after the zlib stream ended is surplus.
                if (inflater.finished()) return false
                inflater.setInput(b, span.from, span.to - span.from)
                while (!inflater.finished()) {
                    val n = try {
                        inflater.inflate(out)
                    } catch (_: DataFormatException) {
                        return false
                    }
                    if (n == 0) {
                        // Out of input: the stream goes on in the next chunk. Anything else that gives nothing (a
                        // dictionary the PNG format has none of) is a stream no decoder reads.
                        if (inflater.needsInput() && !inflater.needsDictionary()) break
                        return false
                    }
                    if (n > expected) return false
                    expected -= n
                    var at = 0
                    while (at < n) {
                        // No scanline is left but the stream still gives bytes: more than the image holds. (`expected`
                        // stops this earlier; the loop must not depend on it to end.)
                        if (cursor.left == 0) return false
                        if (cursor.atRowStart && (out[at].toInt() and 0xFF) > MAX_FILTER) return false
                        val take = minOf(cursor.left, n - at)
                        cursor.advance(take)
                        at += take
                    }
                }
                // Bytes that follow the end of the zlib stream in its chunk are surplus too.
                if (inflater.finished() && inflater.remaining > 0) return false
            }
            return inflater.finished() && expected == 0L
        } finally {
            inflater.end()
        }
    }

    private const val BUFFER = 8 shl 10
    private const val MAX_FILTER = 4
}

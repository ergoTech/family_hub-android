package familyhub.hubkit.icons

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** One PNG chunk of a test file. */
internal class TestChunk(val type: String, val body: ByteArray)

/**
 * PNGs for the tests. The images come from the JDK's `ImageIO`, an encoder and a decoder that are not ours, so a test
 * can ask it too whether a file decodes. The chunk helpers take a file apart and put a new one together with right
 * CRCs, to make files that are well formed and wrong.
 */
internal object TestPngs {
    init {
        System.setProperty("java.awt.headless", "true")
    }

    val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    fun resource(name: String): ByteArray =
        TestPngs::class.java.getResourceAsStream("/icons/$name")!!.use { it.readBytes() }

    val school: ByteArray by lazy { resource("school.png") }
    val hello: ByteArray by lazy { resource("hello.png") }

    /** A PNG of [width] × [height] made by `ImageIO`: [type] is a `BufferedImage` type, [interlaced] writes Adam7. */
    fun image(
        width: Int,
        height: Int,
        type: Int = BufferedImage.TYPE_INT_RGB,
        interlaced: Boolean = false,
    ): ByteArray {
        val image = BufferedImage(width, height, type)
        // Not one colour: a gradient, so that the compressed stream is more than a few bytes.
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, (x * 7 + y * 13) * 0x010203 + 0x336699)
        val writer = ImageIO.getImageWritersByFormatName("png").next()
        val param = writer.defaultWriteParam
        if (param.canWriteProgressive()) {
            param.progressiveMode = if (interlaced) ImageWriteParam.MODE_DEFAULT else ImageWriteParam.MODE_DISABLED
        }
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, null), param)
        }
        writer.dispose()
        return out.toByteArray()
    }

    /** Whether the JDK's own PNG decoder reads [png] in full. */
    fun jdkDecodes(png: ByteArray): Boolean = try {
        ImageIO.read(png.inputStream()) != null
    } catch (_: Exception) {
        false
    }

    fun chunks(png: ByteArray): List<TestChunk> {
        val out = mutableListOf<TestChunk>()
        var i = signature.size
        while (i < png.size) {
            val length = be32(png, i).toInt()
            out += TestChunk(String(png, i + 4, 4, Charsets.ISO_8859_1), png.copyOfRange(i + 8, i + 8 + length))
            i += 12 + length
        }
        return out
    }

    /** A file from [chunks], each with the right CRC. */
    fun assemble(chunks: List<TestChunk>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(signature)
        chunks.forEach { out.write(chunk(it.type, it.body)) }
        return out.toByteArray()
    }

    fun chunk(type: String, body: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        val crc = CRC32().apply {
            update(typeBytes)
            update(body)
        }.value
        val out = ByteArrayOutputStream()
        out.write(u32(body.size.toLong()))
        out.write(typeBytes)
        out.write(body)
        out.write(u32(crc))
        return out.toByteArray()
    }

    /** The 13 bytes of an `IHDR`. */
    fun ihdr(width: Int, height: Int, bitDepth: Int = 8, colorType: Int = 2, interlace: Int = 0): ByteArray =
        u32(width.toLong()) + u32(height.toLong()) + byteArrayOf(bitDepth.toByte(), colorType.toByte(), 0, 0, interlace.toByte())

    /** A zlib stream of [data]. */
    fun zlib(data: ByteArray, level: Int = Deflater.BEST_COMPRESSION): ByteArray {
        val deflater = Deflater(level)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return out.toByteArray()
    }

    /** The scanlines of an 8-bit RGB, non-interlaced image, every one with filter type [filter]. */
    fun rgbScanlines(width: Int, height: Int, filter: Int = 0): ByteArray {
        val row = ByteArray(1 + width * 3)
        row[0] = filter.toByte()
        val out = ByteArrayOutputStream()
        repeat(height) { out.write(row) }
        return out.toByteArray()
    }

    /** A file of the chunks `IHDR`, the given `IDAT` bodies in order, then `IEND`. */
    fun file(ihdr: ByteArray, vararg idat: ByteArray, between: List<TestChunk> = emptyList()): ByteArray =
        assemble(
            listOf(TestChunk("IHDR", ihdr)) + between + idat.map { TestChunk("IDAT", it) } + TestChunk("IEND", ByteArray(0)),
        )

    fun be32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    fun u32(v: Long): ByteArray =
        byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    /** [png] with a `tEXt`-like chunk of zeros added before `IEND`, so that the whole file is exactly [size] bytes. */
    fun padTo(png: ByteArray, size: Int): ByteArray {
        val chunks = chunks(png)
        val withoutEnd = chunks.dropLast(1)
        val base = assemble(withoutEnd + TestChunk("prVt", ByteArray(0)) + chunks.last()).size
        val pad = size - base
        require(pad >= 0) { "the file is already larger than $size" }
        return assemble(withoutEnd + TestChunk("prVt", ByteArray(pad)) + chunks.last())
    }
}

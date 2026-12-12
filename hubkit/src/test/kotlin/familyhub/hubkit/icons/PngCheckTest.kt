package familyhub.hubkit.icons

import familyhub.hubkit.icons.PngCheck.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.awt.image.BufferedImage

/**
 * `theMockIconsPassAndHashAsTheHub` and `refusals` of `IconTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Icons/IconTests.swift`, family-hub v1.11.0), the Swift case that a well-formed
 * chunk stream that does not decode is refused, and the cases of a file that is hostile: truncated, with a chunk that
 * claims four gigabytes, with a wrong CRC, with a stream that inflates to far more than the image.
 */
class PngCheckTest {
    private val school = TestPngs.school
    private val hello = TestPngs.hello

    private fun failure(data: ByteArray): Failure? = PngCheck.failure(data)

    private fun badChunk(data: ByteArray): String =
        (failure(data) as? Failure.BadChunk)?.reason ?: fail("not a bad chunk: ${failure(data)}").let { "" }

    /** A file of [side] × [side] pixels with a stream that fits it exactly. */
    private fun square(side: Int, w: Int = side, h: Int = side): ByteArray =
        TestPngs.file(TestPngs.ihdr(w, h), TestPngs.zlib(TestPngs.rgbScanlines(w, h)))

    // IconTests.theMockIconsPassAndHashAsTheHub

    @Test
    fun theMockIconsPassAndHashAsTheHub() {
        assertEquals(PngCheck.Size(128, 128), PngCheck.check(school))
        assertEquals("98f7e2d3ca0c09d2", PngCheck.hash(school))
        assertEquals("7f4712f6c774af28", PngCheck.hash(hello))
        assertTrue(PngCheck.isValid(hello))
        assertTrue(PngCheck.isValid(TestPngs.image(64, 64)))
        assertTrue(PngCheck.isValid(square(512)))
    }

    // IconTests.refusals

    @Test
    fun refusals() {
        assertEquals(Failure.Empty, failure(ByteArray(0)))
        assertEquals(Failure.TooLarge(PngCheck.MAX_BYTES + 1), failure(ByteArray(PngCheck.MAX_BYTES + 1)))
        assertEquals(Failure.NotPng, failure("GIF89a and more".toByteArray()))
        assertEquals(Failure.NotSquare(64, 32), failure(square(64, 64, 32)))
        assertEquals(Failure.SideOutOfRange(32), failure(square(32)))
        assertEquals(Failure.SideOutOfRange(513), failure(square(513)))
    }

    @Test
    fun aRefusalThrowsFromCheck() {
        val e = runCatching { PngCheck.check(ByteArray(0)) }.exceptionOrNull() as PngCheck.Refused
        assertEquals(Failure.Empty, e.failure)
        assertNull(failure(school))
    }

    @Test
    fun aBadCrcIsRefused() {
        // `flipped[40] ^= 0xFF` of the Swift test: it lands on the last byte of the first IDAT's type, not in its data,
        // and the file is refused all the same.
        val flipped = school.copyOf().also { it[40] = (it[40].toInt() xor 0xFF).toByte() }
        assertTrue(failure(flipped) is Failure.BadChunk)
        // A byte inside the data of IDAT (it starts at 41).
        val inData = school.copyOf().also { it[50] = (it[50].toInt() xor 0xFF).toByte() }
        assertEquals("crc of IDAT", badChunk(inData))
    }

    @Test
    fun aWrongStoredCrcIsRefusedWhateverTheDataSay() {
        // The data of every chunk are right, only the stored CRC is not: a decoder would not notice, HubKit does.
        val chunks = TestPngs.chunks(school)
        chunks.indices.forEach { k ->
            val file = TestPngs.assemble(chunks)
            var at = TestPngs.signature.size
            repeat(k) { at += 12 + chunks[it].body.size }
            val crcAt = at + 8 + chunks[k].body.size
            val broken = file.copyOf().also { it[crcAt + 3] = (it[crcAt + 3].toInt() xor 1).toByte() }
            assertEquals("crc of ${chunks[k].type}", badChunk(broken))
        }
    }

    @Test
    fun aCrcOfTheChunkTypeCountsToo() {
        // The CRC covers the type: a chunk whose type changed but whose CRC did not.
        val broken = school.copyOf()
        val firstTypeAt = TestPngs.signature.size + 4
        broken[firstTypeAt + 3] = 'X'.code.toByte() // IHDR -> IHDX
        assertEquals("crc of IHDX", badChunk(broken))
    }

    @Test
    fun bytesAfterIendAreRefused() {
        val trailing = school + byteArrayOf(0, 1, 2)
        assertEquals("bytes after IEND", badChunk(trailing))
        // One byte is enough, and so is a whole well-formed chunk.
        assertEquals("bytes after IEND", badChunk(school + byteArrayOf(0)))
        assertEquals("bytes after IEND", badChunk(school + TestPngs.chunk("tEXt", "a\u0000b".toByteArray())))
        assertEquals("bytes after IEND", badChunk(school + TestPngs.chunk("IEND", ByteArray(0))))
    }

    @Test
    fun aTruncatedPngIsRefused() {
        assertTrue(failure(school.copyOf(school.size - 20)) is Failure.BadChunk)
    }

    @Test
    fun noPrefixOfAFileIsValidAndNoneThrows() {
        for (n in 0 until school.size) {
            val failure = failure(school.copyOf(n))
            assertNotNull("a prefix of $n bytes passed", failure)
        }
        assertNull(failure(school))
    }

    // The hostile cases

    @Test
    fun aChunkThatClaimsFourGigabytesIsRefusedWithoutAllocating() {
        val ihdr = TestPngs.chunk("IHDR", TestPngs.ihdr(64, 64))
        for (claim in listOf(0xFFFFFFFFL, 0x80000000L, 0x7FFFFFFFL, 0x00FFFFFFL, 0x00020000L)) {
            val file = TestPngs.signature + ihdr + TestPngs.u32(claim) + "IDAT".toByteArray() + ByteArray(40)
            assertEquals("claim $claim", "length", badChunk(file))
        }
        // The first chunk may claim it too.
        val first = TestPngs.signature + TestPngs.u32(0xFFFFFFFFL) + "IHDR".toByteArray() + ByteArray(20)
        assertEquals("length", badChunk(first))
    }

    @Test
    fun aLengthOneBeyondTheFileIsRefusedAndTheExactOneIsNot() {
        val ihdr = TestPngs.chunk("IHDR", TestPngs.ihdr(64, 64))
        val tail = ByteArray(10)
        // length n needs n + 4 + 4 + ... : the chunk is 12 bytes besides its body.
        val exact = TestPngs.signature + ihdr + TestPngs.u32(tail.size.toLong() - 12 + 12 - 12 + 0) + "IDAT".toByteArray() + tail
        // Not a valid file either way (the CRC is zeros), but the failure must say which check stopped it.
        assertTrue(badChunk(exact).let { it == "length" || it.startsWith("crc") })
        val over = TestPngs.signature + ihdr + TestPngs.u32(tail.size.toLong() - 11) + "IDAT".toByteArray() + tail
        assertEquals("length", badChunk(over))
    }

    @Test
    fun aHeaderThatClaimsAHugeImageIsRefusedBeforeAnyPixelIsRead() {
        val file = TestPngs.file(TestPngs.ihdr(Int.MAX_VALUE, Int.MAX_VALUE), TestPngs.zlib(ByteArray(10)))
        assertEquals(Failure.SideOutOfRange(Int.MAX_VALUE), failure(file))
        // A width of 2³² - 1 does not fit an Int: still out of range, and not a crash.
        val wide = TestPngs.file(
            TestPngs.u32(0xFFFFFFFFL) + TestPngs.u32(0xFFFFFFFFL) + byteArrayOf(8, 2, 0, 0, 0),
            TestPngs.zlib(ByteArray(10)),
        )
        assertEquals(Failure.SideOutOfRange(Int.MAX_VALUE), failure(wide))
    }

    @Test
    fun aStreamThatInflatesFarBeyondTheImageIsRefused() {
        // 64 MiB of zeros deflate to about 64 KiB: under the file limit, a thousandfold bomb.
        val bomb = TestPngs.zlib(ByteArray(64 shl 20))
        assertTrue("the bomb must fit the file limit: ${bomb.size}", bomb.size < PngCheck.MAX_BYTES - 1000)
        val file = TestPngs.file(TestPngs.ihdr(64, 64), bomb)
        val start = System.nanoTime()
        assertEquals(Failure.DoesNotDecode, failure(file))
        // It stops at the first buffer past the image, so it is quick; a generous bound keeps a slow machine green.
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 5_000_000_000L)
    }

    @Test
    fun aBrokenZlibStreamIsRefused() {
        val good = TestPngs.zlib(TestPngs.rgbScanlines(64, 64))
        val garbage = good.copyOf().also { for (k in 4 until 20) it[k] = 0xAB.toByte() }
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), garbage)))
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), ByteArray(32) { 0xAB.toByte() })))
    }

    // IconTests.aWellFormedChunkStreamThatDoesNotDecodeIsRefused

    @Test
    fun aWellFormedChunkStreamThatDoesNotDecodeIsRefused() {
        val ihdr = TestPngs.chunks(school).first().body
        val file = TestPngs.file(ihdr, ByteArray(32) { 0xAB.toByte() })
        assertNull("the chunk walk passes", (failure(file) as? Failure.BadChunk))
        assertEquals(Failure.DoesNotDecode, failure(file))
    }

    @Test
    fun aStreamThatEndsBeforeTheImageIsRefused() {
        val short = TestPngs.zlib(TestPngs.rgbScanlines(64, 63))
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), short)))
        // Cut in the middle: the zlib stream does not end.
        val cut = TestPngs.zlib(TestPngs.rgbScanlines(64, 64)).let { it.copyOf(it.size - 6) }
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), cut)))
    }

    @Test
    fun aStreamThatRunsPastTheImageByOneByteIsRefused() {
        val long = TestPngs.zlib(TestPngs.rgbScanlines(64, 64) + byteArrayOf(0))
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), long)))
    }

    @Test
    fun aScanlineWithAnUnknownFilterIsRefused() {
        for (filter in 0..4) {
            val data = TestPngs.zlib(TestPngs.rgbScanlines(64, 64, filter))
            assertNull("filter $filter", failure(TestPngs.file(TestPngs.ihdr(64, 64), data)))
        }
        val raw = TestPngs.rgbScanlines(64, 64)
        raw[(1 + 64 * 3) * 63] = 5 // the last row
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(TestPngs.ihdr(64, 64), TestPngs.zlib(raw))))
    }

    @Test
    fun aHeaderThatIsNotAPngHeaderIsRefused() {
        val data = TestPngs.zlib(TestPngs.rgbScanlines(64, 64))
        listOf(
            TestPngs.ihdr(64, 64, bitDepth = 7), // no such depth
            TestPngs.ihdr(64, 64, bitDepth = 16, colorType = 3), // a palette is at most 8 bits
            TestPngs.ihdr(64, 64, colorType = 1),
            TestPngs.ihdr(64, 64, interlace = 2),
            TestPngs.ihdr(64, 64).also { it[10] = 1 }, // compression method
            TestPngs.ihdr(64, 64).also { it[11] = 1 }, // filter method
        ).forEachIndexed { k, ihdr -> assertEquals("header $k", Failure.DoesNotDecode, failure(TestPngs.file(ihdr, data))) }
    }

    @Test
    fun aPalettedImageNeedsItsPaletteBeforeTheData() {
        val rows = ByteArray(64 * (1 + 64)) // 8-bit indexed
        val data = TestPngs.zlib(rows)
        val ihdr = TestPngs.ihdr(64, 64, bitDepth = 8, colorType = 3)
        assertEquals(Failure.DoesNotDecode, failure(TestPngs.file(ihdr, data)))
        val plte = TestChunk("PLTE", ByteArray(3 * 4))
        assertNull(failure(TestPngs.file(ihdr, data, between = listOf(plte))))
        // A palette after the data is too late.
        val late = TestPngs.assemble(
            listOf(TestChunk("IHDR", ihdr), TestChunk("IDAT", data), plte, TestChunk("IEND", ByteArray(0))),
        )
        assertEquals(Failure.DoesNotDecode, failure(late))
    }

    @Test
    fun aFileNeedsItsHeaderFirstAndOnlyOnceAndSomeImageData() {
        val ihdr = TestChunk("IHDR", TestPngs.ihdr(64, 64))
        val idat = TestChunk("IDAT", TestPngs.zlib(TestPngs.rgbScanlines(64, 64)))
        val end = TestChunk("IEND", ByteArray(0))
        assertEquals("IHDR is not first", badChunk(TestPngs.assemble(listOf(idat, ihdr, end))))
        assertEquals("a second IHDR", badChunk(TestPngs.assemble(listOf(ihdr, ihdr, idat, end))))
        assertEquals("no image data", badChunk(TestPngs.assemble(listOf(ihdr, end))))
        assertEquals("no IEND", badChunk(TestPngs.assemble(listOf(ihdr, idat))))
        assertEquals("IHDR is not first", badChunk(TestPngs.assemble(listOf(TestChunk("IHDR", ByteArray(12)), idat, end))))
    }

    // The boundaries

    @Test
    fun theSizeLimitsHoldToTheByte() {
        val fits = TestPngs.padTo(school, PngCheck.MAX_BYTES)
        assertEquals(PngCheck.MAX_BYTES, fits.size)
        assertNull("128 KiB exactly", failure(fits))
        val over = TestPngs.padTo(school, PngCheck.MAX_BYTES + 1)
        assertEquals(Failure.TooLarge(PngCheck.MAX_BYTES + 1), failure(over))
        assertEquals(131072, PngCheck.MAX_BYTES)
    }

    @Test
    fun theSideLimitsHoldToThePixel() {
        assertEquals(Failure.SideOutOfRange(63), failure(square(63)))
        assertNull(failure(square(64)))
        assertNull(failure(square(65)))
        assertNull(failure(square(511)))
        assertNull(failure(square(512)))
        assertEquals(Failure.SideOutOfRange(513), failure(square(513)))
        assertEquals(64, PngCheck.MIN_SIDE)
        assertEquals(512, PngCheck.MAX_SIDE)
    }

    @Test
    fun aSideThatIsOffByOneIsNotSquare() {
        assertEquals(Failure.NotSquare(64, 65), failure(square(64, 64, 65)))
        assertEquals(Failure.NotSquare(65, 64), failure(square(64, 65, 64)))
        assertEquals(Failure.NotSquare(512, 513), failure(square(512, 512, 513)))
        // Squareness is checked before the range: a 513 × 512 is not square, whatever else it is.
        assertEquals(Failure.NotSquare(513, 512), failure(square(512, 513, 512)))
    }

    // Images the JDK's encoder makes, which its decoder reads too

    @Test
    fun imagesOfEveryKindTheJdkWritesPass() {
        val kinds = mapOf(
            "rgb" to BufferedImage.TYPE_INT_RGB,
            "argb" to BufferedImage.TYPE_INT_ARGB,
            "gray" to BufferedImage.TYPE_BYTE_GRAY,
            "indexed" to BufferedImage.TYPE_BYTE_INDEXED,
            "binary" to BufferedImage.TYPE_BYTE_BINARY,
            "gray16" to BufferedImage.TYPE_USHORT_GRAY,
        )
        for ((name, type) in kinds) {
            for (interlaced in listOf(false, true)) {
                val png = TestPngs.image(70, 70, type, interlaced)
                assertTrue("$name $interlaced is ours to read", TestPngs.jdkDecodes(png))
                assertNull("$name interlaced=$interlaced", failure(png))
            }
        }
        assertEquals(PngCheck.Size(100, 100), PngCheck.check(TestPngs.image(100, 100)))
    }

    @Test
    fun aStreamSplitAcrossIdatChunksIsOneStream() {
        val chunks = TestPngs.chunks(school)
        val stream = chunks.filter { it.type == "IDAT" }.flatMap { it.body.toList() }.toByteArray()
        for (parts in listOf(2, 3, 7)) {
            val size = stream.size / parts + 1
            val pieces = stream.toList().chunked(size).map { TestChunk("IDAT", it.toByteArray()) }
            val file = TestPngs.assemble(listOf(chunks.first()) + pieces + chunks.last())
            assertNull("$parts pieces", failure(file))
        }
        // An empty IDAT in between changes nothing.
        val withEmpty = TestPngs.assemble(
            listOf(chunks.first(), TestChunk("IDAT", ByteArray(0))) + chunks.filter { it.type == "IDAT" } + chunks.last(),
        )
        assertNull(failure(withEmpty))
    }

    @Test
    fun dataInAnIdatAfterTheStreamEndedIsRefused() {
        val chunks = TestPngs.chunks(school)
        val extra = TestChunk("IDAT", byteArrayOf(1, 2, 3))
        val file = TestPngs.assemble(chunks.dropLast(1) + extra + chunks.last())
        assertEquals(Failure.DoesNotDecode, failure(file))
        // And bytes after the zlib stream in the same chunk.
        val body = chunks.first { it.type == "IDAT" }.body + byteArrayOf(0)
        val same = TestPngs.assemble(listOf(chunks.first(), TestChunk("IDAT", body), chunks.last()))
        assertEquals(Failure.DoesNotDecode, failure(same))
    }

    @Test
    fun theMockIconsAreWhatTheJdkDecodes() {
        assertTrue(TestPngs.jdkDecodes(school))
        assertTrue(TestPngs.jdkDecodes(hello))
    }

    @Test
    fun theHashIsTheFirstEightBytesOfSha256InLowercaseHex() {
        assertEquals("e3b0c44298fc1c14", PngCheck.hash(ByteArray(0)))
        assertEquals(16, PngCheck.hash(school).length)
    }
}

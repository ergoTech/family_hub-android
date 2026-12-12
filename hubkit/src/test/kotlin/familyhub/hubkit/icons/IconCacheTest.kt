package familyhub.hubkit.icons

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * `theCacheKeepsValidIconsByHashInMemoryAndOnDisk` and `theMemoryCacheIsBounded` of `IconTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Icons/IconTests.swift`, family-hub v1.11.0), and the disk cases of a file that
 * cannot be trusted.
 */
class IconCacheTest {
    private val school = TestPngs.school
    private val hello = TestPngs.hello
    private val schoolHash = "98f7e2d3ca0c09d2"
    private val helloHash = "7f4712f6c774af28"
    private val dir: File = Files.createTempDirectory("hubkit-icons").toFile().resolve("icons")

    @After
    fun cleanUp() {
        dir.parentFile.deleteRecursively()
    }

    private fun png(hash: String) = File(dir, "$hash.png")

    @Test
    fun theCacheKeepsValidIconsByHashInMemoryAndOnDisk() {
        val cache = IconCache(dir)
        assertTrue(cache.store(school))
        assertArrayEquals(school, cache.icon(schoolHash))
        assertTrue(png(schoolHash).isFile)
        // A new cache on the same folder finds it.
        assertArrayEquals(school, IconCache(dir).icon(schoolHash))
        // Not an icon: not kept.
        assertFalse(cache.store(TestPngs.file(TestPngs.ihdr(64, 32), TestPngs.zlib(TestPngs.rgbScanlines(64, 32)))))
        // A file that no longer matches its name is dropped.
        png("0000000000000000").writeBytes(hello)
        assertNull(IconCache(dir).icon("0000000000000000"))
        assertFalse(png("0000000000000000").exists())
        assertNull(cache.icon("../../etc/passwd"))
        cache.clear()
        assertNull(cache.icon(schoolHash))
        assertFalse(dir.exists())
    }

    @Test
    fun theMemoryCacheIsBounded() {
        val cache = IconCache(null, memoryLimit = 1)
        cache.store(school)
        cache.store(hello)
        assertNull(cache.icon(schoolHash))
        assertArrayEquals(hello, cache.icon(helloHash))
    }

    @Test
    fun theCacheKeepsItsOwnCopies() {
        val cache = IconCache(null)
        val mine = school.copyOf()
        cache.store(mine)
        mine[0] = 0 // the caller changes its array after storing
        val first = cache.icon(schoolHash)!!
        assertArrayEquals(school, first)
        first[1] = 0 // and the one it got back
        assertArrayEquals(school, cache.icon(schoolHash))
        // The same for an icon read from disk: the second call is served from the memory the first one filled.
        IconCache(dir).store(school)
        val fromDisk = IconCache(dir)
        fromDisk.icon(schoolHash)!![2] = 0
        assertArrayEquals(school, fromDisk.icon(schoolHash))
    }

    @Test
    fun aHashIsSixteenLowercaseHexCharacters() {
        assertTrue(IconCache.isHash(schoolHash))
        for (bad in listOf("", "98f7e2d3ca0c09d", "98f7e2d3ca0c09d2a", "98F7E2D3CA0C09D2", "98f7e2d3ca0c09dg", "../../etc/passwd", "98f7e2d3ca0c09d\n")) {
            assertFalse("\"$bad\"", IconCache.isHash(bad))
        }
    }

    @Test
    fun aFileOnDiskThatIsNotAnIconIsDeletedAndNotRead() {
        dir.mkdirs()
        // Under its own hash, but the bytes are not a PNG.
        val junk = ByteArray(100) { 7 }
        png(PngCheck.hash(junk)).writeBytes(junk)
        assertNull(IconCache(dir).icon(PngCheck.hash(junk)))
        assertFalse(png(PngCheck.hash(junk)).exists())
    }

    @Test
    fun aHugeFileOnDiskIsDroppedWithoutBeingRead() {
        dir.mkdirs()
        val name = "aaaaaaaaaaaaaaaa"
        // Sparse: the length is 1 GiB, the disk takes nothing.
        java.io.RandomAccessFile(png(name), "rw").use { it.setLength(1L shl 30) }
        assertNull(IconCache(dir).icon(name))
        assertFalse(png(name).exists())
    }

    @Test
    fun aDirectoryWhereTheFileShouldBeIsNoIcon() {
        png(schoolHash).mkdirs()
        assertNull(IconCache(dir).icon(schoolHash))
    }

    @Test
    fun aFailureToWriteIsNotAFailureToKeep() {
        // The folder cannot be made (a file is in its way): the icon is still in memory.
        dir.parentFile.mkdirs()
        dir.writeText("a file where the folder goes")
        val cache = IconCache(dir)
        assertTrue(cache.store(school))
        assertArrayEquals(school, cache.icon(schoolHash))
        assertTrue(dir.isFile)
    }

    @Test
    fun storingLeavesNoTemporaryFile() {
        IconCache(dir).store(school)
        assertEquals(listOf("$schoolHash.png"), dir.list()!!.toList())
    }

    @Test
    fun theDefaultMemoryLimitIsSixtyFour() {
        val cache = IconCache(null)
        assertEquals(64, IconCache.DEFAULT_MEMORY_LIMIT)
        assertTrue(cache.store(school))
    }
}

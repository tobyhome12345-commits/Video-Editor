package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LutTest {
    @get:Rule val folder = TemporaryFolder()

    private fun cube(size: Int, header: String = "", rows: Int = size * size * size, newline: String = "\n") = buildString {
        append(header).append("LUT_3D_SIZE $size").append(newline)
        repeat(rows) { append("${(it % size) / (size - 1f)} 0.25 1.5e-1").append(newline) }
    }

    private fun parse(text: String) = CubeLut.parse(text.byteInputStream())
    private fun problem(text: String) = assertThrows(LutException::class.java) { parse(text) }.message!!

    @Test fun readsAllThreeSizes() {
        for (size in listOf(17, 33, 65)) {
            val lut = parse(cube(size))
            assertEquals(size, lut.size)
            assertEquals(size * size * size * 3, lut.rgb.size)
            assertEquals("red changes fastest", 1f / (size - 1), lut.rgb[3], 1e-6f)
            assertEquals(0.15f, lut.rgb.last(), 1e-6f)
        }
    }

    @Test fun copesWithMessyFiles() {
        val header = "\uFEFFTITLE \"My look\"\r\n# made on a computer\r\n\r\nDOMAIN_MIN 0 0 0\r\nDOMAIN_MAX 2 2 2\r\n"
        val lut = parse(cube(2, header, newline = "\r\n") + "\r\n# the end\r\n")
        assertArrayEquals(floatArrayOf(2f, 2f, 2f), lut.domainMax, 0f)
        assertEquals(-1f, parse("LUT_3D_INPUT_RANGE -1 1\n" + cube(2)).domainMin[0], 0f)
    }

    @Test fun readsTheStarterLut() {
        assertEquals(33, File("../luts/SkyGrade-Starter.cube").inputStream().use(CubeLut::parse).size)
    }

    @Test fun previewsBlendBetweenPoints() {
        // Swaps red and blue, so a mixed-up axis or channel shows. Straight lines between points keep it exact.
        val swap = FloatArray(8 * 3)
        for (i in 0..7) { swap[i * 3] = (i shr 2).toFloat(); swap[i * 3 + 1] = (i shr 1 and 1).toFloat(); swap[i * 3 + 2] = (i and 1).toFloat() }
        val pixels = intArrayOf(0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0x80C80A64.toInt())
        CubeLut(2, swap, FloatArray(3), FloatArray(3) { 1f }).applyTo(pixels)
        assertArrayEquals(intArrayOf(0xFF302010.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0x80640AC8.toInt()), pixels)
        val halved = intArrayOf(0xFFC86432.toInt())
        CubeLut(2, swap, FloatArray(3), FloatArray(3) { 2f }).applyTo(halved)
        assertArrayEquals(intArrayOf(0xFF193264.toInt()), halved)
    }

    @Test fun explainsWhatIsWrong() {
        assertTrue(problem("hello there").contains("isn't a .cube"))
        assertTrue(problem("LUT_1D_SIZE 1024\n0 0 0").contains("1D LUT"))
        assertTrue(problem("LUT_3D_SIZE 129\n").contains("129 point"))
        assertTrue(problem(cube(17, rows = 100)).contains("missing"))
        assertTrue(problem(cube(2, rows = 9)).contains("more colours"))
        assertTrue(problem("LUT_3D_SIZE 2\n0 0 oops").contains("can't be read"))
        assertTrue(problem("LUT_3D_SIZE 2\nDOMAIN_MAX 0 0 0\n" + cube(2).substringAfter('\n')).contains("can't be read"))
    }

    @Test fun libraryKeepsLuts() {
        val dir = File(folder.root, "luts")
        val a = LutLibrary(dir).import("Sunset.CUBE", cube(17).byteInputStream())
        LutLibrary(dir).import("adventure.cube", cube(33).byteInputStream())

        val reopened = LutLibrary(dir)
        assertEquals(listOf("adventure" to 33, "Sunset" to 17), reopened.list().map { it.name to it.size })
        assertEquals(17, reopened.load(a.id).size)

        reopened.import("Sunset.cube", cube(17).byteInputStream())
        assertEquals("the same LUT twice is still one LUT", 2, reopened.list().size)
        reopened.delete(a.id)
        assertEquals(listOf("adventure"), reopened.list().map { it.name })
    }

    @Test fun badFilesAreNeverSaved() {
        val library = LutLibrary(folder.root)
        assertThrows(LutException::class.java) { library.import("x.cube", "nope".byteInputStream()) }
        val zip = assertThrows(LutException::class.java) { library.import("luts.zip", "PK\u0003\u0004".byteInputStream()) }
        assertTrue(zip.message!!.contains("Extract"))
        val endless = object : java.io.InputStream() {
            override fun read() = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        assertTrue(assertThrows(LutException::class.java) { library.import("video.mp4", endless) }.message!!.contains("too big"))
        assertTrue(library.list().isEmpty())
    }
}

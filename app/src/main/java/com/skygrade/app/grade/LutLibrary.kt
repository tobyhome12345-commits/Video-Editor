package com.skygrade.app.grade

import android.content.res.AssetManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** [builtIn] ones come with the app, so they can't be deleted. */
data class LutEntry(val id: String, val name: String, val size: Int, val builtIn: Boolean = false)

/**
 * The saved LUTs, one file each in the app's private storage. Each file is the imported .cube with
 * two comment lines on top for its name and size, so there's no separate index to get out of step.
 *
 * Those in the assets folder [builtIn] are always there, and come first.
 */
class LutLibrary(private val dir: File, private val assets: AssetManager? = null, private val builtIn: String? = null) {

    fun list(): List<LutEntry> = supplied.keys.mapNotNull(::suppliedEntry) + dir.listFiles { f -> f.extension == "cube" }.orEmpty()
        .mapNotNull(::readEntry)
        // Imported before it came with the app.
        .filter { it.id !in supplied }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** The files that come with the app, by id. An id depends only on what's in the file, like for any other LUT. */
    private val supplied: Map<String, String> by lazy {
        if (assets == null || builtIn == null) emptyMap()
        else assets.list(builtIn).orEmpty().sortedBy(ORDER::indexOf).associateBy { assets.open("$builtIn/$it").use { file -> idOf(file.readBytes()) } }
    }

    private fun suppliedEntry(id: String) = supplied[id]?.let {
        LutEntry(id, it.removePrefix("SkyGrade-").removeSuffix(".cube").replace('-', ' '), BUILT_IN_SIZE, builtIn = true)
    }

    /** The same colours always get the same id, so adding a LUT twice doesn't make a copy. */
    private fun idOf(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }

    /** Checks the whole file before saving, so everything in the library is known to work. */
    fun import(fileName: String, input: InputStream): LutEntry {
        val bytes = input.use(::readLimited)
        if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())
            throw LutException("It's a ZIP file. Open it in My Files, tap Extract, then add the .cube files from inside.")
        val lut = CubeLut.parse(bytes.inputStream())

        val id = idOf(bytes)
        suppliedEntry(id)?.let { return it }
        val name = fileName.replace(Regex("\\.cube$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\p{Cntrl}"), " ").trim().take(80).ifEmpty { "My LUT" }
        dir.mkdirs()
        val temp = File(dir, "$id.tmp")
        temp.outputStream().use {
            it.write("$NAME$name\n$SIZE${lut.size}\n".toByteArray())
            it.write(bytes)
        }
        if (!temp.renameTo(file(id))) throw LutException("It couldn't be saved. Check the phone has free space.")
        return LutEntry(id, name, lut.size)
    }

    fun load(id: String): CubeLut = CubeLut.parse(
        supplied[id]?.let { checkNotNull(assets).open("$builtIn/$it") } ?: file(id).inputStream())

    fun delete(id: String) {
        file(id).delete()
    }

    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
            // Someone will tap a video by mistake. Stop early instead of reading gigabytes.
            if (out.size() > MAX_BYTES) throw LutException("It's too big to be a LUT.")
        }
    }

    private fun file(id: String) = File(dir, "$id.cube")

    private fun readEntry(file: File): LutEntry? = runCatching {
        file.bufferedReader().use {
            val name = it.readLine().removePrefix(NAME)
            LutEntry(file.nameWithoutExtension, name, it.readLine().removePrefix(SIZE).toInt())
        }
    }.getOrNull()

    private companion object {
        /** What tools/make_vibrant_luts.py and tools/make_s24_luts.py make. */
        const val BUILT_IN_SIZE = 33
        val ORDER = listOf("SkyGrade-Vibrant.cube", "SkyGrade-Vibrant-Soft.cube", "SkyGrade-Vibrant-Golden.cube",
            "S24 Natural.cube", "S24 Vibrant.cube", "S24 Soft.cube", "S24 Golden.cube")
        const val NAME = "# SkyGrade name: "
        const val SIZE = "# SkyGrade size: "
        const val MAX_BYTES = 32 * 1024 * 1024
    }
}

package com.skygrade.app.grade

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Process
import android.util.LruCache
import com.skygrade.app.R
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Small pictures of what each LUT does, to look at before picking one. Each is the same strip of [SCENES] log photos,
 * side by side, as this kind of log, put through the LUT at full strength. They're made one at a time on a low priority thread, so playback
 * always goes first, and kept in the app's cache, as reading a big LUT takes a moment.
 */
class LutPreviews(private val context: Context, private val library: LutLibrary, private val film: Film = Film.DLog) {

    private val dir = File(context.cacheDir, if (film == Film.DLog) "previews" else "previews-${film.luts}")
    private val ready = LruCache<String, Bitmap>(16)
    private val worker = Executors.newSingleThreadExecutor { work ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); work.run() }, "LUT previews").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /** The preview, if it doesn't have to be loaded first. */
    fun readyNow(lut: LutEntry?): Bitmap? = ready[key(lut)]

    /** The photos through this LUT, or untouched for null. Returns null if the LUT can't be read. */
    suspend fun load(lut: LutEntry?): Bitmap? = readyNow(lut) ?: withContext(worker) {
        readyNow(lut) ?: runCatching { if (lut == null) scenes() else saved(lut) ?: make(lut) }.getOrNull()?.also { ready.put(key(lut), it) }
    }

    fun delete(lut: LutEntry) {
        ready.remove(key(lut))
        file(lut).delete()
    }

    fun close() = worker.close()

    private fun saved(lut: LutEntry): Bitmap? = file(lut).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    private fun make(lut: LutEntry): Bitmap {
        val picture = scenes()
        val pixels = IntArray(picture.width * picture.height)
        picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
        library.load(lut.id).applyTo(pixels)
        val result = Bitmap.createBitmap(pixels, picture.width, picture.height, Bitmap.Config.ARGB_8888)
        // An update of the app could change these, and they're only a few.
        if (lut.builtIn) return result
        // Not being able to save it only means making it again next time.
        runCatching {
            dir.mkdirs()
            val temp = File(dir, "${lut.id}.tmp")
            temp.outputStream().use { result.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            temp.renameTo(file(lut))
        }
        return result
    }

    private fun scenes(): Bitmap = checkNotNull(
        BitmapFactory.decodeResource(context.resources, if (film == Film.SamsungLog) R.drawable.lut_scenes_s24 else R.drawable.lut_scenes, BitmapFactory.Options().apply { inScaled = false }),
    )

    private fun key(lut: LutEntry?) = lut?.id ?: "none"

    /** A LUT's id comes from what's inside it, so a saved preview can't be out of date. */
    private fun file(lut: LutEntry) = File(dir, "${lut.id}.jpg")

    companion object {
        /** How many photos of the same size sit side by side in res/drawable-nodpi/lut_scenes.webp and lut_scenes_s24.webp. */
        const val SCENES = 3
    }
}

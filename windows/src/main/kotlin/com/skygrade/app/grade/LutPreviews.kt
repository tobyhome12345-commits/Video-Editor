package com.skygrade.app.grade

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.skygrade.app.res.Res
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Small pictures of what each LUT does, to look at before picking one. Each is the same strip of [SCENES] log photos,
 * side by side, put through the LUT at full strength. They're made one at a time on a low priority thread, so playback
 * always goes first, and kept in the app's folder, as reading a big LUT takes a moment.
 */
class LutPreviews(private val dir: File, private val library: LutLibrary) {

    private val ready = ConcurrentHashMap<String, ImageBitmap>()
    private val worker = Executors.newSingleThreadExecutor { work ->
        Thread(work, "LUT previews").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.asCoroutineDispatcher()

    /** The preview, if it doesn't have to be loaded first. */
    fun readyNow(lut: LutEntry?): ImageBitmap? = ready[key(lut)]

    /** The photos through this LUT, or untouched for null. Returns null if the LUT can't be read. */
    suspend fun load(lut: LutEntry?): ImageBitmap? = readyNow(lut) ?: withContext(worker) {
        readyNow(lut) ?: runCatching { if (lut == null) scenes() else saved(lut) ?: make(lut) }.getOrNull()
            ?.toComposeImageBitmap()?.also { ready[key(lut)] = it }
    }

    fun delete(lut: LutEntry) {
        ready.remove(key(lut))
        file(lut).delete()
    }

    fun close() = worker.close()

    private fun saved(lut: LutEntry): Image? = file(lut).takeIf { it.exists() }?.let { runCatching { Image.makeFromEncoded(it.readBytes()) }.getOrNull() }

    private suspend fun make(lut: LutEntry): Image {
        val photos = scenes()
        val info = ImageInfo(photos.width, photos.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
        val picture = Bitmap().apply { allocPixels(info) }
        photos.readPixels(picture)
        val bytes = picture.readPixels(info, info.width * 4)!!
        val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val pixels = IntArray(view.capacity()).also { view.get(it) }
        library.load(lut.id).applyTo(pixels)
        view.rewind(); view.put(pixels)
        picture.installPixels(info, bytes, info.width * 4)
        val result = Image.makeFromBitmap(picture)
        // Not being able to save it only means making it again next time.
        runCatching {
            dir.mkdirs()
            val temp = File(dir, "${lut.id}.tmp")
            temp.writeBytes(result.encodeToData(EncodedImageFormat.JPEG, 95)!!.bytes)
            temp.renameTo(file(lut))
        }
        return result
    }

    private suspend fun scenes(): Image = Image.makeFromEncoded(Res.readBytes("files/lut_scenes.webp"))

    private fun key(lut: LutEntry?) = lut?.id ?: "none"

    /** A LUT's id comes from what's inside it, so a saved preview can't be out of date. */
    private fun file(lut: LutEntry) = File(dir, "${lut.id}.jpg")

    companion object {
        /** How many photos of the same size sit side by side in files/lut_scenes.webp. */
        const val SCENES = 3
    }
}

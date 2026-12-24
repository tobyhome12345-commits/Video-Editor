import com.skygrade.app.engine.*
import com.skygrade.app.grade.*
import org.lwjgl.opengles.GLES30
import org.lwjgl.system.MemoryUtil
import java.io.File

/** How long each part of showing and saving a frame takes. Arguments: a clip, and a LUT. */
fun main(args: Array<String>) {
    ClipReader.open(File(args[0]), true).use { reader ->
        println("${reader.info} card=${reader.onGraphicsCard}")
        GpuContext().use { gpu -> Painter(reader.info).use { p ->
            println("${gpu.name} software=${gpu.software}")
            val look = GradeSettings().apply { if (args.size > 1) lut = CubeLut.parse(File(args[1]).inputStream()); adjustments = Adjustments(exposure = 0.3f, contrast = 0.1f, saturation = 0.1f); split = 0f }
            val out = MemoryUtil.memAlloc(8 * 3840 * 2160)
            val at = MemoryUtil.memAddress(out)
            fun time(name: String, work: () -> Unit) { val t = System.nanoTime(); repeat(6) { work() }; print("$name ${(System.nanoTime() - t) / 6_000_000.0}ms  ") }
            var frame = reader.next()!!
            time("decode") { ClipReader.free(frame); frame = reader.next()!! }
            for (shrink in listOf(1, 3)) {
                time("load") { p.load(frame); GLES30.glFinish() }
                time("grade/$shrink") { p.grade(look, 0, shrink); GLES30.glFinish() }
                time("show/$shrink") { p.show(1165, 656, at) }
            }
            p.grade(look, 0, 1)
            time("pack") { p.pack(reader.info.tenBit, at) }
            println()
        } }
    }
}

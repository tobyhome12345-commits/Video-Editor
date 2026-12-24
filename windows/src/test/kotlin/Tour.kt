import androidx.compose.ui.window.application
import com.skygrade.app.AppModel
import com.skygrade.app.MainWindow
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Uses the real app in its real window with a real mouse and keyboard, and takes pictures of it. Not a test by itself.
 *
 * Arguments: a file with one command per line, and the folder for the pictures.
 */
fun main(args: Array<String>) {
    val model = AppModel()
    // Windows' file window changes the folder that short paths start from.
    val shots = File(args[1]).absoluteFile.also { it.mkdirs() }
    thread(name = "Tour") {
        var bad = false
        try {
            val robot = Robot().apply { autoDelay = 15 }
            val until = System.nanoTime() + 20_000_000_000
            while (Window.getWindows().none { it.isShowing }) { check(System.nanoTime() < until) { "No window" }; Thread.sleep(100) }
            Thread.sleep(1500)
            fun window() = Window.getWindows().first { it.isShowing && it is java.awt.Frame && it.title == "SkyGrade" }
            /** Below 1 means a part of the window, and otherwise pixels. Negative counts from the far side. */
            fun x(text: String) = window().run { val i = insets; val w = width - i.left - i.right; val v = text.toFloat(); locationOnScreen.x + i.left + (if (v < 0) w + v else if (v <= 1) w * v else v).toInt() }
            fun y(text: String) = window().run { val i = insets; val h = height - i.top - i.bottom; val v = text.toFloat(); locationOnScreen.y + i.top + (if (v < 0) h + v else if (v <= 1) h * v else v).toInt() }
            for (line in File(args[0]).readLines().map { it.substringBefore("#").trim() }.filter { it.isNotEmpty() }) {
                val windows = System.getProperty("os.name").startsWith("Windows")
                if (line.startsWith("win ") && !windows) continue
                val line = line.removePrefix("win ")
                val p = line.split(" ")
                when (p[0]) {
                    "maximise" -> java.awt.EventQueue.invokeAndWait { (window() as java.awt.Frame).extendedState = java.awt.Frame.MAXIMIZED_BOTH }
                    "restore" -> java.awt.EventQueue.invokeAndWait { (window() as java.awt.Frame).extendedState = java.awt.Frame.NORMAL }
                    "front" -> java.awt.EventQueue.invokeAndWait { window().toFront(); window().requestFocus() }
                    "wait" -> Thread.sleep(p[1].toLong())
                    "open" -> { model.open(File(line.removePrefix("open ")).canonicalFile) }
                    "luts" -> model.importLuts(File(line.removePrefix("luts ")).canonicalFile.listFiles()!!.sorted())
                    "size" -> { window().setSize(p[1].toInt(), p[2].toInt()); window().setLocation(0, 0); Thread.sleep(600) }
                    "move" -> robot.mouseMove(x(p[1]), y(p[2]))
                    "click", "right", "double" -> {
                        robot.mouseMove(x(p[1]), y(p[2])); Thread.sleep(80)
                        val button = if (p[0] == "right") InputEvent.BUTTON3_DOWN_MASK else InputEvent.BUTTON1_DOWN_MASK
                        repeat(if (p[0] == "double") 2 else 1) { robot.mousePress(button); robot.mouseRelease(button); Thread.sleep(40) }
                    }
                    "drag" -> {
                        robot.mouseMove(x(p[1]), y(p[2])); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
                        val (ax, ay, bx, by) = listOf(x(p[1]), y(p[2]), x(p[3]), y(p[4]))
                        for (i in 1..20) { robot.mouseMove(ax + (bx - ax) * i / 20, ay + (by - ay) * i / 20); Thread.sleep(16) }
                        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                    }
                    "wheel" -> repeat(kotlin.math.abs(p[1].toInt())) { robot.mouseWheel(if (p[1].toInt() > 0) -1 else 1); Thread.sleep(30) }
                    "key" -> {
                        val keys = p.drop(1).map { KeyEvent::class.java.getField("VK_$it").getInt(null) }
                        keys.forEach(robot::keyPress); keys.reversed().forEach(robot::keyRelease)
                    }
                    "type" -> for (c in p[1]) { val k = KeyEvent.getExtendedKeyCodeForChar(c.code); robot.keyPress(k); robot.keyRelease(k) }
                    "shot" -> {
                        val area = Rectangle(Toolkit.getDefaultToolkit().screenSize).intersection(Rectangle(window().locationOnScreen, window().size))
                        ImageIO.write(robot.createScreenCapture(area), "png", File(shots, "${p[1]}.png"))
                    }
                    "state" -> println("STATE ${model.state.value.run { "playing=$playing ended=$ended loading=$loading error=$error details=$details gyro=${gyro?.found}" }} at=${model.position.value} " +
                        "adjust=${model.adjust.value} trim=${model.trim.value} lut=${model.luts.value.active?.name} split=${model.split.value} stab=${model.stab.value.run { "$on $busy $problem" }} export=${model.export.value} ${model.stats} on ${model.graphics}")
                    // Slow PCs get some time to get there.
                    "expect" -> {
                        val what = line.removePrefix("expect ")
                        val until = System.nanoTime() + 8_000_000_000
                        var all: String
                        do {
                            all = "${model.state.value} ${model.adjust.value} trim=${model.trim.value} lut=${model.luts.value.active?.name} luts=${model.luts.value.library.size} ${model.stab.value} ${model.export.value} split=${model.split.value} at=${model.position.value} full=${if (windows) window().insets.top == 0 && window().size == Toolkit.getDefaultToolkit().screenSize else (window() as androidx.compose.ui.awt.ComposeWindow).placement == androidx.compose.ui.window.WindowPlacement.Fullscreen} big=${window().let { it as java.awt.Frame }.extendedState == java.awt.Frame.MAXIMIZED_BOTH} covers=${window().size == Toolkit.getDefaultToolkit().screenSize}"
                            if (what !in all) Thread.sleep(60)
                        } while (what !in all && System.nanoTime() < until)
                        println(if (what in all) "OK   $what" else "BAD  $what\n     ${all.substringAfter("Adjustments")}").also { if (what !in all) bad = true }
                    }
                    "file" -> File(line.substringAfter(" ").substringAfter(" ")).canonicalFile.let { f -> check(f.exists() == (p[1] == "there")) { "$f isn't ${p[1]}" }; println("OK   $line") }
                    "paste" -> {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(File(line.removePrefix("paste ")).canonicalPath), null)
                        robot.keyPress(KeyEvent.VK_CONTROL); robot.keyPress(KeyEvent.VK_V); robot.keyRelease(KeyEvent.VK_V); robot.keyRelease(KeyEvent.VK_CONTROL)
                    }
                    // Drags files out of another window, like out of a folder.
                    "drop" -> {
                        val files = p.drop(1).map { File(it).canonicalFile }.flatMap { if (it.isDirectory) it.listFiles()!!.toList() else listOf(it) }
                        lateinit var folder: javax.swing.JFrame
                        java.awt.EventQueue.invokeAndWait {
                            val label = javax.swing.JLabel("files", javax.swing.SwingConstants.CENTER)
                            java.awt.dnd.DragSource.getDefaultDragSource().createDefaultDragGestureRecognizer(label, java.awt.dnd.DnDConstants.ACTION_COPY) { gesture ->
                                gesture.startDrag(null, object : java.awt.datatransfer.Transferable {
                                    override fun getTransferDataFlavors() = arrayOf(java.awt.datatransfer.DataFlavor.javaFileListFlavor)
                                    override fun isDataFlavorSupported(flavor: java.awt.datatransfer.DataFlavor) = flavor.isFlavorJavaFileListType
                                    override fun getTransferData(flavor: java.awt.datatransfer.DataFlavor) = files
                                })
                            }
                            folder = javax.swing.JFrame("Folder").apply { add(label); isUndecorated = true; isAlwaysOnTop = true; setBounds(window().x + 20, window().y + 60, 120, 80); isVisible = true }
                        }
                        Thread.sleep(600)
                        val from = folder.locationOnScreen
                        robot.mouseMove(from.x + 40, from.y + 40); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK); Thread.sleep(100)
                        for (i in 1..30) { robot.mouseMove(from.x + 40 + i * 12, from.y + 40 + i * 7); Thread.sleep(20) }
                        Thread.sleep(400)
                        val area = Rectangle(Toolkit.getDefaultToolkit().screenSize).intersection(Rectangle(window().locationOnScreen, window().size))
                        ImageIO.write(robot.createScreenCapture(area), "png", File(shots, "drop.png"))
                        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
                        Thread.sleep(300)
                        java.awt.EventQueue.invokeAndWait { folder.dispose(); window().toFront(); window().requestFocus() }
                        Thread.sleep(300)
                    }
                    "export" -> { while (model.export.value is com.skygrade.app.ExportState.Running) Thread.sleep(100) }
                    else -> error("What's $line?")
                }
            }
        } catch (e: Throwable) { e.printStackTrace(); bad = true }
        println(if (bad) "SOMETHING WENT WRONG" else "ALL GOOD"); Runtime.getRuntime().halt(if (bad) 1 else 0)
    }
    application { MainWindow(model) }
    exitProcess(0)
}

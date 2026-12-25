package com.skygrade.app

import com.skygrade.app.grade.Tool

import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/** Opens the real app and gives tests what they need to tap around, look at the picture and take screenshots. */
abstract class DeviceTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context = instrumentation.targetContext
    protected val device = UiDevice.getInstance(instrumentation)
    lateinit var scenario: ActivityScenario<MainActivity>
    protected val added = mutableListOf<Uri>()

    @Before fun launch() {
        Configurator.getInstance().waitForIdleTimeout = 0
        device.setOrientationNatural()
        File(context.filesDir, "luts").deleteRecursively()
        File(context.filesDir, "luts-s24-own").deleteRecursively()
        context.getSharedPreferences("stabilise", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        // The one-time sweep of the before/after line has its own test.
        context.getSharedPreferences("seen", android.content.Context.MODE_PRIVATE).edit().putBoolean("sweep", true).commit()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        find(By.text("Choose from gallery"))
    }

    @After fun cleanUp() {
        scenario.close()
        added.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    protected fun find(by: BySelector, timeout: Long = 30_000): UiObject2 {
        val end = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < end) {
            // Without this, UiAutomator can keep reading an old copy of the screen.
            instrumentation.uiAutomation.clearCache()
            device.findObject(by)?.let { return it }
            closeFrozenSystemMessage()
            Thread.sleep(150)
        }
        shot("FAILED_${System.nanoTime()}")
        throw AssertionError("Not on screen: $by")
    }

    /**
     * Without a graphics card, parts of Android itself can freeze for a moment, and then it covers the app with a message.
     * When it's about this app, it stays, so the test fails.
     */
    private fun closeFrozenSystemMessage() {
        val wait = device.findObject(By.res("android:id/aerr_wait")) ?: return
        if (device.findObject(By.textStartsWith("SkyGrade isn")) == null) runCatching { wait.click() }
    }

    /** The tabs under the tools. */
    protected fun openTab(label: String) {
        find(By.text(label)).click()
        Thread.sleep(700)
    }

    protected fun pickTool(tool: Tool) {
        openTab(if (tool in listOf(Tool.Strength, Tool.Saturation, Tool.Warmth)) "Colour" else "Light")
        find(By.text(tool.label)).click()
        Thread.sleep(400)
    }

    protected fun shot(name: String) {
        Thread.sleep(600) // let fades finish
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        device.takeScreenshot(File(dir, "$name.png"))
    }

    protected fun save(name: String, picture: Bitmap) {
        val dir = File(context.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun <T> vm(block: (PlayerViewModel) -> T): T {
        var out: T? = null
        scenario.onActivity { out = block(it.viewModel) }
        @Suppress("UNCHECKED_CAST") return out as T
    }

    protected fun waitUntil(what: String, timeout: Long = 30_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeout
        while (!check()) {
            if (System.currentTimeMillis() > end) { shot("FAILED_${System.nanoTime()}"); fail("Timed out: $what; ${vm { it.state.value }}") }
            Thread.sleep(100)
        }
    }

    /** Puts a test clip in the phone's gallery, like a real recording. */
    protected fun addToGallery(asset: String): Uri {
        val values = ContentValues().apply {
            // A fresh name each time, as Android can be slow to forget a deleted file.
            put(MediaStore.Video.Media.DISPLAY_NAME, "${asset.substringBefore('.')}_${System.currentTimeMillis() % 100_000}.${asset.substringAfter('.')}")
            put(MediaStore.Video.Media.MIME_TYPE, if (asset.endsWith("mov")) "video/quicktime" else "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES)
        }
        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
        added += uri
        context.contentResolver.openOutputStream(uri)!!.use { out -> instrumentation.context.assets.open(asset).use { it.copyTo(out) } }
        return uri
    }

    /** For files that aren't really videos: Android's gallery notices and removes those by itself. */
    protected fun copyToApp(asset: String): Uri {
        val file = File(context.cacheDir, asset)
        file.outputStream().use { out -> instrumentation.context.assets.open(asset).use { it.copyTo(out) } }
        return Uri.fromFile(file)
    }

    protected fun hash(uri: Uri) = context.contentResolver.openInputStream(uri)!!.use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes()).toList()
    }

    protected fun openAndWait(uri: Uri) {
        vm { it.open(uri) }
        // An emulator can lose the first frame, and then the app takes half a minute to notice and restart the player.
        waitUntil("first frame", 90_000) { vm { !it.state.value.loading } }
        assertNull(vm { it.state.value.error })
        vm { it.player.pause() }
        // A slow emulator's picture can lag far behind the clock, so hold on one known frame before comparing pictures.
        vm { it.scrubTo(500); it.endScrub() }
        waitUntil("holding still") { vm { it.player.playbackState == Player.STATE_READY } }
        Thread.sleep(1500)
    }

    /**
     * Waits for the right picture. When Media3 waits for a lost frame it gives up after half a second on
     * a phone, but only after 20 seconds on an emulator.
     */
    protected fun waitForPicture(what: String, check: (Bitmap) -> Boolean) = waitUntil(what, 45_000) {
        closeFrozenSystemMessage()
        check(picture())
    }

    protected fun waitUntilNotBlack() = waitForPicture("picture is showing") {
        difference(it, Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888)) > 25
    }

    /** A screenshot. Android sometimes hands back nothing when it's busy. */
    protected fun screen(): Bitmap {
        repeat(5) { instrumentation.uiAutomation.takeScreenshot()?.let { return it }; Thread.sleep(500) }
        throw AssertionError("Android gave no screenshot, 5 times in a row")
    }

    /** The middle of the picture, over the full width of the screen. */
    protected fun picture(): Bitmap {
        val full = screen()
        val h = full.width / 4
        var middle = full.height / 2
        scenario.onActivity { activity ->
            fun find(view: View): SurfaceView? = view as? SurfaceView ?: (view as? ViewGroup)?.children?.firstNotNullOfOrNull(::find)
            find(activity.window.decorView)?.let { middle = IntArray(2).apply(it::getLocationOnScreen)[1] + it.height / 2 }
        }
        val top = (middle - h).coerceIn(0, maxOf(0, full.height - h * 2))
        return Bitmap.createBitmap(full, 0, top, full.width, h * 2).copy(Bitmap.Config.ARGB_8888, false)
    }

    protected fun difference(a: Bitmap, b: Bitmap): Double {
        var sum = 0L; var n = 0
        for (y in 0 until a.height step 8) for (x in 0 until a.width step 8) {
            sum += abs((a.getPixel(x, y) shr 8 and 255) - (b.getPixel(x, y) shr 8 and 255)); n++
        }
        return sum.toDouble() / n
    }

    protected fun setSplit(value: Float) {
        vm { it.setSplit(value) }
        Thread.sleep(1200)
    }

    /** How far apart two pictures are on average, from 0 to 255, over part of the width. Skips the line and its handle. */
    protected fun difference(a: Bitmap, b: Bitmap, from: Float, to: Float, look: (Int) -> FloatArray = ::colour): Double {
        var sum = 0.0; var n = 0
        // Rows of the 16:9 video that sit clear of the handle and its labels.
        for (y in a.height * 60 / 100 until a.height * 90 / 100 step 6)
            for (x in (a.width * from).toInt() until (a.width * to).toInt() step 6) {
                val p = look(a.getPixel(x, y)); val q = colour(b.getPixel(x, y))
                for (c in 0..2) sum += abs(p[c] - q[c]) * 255
                n += 3
            }
        return sum / n
    }

    protected fun colour(pixel: Int) = floatArrayOf((pixel shr 16 and 255) / 255f, (pixel shr 8 and 255) / 255f, (pixel and 255) / 255f)
}

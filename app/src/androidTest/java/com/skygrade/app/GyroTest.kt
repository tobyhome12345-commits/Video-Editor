package com.skygrade.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.skygrade.app.gyro.GyroInfo
import com.skygrade.app.gyro.GyroReader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class GyroTest : DeviceTest() {

    /** gopro_hero6.mp4 is a real camera clip that GoPro publishes for testing gyro readers (github.com/gopro/gpmf-parser). */
    @Test fun readsRealGyroData_andSaysWhenThereIsNone() {
        val real = addToGallery("gopro_hero6.mp4")
        val before = hash(real)
        val info = GyroReader(context).read(real, "gopro_hero6.mp4", chartPoints = 600)
        Log.i("SkyGradeTest", "GYRO camera=${info.camera} readings=${info.readings} spanMs=${info.spanMs} lens=${info.lensInClip} " +
            "first=${info.chart.take(3).joinToString { it.joinToString(prefix = "[", postfix = "]") { v -> "%.3f".format(v) } }}")
        save("20_gyro_chart", chart(info))
        assertTrue(info.toString(), info.found)
        assertTrue("${info.camera}", info.camera!!.contains("GoPro"))
        assertTrue("${info.readings} readings", info.readings > 100)
        assertTrue("The camera never moved", info.chart.maxOf { abs(it[1]) } > 0.1)

        openAndWait(real)
        find(By.text("Gyro data found"))
        shot("21_gyro_found")
        assertEquals("The original changed", before, hash(real))

        openAndWait(addToGallery("flight_4k_8bit.mp4"))
        find(By.text("No gyro data"))
        shot("22_no_gyro")
    }

    private fun chart(info: GyroInfo): Bitmap {
        val w = 1600; val h = 900; val left = 90f; val top = 170f; val bottom = h - 90f
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Color.rgb(12, 14, 18)) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 46f }
        canvas.drawText("${info.camera}: ${info.readings} gyro readings over %.1f s".format(info.spanMs / 1000), left, 75f, paint)
        paint.textSize = 30f
        val rows = info.chart
        if (rows.isEmpty()) return picture
        val top0 = rows.maxOf { r -> (1..3).maxOf { abs(r[it]) } }
        val names = listOf("X", "Y", "Z"); val colours = listOf(Color.rgb(255, 184, 77), Color.rgb(90, 200, 250), Color.rgb(190, 140, 255))
        paint.color = Color.GRAY
        canvas.drawLine(left, (top + bottom) / 2, w - 40f, (top + bottom) / 2, paint)
        canvas.drawText("0 s", left, h - 35f, paint)
        canvas.drawText("%.1f s".format(info.spanMs / 1000), w - 130f, h - 35f, paint)
        canvas.drawText("Up to %.0f degrees per second".format(top0), w - 560f, 130f, paint)
        for (axis in 0..2) {
            paint.color = colours[axis]; paint.strokeWidth = 3f
            canvas.drawText(names[axis], left + axis * 130f, 130f, paint)
            fun x(i: Int) = left + (w - 40f - left) * i / (rows.size - 1)
            fun y(i: Int) = ((top + bottom) / 2 - rows[i][axis + 1] / top0 * (bottom - top) / 2).toFloat()
            for (i in 1 until rows.size) canvas.drawLine(x(i - 1), y(i - 1), x(i), y(i), paint)
        }
        return picture
    }
}

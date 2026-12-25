package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Test

class FilmBarsTest {
    @Test fun sizesOfRealVideos() {
        assertEquals(800, BarSize.Cinema.rows(1920, 1080))
        assertEquals(1608, BarSize.Cinema.rows(3840, 2160))
        assertEquals(1040, BarSize.Slim.rows(1920, 1080))
        assertEquals(1080, BarSize.Wide.rows(2160, 1080)) // already that wide
        for (size in BarSize.entries) for ((w, h) in listOf(3840 to 2160, 3840 to 2880, 1080 to 1920, 2704 to 1520, 1280 to 720))
            assertEquals("the same is cut off at both ends", 0, (h - size.rows(w, h)) % 2)
    }

    @Test fun aClipThatIsAlreadyWideIsNotCropped() {
        assertTrue(FilmBars(BarStyle.Crop, BarSize.Cinema).crops(16f / 9))
        assertTrue(FilmBars(BarStyle.Crop, BarSize.Slim).crops(9f / 16))
        assertFalse(FilmBars(BarStyle.Crop, BarSize.Slim).crops(2f))
        assertFalse(FilmBars(BarStyle.Black, BarSize.Cinema).crops(16f / 9))
    }

    @Test fun barsMoveBetweenSizes() {
        assertEquals(0f, BarMove(FilmBars()).cut(1920, 1080), 0f)
        val whole = BarMove(FilmBars(BarStyle.Black, BarSize.Cinema)).cut(1920, 1080)
        assertEquals(280f / 1080, whole, 1e-6f)
        assertEquals(whole / 2, BarMove(BarStyle.Black, BarSize.Cinema, null, 0.5f).cut(1920, 1080), 1e-6f)
        assertEquals(whole / 2, BarMove(BarStyle.Black, null, BarSize.Cinema, 0.5f).cut(1920, 1080), 1e-6f)
    }
}

package com.skygrade.app.grade

import org.junit.Assert.*
import org.junit.Test

class AdjustmentsTest {
    @Test fun numbersReadNicely() {
        assertEquals("100%", Tool.Strength.text(1f))
        assertEquals("0.0", Tool.Exposure.text(0f))
        assertEquals("+0.7", Tool.Exposure.text(0.7f))
        assertEquals("\u22121.3", Tool.Exposure.text(-1.3f))
        assertEquals("0", Tool.Contrast.text(-0.001f))
        assertEquals("\u221225", Tool.Saturation.text(-0.25f))
        assertEquals("75", Tool.Vignette.text(0.75f))
        assertEquals("40", Tool.Glow.text(0.4f))
    }

    @Test fun snapsToNoChange_butSmallStepsStillWork() {
        for (tool in Tool.entries) {
            assertEquals(tool.default, tool.snap(tool.default), 0f)
            assertEquals(tool.min, tool.snap(tool.min), 1e-6f)
            assertEquals(tool.max, tool.snap(tool.max), 1e-6f)
        }
        assertEquals(0f, Tool.Contrast.snap(0.012f), 0f)
        assertEquals(0.1f, Tool.Exposure.snap(0.1f), 1e-6f)
        assertEquals(0f, Tool.Exposure.snap(-0.04f), 0f)
    }

    @Test fun strengthAloneIsNotAChange() {
        assertFalse(Adjustments(strength = 0.5f).active)
        for (tool in Tool.entries) assertEquals(0.5f, Adjustments().with(tool, 0.5f)[tool], 0f)
        assertTrue(Adjustments().with(Tool.Contrast, -0.2f).active)
    }
}

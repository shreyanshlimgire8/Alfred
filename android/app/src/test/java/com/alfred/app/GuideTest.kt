package com.alfred.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideTest {
    @Test
    fun onlyRequestsToBeShown() {
        assertEquals("turn on hotspot", Guide.task("Show me how to turn on hotspot."))
        assertNull(Guide.task("turn on hotspot"))
    }

    @Test
    fun readsTheLabelFromTheScreenText() {
        val screen = "[0] item \"Settings\"\n[1] button \"Hotspot & tethering\" (tap)"
        assertEquals("Hotspot & tethering", Guide.labelOf(screen, 1))
        assertNull(Guide.labelOf(screen, 7))
    }
}

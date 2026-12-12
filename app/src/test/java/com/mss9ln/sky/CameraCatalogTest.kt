package com.mss9ln.sky

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCatalogTest {
    @Test
    fun keepsWideAndTelephotoNamesEvenWhenTheyFocusClose() {
        assertFalse(looksLikeMacro(0.65f, 20f, 8f))
        assertFalse(looksLikeMacro(3f, 20f, 8f))
    }

    @Test
    fun describesCloseFocusNearTheMainFocalLength() {
        assertTrue(looksLikeMacro(1.1f, 20f, 8f))
        assertFalse(looksLikeMacro(1.1f, 10f, 8f))
        assertFalse(looksLikeMacro(1.1f, null, null))
    }
}

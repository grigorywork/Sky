package com.mss9ln.sky

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMeteringTest {
    @Test
    fun `continuous focus and exposure can settle without another focus trigger`() {
        val mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
        val focus = CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
        assertFalse(shouldTriggerCaptureFocus(mode, focus))
        assertFalse(captureMeteringSettled(mode, false, focus, CaptureResult.CONTROL_AE_STATE_SEARCHING))
        assertTrue(captureMeteringSettled(mode, false, focus, CaptureResult.CONTROL_AE_STATE_CONVERGED))
    }

    @Test
    fun `a requested autofocus lock rejects older passive and unfocused frames`() {
        val mode = CaptureRequest.CONTROL_AF_MODE_AUTO
        val exposure = CaptureResult.CONTROL_AE_STATE_CONVERGED
        assertTrue(shouldTriggerCaptureFocus(mode, CaptureResult.CONTROL_AF_STATE_INACTIVE))
        assertFalse(captureMeteringSettled(mode, true, CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED, exposure))
        assertFalse(captureMeteringSettled(mode, true, CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED, exposure))
        assertTrue(captureMeteringSettled(mode, true, CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED, exposure))
    }

    @Test
    fun `a fixed-focus camera can capture without manual flash or missing metadata`() {
        assertFalse(shouldTriggerCaptureFocus(null, null))
        assertTrue(captureMeteringSettled(null, false, null, null))
        assertTrue(captureMeteringSettled(null, false, null, CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED))
    }
}

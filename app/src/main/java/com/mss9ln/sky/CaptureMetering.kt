package com.mss9ln.sky

import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult

internal fun shouldTriggerCaptureFocus(mode: Int?, state: Int?): Boolean {
    if (mode == null || state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED) return false
    return mode != CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE ||
        state == CaptureResult.CONTROL_AF_STATE_INACTIVE || state == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED
}

internal fun captureMeteringSettled(mode: Int?, triggered: Boolean, focus: Int?, exposure: Int?): Boolean {
    val focused = mode == null || focus == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
        !triggered && (focus == null || focus == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED)
    val exposed = when (exposure) {
        null, CaptureResult.CONTROL_AE_STATE_CONVERGED, CaptureResult.CONTROL_AE_STATE_LOCKED,
        CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED -> true
        else -> false
    }
    return focused && exposed
}

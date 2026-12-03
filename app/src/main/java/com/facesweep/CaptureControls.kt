package com.facesweep

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import com.google.common.util.concurrent.ListenableFuture

data class CaptureExposure(
    val exposureNanos: Long?,
    val iso: Int?,
    val whiteBalance: List<Float>?,
    val exposureLocked: Boolean,
    val whiteBalanceLocked: Boolean
)

internal class ExposureResults : CameraCaptureSession.CaptureCallback() {
    private val recent = LinkedHashMap<Long, CaptureExposure>()

    override fun onCaptureCompleted(
        session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
    ) {
        val timestamp = result[CaptureResult.SENSOR_TIMESTAMP] ?: return
        val gains = result[CaptureResult.COLOR_CORRECTION_GAINS]
        val exposure = CaptureExposure(
            result[CaptureResult.SENSOR_EXPOSURE_TIME],
            result[CaptureResult.SENSOR_SENSITIVITY],
            gains?.let { listOf(it.red, it.greenEven, it.greenOdd, it.blue) },
            result[CaptureResult.CONTROL_AE_LOCK] == true,
            result[CaptureResult.CONTROL_AWB_LOCK] == true
        )
        synchronized(recent) {
            recent[timestamp] = exposure
            if (recent.size > 32) recent.remove(recent.keys.first())
        }
    }

    fun at(timestamp: Long): CaptureExposure? = synchronized(recent) { recent[timestamp] }
}

@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
internal fun exposureLock(camera: Camera): (() -> ListenableFuture<Void>)? {
    val info = Camera2CameraInfo.from(camera.cameraInfo)
    val ae = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
    val awb = info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true
    if (!ae && !awb) return null
    val request = CaptureRequestOptions.Builder().apply {
        if (ae) setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
        if (awb) setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
    }.build()
    val control = Camera2CameraControl.from(camera.cameraControl)
    return { control.addCaptureRequestOptions(request) }
}

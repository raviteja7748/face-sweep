package com.facesweep

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import java.io.File
import java.util.concurrent.TimeUnit

fun sweepVideo(quality: Quality = Quality.HD): VideoCapture<Recorder> = VideoCapture.withOutput(Recorder.Builder()
    .setQualitySelector(QualitySelector.from(quality,
        FallbackStrategy.lowerQualityOrHigherThan(quality)))
    .setTargetVideoEncodingBitRate(2_500_000)
    .build())

internal fun usableSweepVideo(error: Int, size: Long): Boolean = size > 0 && when (error) {
    VideoRecordEvent.Finalize.ERROR_NONE,
    VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
    VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
    VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE -> true
    else -> false
}

class ScanVideo(
    context: Context,
    recorder: Recorder,
    private val file: File,
    onReady: () -> Unit,
    onUnavailable: () -> Unit
) {
    private var finalized = false
    private var usable = false
    private var disposed = false
    private var stopped = false
    private var finished: ((File?) -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val startupTimeout = Runnable {
        cancel()
        onUnavailable()
    }
    private val finishTimeout = Runnable {
        val callback = finished
        cancel()
        callback?.invoke(null)
    }
    private val recording: Recording = recorder.prepareRecording(context,
        FileOutputOptions.Builder(file)
            .setDurationLimitMillis(TimeUnit.SECONDS.toMillis(45))
            .setFileSizeLimit(20L * 1024 * 1024)
            .build()
    ).start(ContextCompat.getMainExecutor(context)) { event ->
        when (event) {
            is VideoRecordEvent.Start -> if (!disposed) {
                handler.removeCallbacks(startupTimeout)
                onReady()
            }
            is VideoRecordEvent.Finalize -> {
                handler.removeCallbacks(startupTimeout)
                handler.removeCallbacks(finishTimeout)
                finalized = true
                usable = usableSweepVideo(event.error, file.length())
                if (!usable) file.delete()
                if (!usable && finished == null && !disposed) onUnavailable()
                deliver()
            }
        }
    }

    init { handler.postDelayed(startupTimeout, 3_000) }

    fun finish(onFinished: (File?) -> Unit) {
        if (disposed) {
            onFinished(null)
            return
        }
        finished = onFinished
        if (finalized) deliver() else {
            handler.postDelayed(finishTimeout, 4_000)
            stop()
        }
    }

    fun stop() {
        if (stopped || disposed || finalized) return
        stopped = true
        recording.stop()
    }

    fun cancel() {
        if (disposed) return
        disposed = true
        finished = null
        handler.removeCallbacks(startupTimeout)
        handler.removeCallbacks(finishTimeout)
        recording.close()
        if (finalized) file.delete()
    }

    private fun deliver() {
        if (disposed) {
            file.delete()
            return
        }
        val callback = finished ?: return
        finished = null
        callback(file.takeIf { usable })
    }
}

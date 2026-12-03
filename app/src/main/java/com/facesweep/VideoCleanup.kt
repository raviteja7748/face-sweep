package com.facesweep

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val CLEANUP_JOB = 713
private val cleanupExecutor = Executors.newSingleThreadExecutor()

fun scheduleVideoCleanup(context: Context) {
    val scheduler = context.getSystemService(JobScheduler::class.java)
    if (scheduler.getPendingJob(CLEANUP_JOB) != null) return
    scheduler.schedule(JobInfo.Builder(CLEANUP_JOB, ComponentName(context, VideoCleanup::class.java))
        .setPeriodic(TimeUnit.HOURS.toMillis(12))
        .setPersisted(true)
        .build())
}

class VideoCleanup : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private var running: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = params
        cleanupExecutor.execute {
            val retry = runCatching { ScanStore(applicationContext).removeExpiredVideos() }.isFailure
            handler.post {
                if (running === params) {
                    running = null
                    jobFinished(params, retry)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (running === params) running = null
        return true
    }
}

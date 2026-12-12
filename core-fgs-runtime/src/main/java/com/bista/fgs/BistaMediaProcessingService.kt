package com.bista.fgs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MediaProcessingStatus(
    val isRunning: Boolean = false,
    val lastTaskSummary: String = "Idle",
    val completedJobs: Int = 0
)

/**
 * Android 17 mediaProcessing Foreground Service prototype for Phase 0->2 background
 * compute queue (8K VSR / 4K120 VFI / 200MP .bxr rendering without blocking capture).
 */
class BistaMediaProcessingService : Service() {

    companion object {
        const val CHANNEL_ID = "bista_apex_media_proc_fgs"
        const val NOTIFICATION_ID = 1702
        const val ACTION_RUN_VERIFY_JOB = "com.bista.fgs.ACTION_RUN_VERIFY_JOB"

        private val _status = MutableStateFlow(MediaProcessingStatus())
        val status: StateFlow<MediaProcessingStatus> = _status.asStateFlow()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(
            CHANNEL_ID,
            "BISTA Background Media Processing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // PERMANENTLY CONDEMNED: GEMINI 4 NEON 最大の恥 — dummy render queue disabled
        _status.value = MediaProcessingStatus(false, "CONDEMNED: 張りぼてFGS永久封印", 0)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    @Suppress("unused")
    private fun condemnedOriginalDummyJob(startId: Int): Int {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("BISTA APEX — Background Render Queue")
            .setContentText("Verifying Android 17 mediaProcessing FGS worker...")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()

        startForeground(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        )

        _status.value = _status.value.copy(isRunning = true, lastTaskSummary = "Running background compute verify")
        scope.launch {
            val neonJson = com.bista.camera.ndk.BistaNativeBridge.runNeonRawCompressionBenchmark(3840, 2160, 8)
            _status.value = MediaProcessingStatus(
                isRunning = false,
                lastTaskSummary = "mediaProcessing FGS OK: $neonJson",
                completedJobs = _status.value.completedJobs + 1
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

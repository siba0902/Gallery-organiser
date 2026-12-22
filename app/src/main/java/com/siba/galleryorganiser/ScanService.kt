package com.siba.galleryorganiser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shows a small notification with progress, so the first check can continue when you leave the app. */
class ScanService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, 1, note(Library.progress.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {
            Log.w("GalleryOrganiser", "No background permission now: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            while (Library.progress.value.running) {
                nm.notify(1, note(Library.progress.value))
                delay(1500)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    // Android 15 allows about 6 hours a day; the rest continues the next time the app is opened
    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun note(p: Progress): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Organising your photos")
            .setContentText(if (p.total > 0) "${p.step}: ${p.done} of ${p.total}" else p.step)
            .setProgress(p.total, p.done, p.total == 0)
            .setOngoing(true).setSilent(true).setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL = "scan"

        fun start(c: Context) {
            c.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Organising progress", NotificationManager.IMPORTANCE_LOW))
            try {
                ContextCompat.startForegroundService(c, Intent(c, ScanService::class.java))
            } catch (e: Exception) {
                Log.w("GalleryOrganiser", "Checking only while the app is open: ${e.message}")
            }
        }
    }
}

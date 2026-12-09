package com.diabloglory.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

class BackendService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    private val channelId = "diablo_backend_status"
    private val notificationId = 4401
    @Volatile private var backendStarted = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(notificationId, notification)
        }

        if (!backendStarted) {
            backendStarted = true
            try {
                val pm = getSystemService(PowerManager::class.java)
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DIABLO:Backend").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (t: Throwable) {
                Log.w("DIABLO", "Wake lock unavailable", t)
            }

            executor.execute {
                try {
                    val backendDir = File(filesDir, "diablo_backend")
                    installBackendAssets(backendDir)
                    if (!Python.isStarted()) {
                        Python.start(AndroidPlatform(applicationContext))
                    }
                    Python.getInstance()
                        .getModule("embedded_runner")
                        .callAttr("run", backendDir.absolutePath)
                } catch (t: Throwable) {
                    Log.e("DIABLO", "Local Python backend failed", t)
                    Handler(Looper.getMainLooper()).post {
                        val nm = getSystemService(NotificationManager::class.java)
                        nm.notify(notificationId, buildErrorNotification(t.message ?: "Backend startup failed"))
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun installBackendAssets(destination: File) {
        destination.mkdirs()
        val marker = File(destination, ".bundle_version")
        val version = BuildConfig.VERSION_CODE.toString()
        if (marker.exists() && marker.readText() == version) return

        assets.open("backend.zip").use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val out = File(destination, entry.name)
                    val canonicalRoot = destination.canonicalPath + File.separator
                    if (!out.canonicalPath.startsWith(canonicalRoot)) {
                        throw SecurityException("Invalid backend asset path")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { output -> zip.copyTo(output) }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        marker.writeText(version)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "DIABLO GLORY Backend",
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = "Shows when the local DIABLO GLORY backend is running"
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, BackendService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("DIABLO GLORY IS RUNNING")
            .setContentText("Phone backend active • Tap STOP to shut down")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "STOP", stopIntent)
            .build()
    }

    private fun buildErrorNotification(message: String): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("DIABLO GLORY backend error")
            .setContentText(message.take(100))
            .setOngoing(false)
            .build()
    }

    private fun stopEverything() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Handler(Looper.getMainLooper()).postDelayed({
            // Python and the local server share this process; killing it ends all bot tasks.
            Process.killProcess(Process.myPid())
        }, 250)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) { }
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.diabloglory.mobile.STOP_BACKEND"
    }
}
